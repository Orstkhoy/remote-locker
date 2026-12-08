const http = require("http");
const crypto = require("crypto");

const PORT = parseInt(process.env.PORT || "8787", 10);
const PC_POLL_TIMEOUT_MS = 25000;
const PHONE_WAIT_TIMEOUT_MS = 15000;
const MAX_BODY_BYTES = 4 * 1024 * 1024; // 4 MB (supports clipboard & small photo drops over relay)

// Active long-polling PCs: deviceId -> { res, timer }
const waitingPcs = new Map();

// Queued commands for a PC that is briefly between poll requests:
// deviceId -> Array<{ reqId, envelope, expiresAt }>
const queuedCommands = new Map();

// Pending phone HTTP responses awaiting PC reply:
// reqId -> { res, timer, deviceId }
const pendingReplies = new Map();

// Basic in-memory rate limit per IP (60 requests / 10s)
const rateLimits = new Map();
function isRateLimited(ip) {
  const now = Date.now();
  let entry = rateLimits.get(ip);
  if (!entry || now > entry.resetAt) {
    entry = { count: 0, resetAt: now + 10000 };
    rateLimits.set(ip, entry);
  }
  entry.count += 1;
  return entry.count > 120;
}

function sendJson(res, status, obj) {
  if (res.writableEnded) return;
  const body = JSON.stringify(obj);
  res.writeHead(status, {
    "Content-Type": "application/json; charset=utf-8",
    "Content-Length": Buffer.byteLength(body),
    "Access-Control-Allow-Origin": "*",
    "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
    "Access-Control-Allow-Headers": "Content-Type",
    "Cache-Control": "no-store",
  });
  res.end(body);
}

function readJsonBody(req) {
  return new Promise((resolve, reject) => {
    let size = 0;
    const chunks = [];
    req.on("data", (chunk) => {
      size += chunk.length;
      if (size > MAX_BODY_BYTES) {
        reject(new Error("Payload too large"));
        req.destroy();
        return;
      }
      chunks.push(chunk);
    });
    req.on("end", () => {
      try {
        const text = Buffer.concat(chunks).toString("utf8");
        resolve(text ? JSON.parse(text) : {});
      } catch (e) {
        reject(new Error("Invalid JSON"));
      }
    });
    req.on("error", reject);
  });
}

function dispatchToPc(deviceId, reqId, envelope) {
  const pc = waitingPcs.get(deviceId);
  if (pc) {
    clearTimeout(pc.timer);
    waitingPcs.delete(deviceId);
    sendJson(pc.res, 200, { reqId, envelope });
    return true;
  }

  // Queue briefly in case PC is between poll cycles
  const list = queuedCommands.get(deviceId) || [];
  const now = Date.now();
  const active = list.filter((item) => item.expiresAt > now);
  active.push({ reqId, envelope, expiresAt: now + PHONE_WAIT_TIMEOUT_MS });
  queuedCommands.set(deviceId, active);
  return false;
}

function popQueuedCommand(deviceId) {
  const list = queuedCommands.get(deviceId);
  if (!list || list.length === 0) return null;
  const now = Date.now();
  while (list.length > 0) {
    const item = list.shift();
    if (item.expiresAt > now && pendingReplies.has(item.reqId)) {
      if (list.length === 0) queuedCommands.delete(deviceId);
      return item;
    }
  }
  queuedCommands.delete(deviceId);
  return null;
}

const server = http.createServer(async (req, res) => {
  const ip = req.headers["x-forwarded-for"] || req.socket.remoteAddress || "unknown";
  if (isRateLimited(String(ip))) {
    return sendJson(res, 429, { ok: false, error: "Too many requests" });
  }

  if (req.method === "OPTIONS") {
    res.writeHead(204, {
      "Access-Control-Allow-Origin": "*",
      "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
      "Access-Control-Allow-Headers": "Content-Type",
    });
    return res.end();
  }

  const parsed = new URL(req.url, `http://${req.headers.host || "localhost"}`);
  const path = parsed.pathname;

  // Health endpoint
  if (req.method === "GET" && (path === "/health" || path === "/")) {
    return sendJson(res, 200, {
      ok: true,
      service: "RemoteLocker-Relay",
      version: "1.0",
      connectedPcs: waitingPcs.size,
      uptimeSec: Math.floor(process.uptime()),
    });
  }

  // PC long-poll: GET /api/relay/pc/poll?deviceId=<uuid>
  if (req.method === "GET" && path === "/api/relay/pc/poll") {
    const deviceId = (parsed.searchParams.get("deviceId") || "").trim();
    if (!deviceId || deviceId.length > 128) {
      return sendJson(res, 400, { ok: false, error: "Missing or invalid deviceId" });
    }

    // Immediate delivery if a phone command is already queued
    const queued = popQueuedCommand(deviceId);
    if (queued) {
      return sendJson(res, 200, { reqId: queued.reqId, envelope: queued.envelope });
    }

    // Replace any stale previous poll for the same PC
    const prev = waitingPcs.get(deviceId);
    if (prev) {
      clearTimeout(prev.timer);
      if (!prev.res.writableEnded) {
        prev.res.writeHead(204);
        prev.res.end();
      }
      waitingPcs.delete(deviceId);
    }

    const timer = setTimeout(() => {
      if (waitingPcs.get(deviceId)?.res === res) {
        waitingPcs.delete(deviceId);
      }
      if (!res.writableEnded) {
        res.writeHead(204);
        res.end();
      }
    }, PC_POLL_TIMEOUT_MS);

    waitingPcs.set(deviceId, { res, timer });

    req.on("close", () => {
      if (waitingPcs.get(deviceId)?.res === res) {
        clearTimeout(timer);
        waitingPcs.delete(deviceId);
      }
    });
    return;
  }

  // PC reply: POST /api/relay/pc/reply
  if (req.method === "POST" && path === "/api/relay/pc/reply") {
    try {
      const body = await readJsonBody(req);
      const { reqId, response } = body;
      if (!reqId || !response) {
        return sendJson(res, 400, { ok: false, error: "Missing reqId or response" });
      }
      const pending = pendingReplies.get(reqId);
      if (pending) {
        clearTimeout(pending.timer);
        pendingReplies.delete(reqId);
        const status = response.ok ? 200 : 401;
        sendJson(pending.res, status, response);
      }
      return sendJson(res, 200, { ok: true });
    } catch (e) {
      return sendJson(res, 400, { ok: false, error: e.message });
    }
  }

  // Phone command: POST /api/relay/phone/command
  if (req.method === "POST" && path === "/api/relay/phone/command") {
    try {
      const envelope = await readJsonBody(req);
      if (!envelope || !envelope.deviceId || !envelope.action || !envelope.sig) {
        return sendJson(res, 400, { ok: false, error: "Invalid signed command envelope" });
      }

      const deviceId = String(envelope.deviceId).trim();
      const reqId = crypto.randomUUID();

      const timer = setTimeout(() => {
        if (pendingReplies.has(reqId)) {
          pendingReplies.delete(reqId);
          sendJson(res, 504, {
            ok: false,
            error: "PC is offline or did not respond via relay",
            transport: "relay",
          });
        }
      }, PHONE_WAIT_TIMEOUT_MS);

      pendingReplies.set(reqId, { res, timer, deviceId });

      req.on("close", () => {
        if (pendingReplies.has(reqId) && !res.writableEnded) {
          clearTimeout(timer);
          pendingReplies.delete(reqId);
        }
      });

      dispatchToPc(deviceId, reqId, envelope);
      return;
    } catch (e) {
      return sendJson(res, 400, { ok: false, error: e.message });
    }
  }

  sendJson(res, 404, { ok: false, error: "Not found" });
});

server.listen(PORT, "0.0.0.0", () => {
  console.log(`RemoteLocker Zero-Trust Relay listening on http://0.0.0.0:${PORT}`);
});
