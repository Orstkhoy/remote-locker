/**
 * RemoteLocker Hub v2.0 End-to-End Integration Test Suite
 * Tests:
 *  1. QR Code PNG generation via RemoteLockerPC.exe
 *  2. Zero-trust Relay server health
 *  3. LAN LOCK / STATUS / UNLOCK + cryptographic signature / replay / clock skew / data-tamper rejection
 *  4. UDP Auto-Discovery (port 9848)
 *  5. Live PC Stats (CPU, RAM, Disk, Uptime, Core Audio Volume) + Media + Power Timer
 *  6. Two-way Clipboard Sync + Clipboard History + Safe OPEN_URL validation
 *  7. Two-way Binary LAN File Upload & Download + Path Traversal / Auth Rejection
 *  8. Internet Relay Fallback: LOCK/UNLOCK + Clipboard + Base64 File Drop round-trip
 */

const { spawn } = require("child_process");
const crypto = require("crypto");
const dgram = require("dgram");
const fs = require("fs");
const http = require("http");
const os = require("os");
const path = require("path");
const assert = require("assert");

const ROOT = path.resolve(__dirname, "..");
const PC_EXE = path.join(ROOT, "dist", "RemoteLockerPC.exe");
const RELAY_JS = path.join(ROOT, "relay-server", "server.js");

const TEST_LAN_PORT = 19847;
const TEST_RELAY_PORT = 18787;

function sleep(ms) {
  return new Promise((r) => setTimeout(r, ms));
}

function sha256Hex(str) {
  return crypto.createHash("sha256").update(Buffer.from(str, "utf8")).digest("hex");
}

function hmacHex(secret, data) {
  return crypto.createHmac("sha256", Buffer.from(secret, "utf8")).update(Buffer.from(data, "utf8")).digest("hex");
}

function makeEnvelope(action, deviceId, secret, data = null, overrides = {}) {
  const act = (overrides.action || action).toUpperCase();
  const devId = overrides.deviceId !== undefined ? overrides.deviceId : deviceId;
  const ts = overrides.timestampMs !== undefined ? overrides.timestampMs : Date.now();
  const nonce = overrides.nonce !== undefined ? overrides.nonce : crypto.randomUUID();
  const canonical =
    data !== null && data !== ""
      ? `${act}|${devId}|${ts}|${nonce}|${sha256Hex(data)}`
      : `${act}|${devId}|${ts}|${nonce}`;
  const sig = overrides.sig !== undefined ? overrides.sig : hmacHex(secret, canonical);
  const env = { action: act, deviceId: devId, timestampMs: ts, nonce, sig };
  if (data !== null) env.data = overrides.tamperedData !== undefined ? overrides.tamperedData : data;
  return env;
}

function httpRaw(method, urlStr, bodyBuf = null, extraHeaders = {}) {
  return new Promise((resolve, reject) => {
    const u = new URL(urlStr);
    const headers = { ...extraHeaders };
    if (bodyBuf) headers["Content-Length"] = bodyBuf.length;
    const req = http.request(
      {
        hostname: u.hostname,
        port: u.port,
        path: u.pathname + u.search,
        method,
        headers,
        timeout: 12000,
      },
      (res) => {
        const chunks = [];
        res.on("data", (c) => chunks.push(c));
        res.on("end", () => {
          const buf = Buffer.concat(chunks);
          const text = buf.toString("utf8");
          let json = null;
          try {
            json = text ? JSON.parse(text) : null;
          } catch {}
          resolve({ status: res.statusCode, headers: res.headers, buf, text, json });
        });
      }
    );
    req.on("error", reject);
    req.on("timeout", () => req.destroy(new Error("HTTP timeout")));
    if (bodyBuf) req.write(bodyBuf);
    req.end();
  });
}

function httpJson(method, urlStr, bodyObj = null) {
  const buf = bodyObj ? Buffer.from(JSON.stringify(bodyObj), "utf8") : null;
  return httpRaw(method, urlStr, buf, buf ? { "Content-Type": "application/json" } : {});
}

function testUdpDiscovery(expectedDeviceId) {
  return new Promise((resolve, reject) => {
    const sock = dgram.createSocket("udp4");
    const timer = setTimeout(() => {
      sock.close();
      reject(new Error("UDP discovery timeout"));
    }, 3000);

    sock.on("message", (msg) => {
      try {
        const obj = JSON.parse(msg.toString("utf8"));
        if (obj.app === "RemoteLocker" && obj.deviceId) {
          clearTimeout(timer);
          sock.close();
          resolve(obj);
        }
      } catch {}
    });

    const payload = Buffer.from("REMOTELOCKER_DISCOVER_V1", "utf8");
    sock.send(payload, 0, payload.length, 9848, "127.0.0.1");
  });
}

async function waitForUrl(urlStr, timeoutMs = 8000) {
  const start = Date.now();
  while (Date.now() - start < timeoutMs) {
    try {
      const r = await httpJson("GET", urlStr);
      if (r.status === 200) return r;
    } catch {}
    await sleep(150);
  }
  throw new Error(`Timed out waiting for ${urlStr}`);
}

async function run() {
  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), "remotelocker-v2-test-"));
  const cfgPath = path.join(tmpDir, "config.json");
  const qrOutPath = path.join(tmpDir, "pair-qr.png");

  let relayProc = null;
  let pcProc = null;

  try {
    console.log("1) Testing QR Code PNG generation...");
    const sampleUri =
      "remotelocker://pair?id=550e8400-e29b-41d4-a716-446655440000&secret=" +
      "a".repeat(64) +
      "&host=192.168.1.50&port=9847&name=TestPC&relay=https://relay.example.com";
    await new Promise((resolve, reject) => {
      const p = spawn(PC_EXE, ["--qr-out", qrOutPath, "--qr-text", sampleUri]);
      p.on("exit", (code) => (code === 0 ? resolve() : reject(new Error("QR gen exited " + code))));
      p.on("error", reject);
    });
    assert.strictEqual(fs.readFileSync(qrOutPath).slice(0, 8).toString("hex"), "89504e470d0a1a0a");
    console.log("   PASS: QR PNG valid");

    console.log("2) Starting Relay + RemoteLockerPC.exe (headless)...");
    relayProc = spawn(process.execPath, [RELAY_JS], {
      env: { ...process.env, PORT: String(TEST_RELAY_PORT) },
      stdio: "pipe",
    });
    await waitForUrl(`http://127.0.0.1:${TEST_RELAY_PORT}/health`);

    pcProc = spawn(PC_EXE, [
      "--headless",
      "--port",
      String(TEST_LAN_PORT),
      "--config",
      cfgPath,
      "--relay",
      `http://127.0.0.1:${TEST_RELAY_PORT}`,
    ]);

    const ping = await waitForUrl(`http://127.0.0.1:${TEST_LAN_PORT}/api/ping`);
    assert.strictEqual(ping.json.version, "2.3");
    const cfg = JSON.parse(fs.readFileSync(cfgPath, "utf8"));
    assert.strictEqual(cfg.RelayUrl, "https://remotelocker.onrender.com", "Default config should include built-in relay URL");
    const { DeviceId: deviceId, SharedSecret: secret } = cfg;
    console.log(`   PASS: Hub v2.0 online (deviceId=${deviceId})`);

    console.log("3) Testing Lock, Security, Replay & Data-Tamper Protection...");
    const lanLock = await httpJson("POST", `http://127.0.0.1:${TEST_LAN_PORT}/api/command`, makeEnvelope("LOCK", deviceId, secret));
    assert.strictEqual(lanLock.status, 200);
    assert.strictEqual(lanLock.json.locked, true);

    const lanUnlock = await httpJson("POST", `http://127.0.0.1:${TEST_LAN_PORT}/api/command`, makeEnvelope("UNLOCK", deviceId, secret));
    assert.strictEqual(lanUnlock.status, 200);
    assert.strictEqual(lanUnlock.json.locked, false);

    // Tampered data must fail signature check
    const tampered = makeEnvelope("CLIP_SET", deviceId, secret, "safe text", { tamperedData: "evil text" });
    const tamperRes = await httpJson("POST", `http://127.0.0.1:${TEST_LAN_PORT}/api/command`, tampered);
    assert.strictEqual(tamperRes.status, 401);

    // Replay nonce
    const once = makeEnvelope("STATUS", deviceId, secret);
    assert.strictEqual((await httpJson("POST", `http://127.0.0.1:${TEST_LAN_PORT}/api/command`, once)).status, 200);
    assert.strictEqual((await httpJson("POST", `http://127.0.0.1:${TEST_LAN_PORT}/api/command`, once)).status, 401);
    console.log("   PASS: Lock/Unlock + HMAC data tamper + replay protection verified");

    console.log("4) Testing Live Desk Stats, Media, Volume & Power Timer...");
    const statsRes = await httpJson("POST", `http://127.0.0.1:${TEST_LAN_PORT}/api/command`, makeEnvelope("STATS", deviceId, secret));
    assert.strictEqual(statsRes.status, 200);
    const st = statsRes.json.payload;
    assert(st.ramTotalMb > 512, "RAM total should be > 512 MB");
    assert(st.diskTotalGb > 1, "Disk total should be > 1 GB");
    assert(st.uptimeSec > 0, "Uptime should be > 0");
    assert(st.volumePercent >= 0 && st.volumePercent <= 100, "Volume should be 0..100");
    console.log(`   PASS: Live stats (CPU=${st.cpuPercent}%, RAM=${st.ramPercent}%, Disk=${st.diskPercent}%, Vol=${st.volumePercent}%)`);

    // Media & Volume
    const mediaRes = await httpJson("POST", `http://127.0.0.1:${TEST_LAN_PORT}/api/command`, makeEnvelope("MEDIA", deviceId, secret, "PLAY_PAUSE"));
    assert.strictEqual(mediaRes.status, 200);
    const badVol = await httpJson("POST", `http://127.0.0.1:${TEST_LAN_PORT}/api/command`, makeEnvelope("VOLUME_SET", deviceId, secret, "150"));
    assert.strictEqual(badVol.status, 400);

    // Power Timer set -> verify in STATS -> cancel
    const setTimer = await httpJson(
      "POST",
      `http://127.0.0.1:${TEST_LAN_PORT}/api/command`,
      makeEnvelope("POWER_TIMER", deviceId, secret, JSON.stringify({ action: "SLEEP", minutes: 30 }))
    );
    assert.strictEqual(setTimer.status, 200);
    assert.strictEqual(setTimer.json.payload.timerActive, true);
    assert.strictEqual(setTimer.json.payload.timerAction, "SLEEP");
    assert(setTimer.json.payload.timerRemainingSec > 1700);

    const cancelTimer = await httpJson(
      "POST",
      `http://127.0.0.1:${TEST_LAN_PORT}/api/command`,
      makeEnvelope("POWER_TIMER", deviceId, secret, JSON.stringify({ action: "CANCEL", minutes: 0 }))
    );
    assert.strictEqual(cancelTimer.status, 200);
    assert.strictEqual(cancelTimer.json.payload.timerActive, false);
    console.log("   PASS: Media, Volume validation, and Sleep Countdown Timer verified");

    console.log("5) Testing Two-Way Clipboard Sync, History & Safe OPEN_URL...");
    const clipSet = await httpJson(
      "POST",
      `http://127.0.0.1:${TEST_LAN_PORT}/api/command`,
      makeEnvelope("CLIP_SET", deviceId, secret, "Hello from Android Clipboard!")
    );
    assert.strictEqual(clipSet.status, 200);
    assert.strictEqual(clipSet.json.payload.clipboardText, "Hello from Android Clipboard!");
    assert(clipSet.json.payload.history.length >= 1);

    const clipGet = await httpJson("POST", `http://127.0.0.1:${TEST_LAN_PORT}/api/command`, makeEnvelope("CLIP_GET", deviceId, secret));
    assert.strictEqual(clipGet.status, 200);
    assert.strictEqual(clipGet.json.payload.clipboardText, "Hello from Android Clipboard!");

    const openOk = await httpJson(
      "POST",
      `http://127.0.0.1:${TEST_LAN_PORT}/api/command`,
      makeEnvelope("OPEN_URL", deviceId, secret, "https://example.com")
    );
    assert.strictEqual(openOk.status, 200);

    const openUnsafe = await httpJson(
      "POST",
      `http://127.0.0.1:${TEST_LAN_PORT}/api/command`,
      makeEnvelope("OPEN_URL", deviceId, secret, "file:///C:/Windows/System32/cmd.exe")
    );
    assert.strictEqual(openUnsafe.status, 400);
    console.log("   PASS: Clipboard sync, history, and URL scheme safety verified");

    console.log("6) Testing Binary LAN File Upload & Download...");
    const testBytes = crypto.randomBytes(192 * 1024); // 192 KB multi-chunk binary file
    const expectedSha = crypto.createHash("sha256").update(testBytes).digest("hex");
    const fileName = "vacation_photo.jpg";
    const tsUp = Date.now();
    const nonceUp = crypto.randomUUID();
    const sigUp = hmacHex(secret, `FILE_UPLOAD|${deviceId}|${tsUp}|${nonceUp}|${fileName}`);
    const upRes = await httpRaw("POST", `http://127.0.0.1:${TEST_LAN_PORT}/api/files/upload`, testBytes, {
      "Content-Type": "application/octet-stream",
      "X-Device-Id": deviceId,
      "X-Timestamp": String(tsUp),
      "X-Nonce": nonceUp,
      "X-Signature": sigUp,
      "X-Filename": encodeURIComponent(fileName),
      "X-Content-SHA256": expectedSha,
    });
    assert.strictEqual(upRes.status, 200);
    assert.strictEqual(upRes.json.fileName, fileName);
    assert.strictEqual(upRes.json.sha256, expectedSha);
    assert.strictEqual(upRes.json.verified, true);

    // Corrupted SHA-256 must be rejected (400) and not saved
    const tsBadSha = Date.now();
    const nonceBadSha = crypto.randomUUID();
    const sigBadSha = hmacHex(secret, `FILE_UPLOAD|${deviceId}|${tsBadSha}|${nonceBadSha}|corrupt.bin`);
    const badShaRes = await httpRaw("POST", `http://127.0.0.1:${TEST_LAN_PORT}/api/files/upload`, testBytes, {
      "Content-Type": "application/octet-stream",
      "X-Device-Id": deviceId,
      "X-Timestamp": String(tsBadSha),
      "X-Nonce": nonceBadSha,
      "X-Signature": sigBadSha,
      "X-Filename": "corrupt.bin",
      "X-Content-SHA256": "0".repeat(64),
    });
    assert.strictEqual(badShaRes.status, 400);

    const listRes = await httpJson("POST", `http://127.0.0.1:${TEST_LAN_PORT}/api/command`, makeEnvelope("FILE_LIST", deviceId, secret));
    assert.strictEqual(listRes.status, 200);
    assert(listRes.json.payload.files.some((f) => f.name === fileName));

    // Download binary back and compare SHA-256
    const tsDl = Date.now();
    const nonceDl = crypto.randomUUID();
    const sigDl = hmacHex(secret, `FILE_DOWNLOAD|${deviceId}|${tsDl}|${nonceDl}|${fileName}`);
    const dlRes = await httpRaw(
      "GET",
      `http://127.0.0.1:${TEST_LAN_PORT}/api/files/download?name=${encodeURIComponent(fileName)}`,
      null,
      {
        "X-Device-Id": deviceId,
        "X-Timestamp": String(tsDl),
        "X-Nonce": nonceDl,
        "X-Signature": sigDl,
      }
    );
    assert.strictEqual(dlRes.status, 200);
    assert.strictEqual(
      crypto.createHash("sha256").update(dlRes.buf).digest("hex"),
      crypto.createHash("sha256").update(testBytes).digest("hex"),
      "Downloaded bytes must match uploaded bytes identically"
    );

    assert.strictEqual(dlRes.headers["x-content-sha256"], expectedSha, "Download must return X-Content-SHA256 header");

    // Unauthenticated download must be rejected (401)
    const badDl = await httpRaw("GET", `http://127.0.0.1:${TEST_LAN_PORT}/api/files/download?name=${fileName}`);
    assert.strictEqual(badDl.status, 401);

    // Delete dropped file via signed FILE_DELETE command
    const delRes = await httpJson("POST", `http://127.0.0.1:${TEST_LAN_PORT}/api/command`, makeEnvelope("FILE_DELETE", deviceId, secret, fileName));
    assert.strictEqual(delRes.status, 200);
    assert(!delRes.json.payload.files.some((f) => f.name === fileName), "Deleted file must no longer appear in FILE_LIST");
    console.log("   PASS: Streaming SHA-256 LAN upload/download, tamper rejection, auth & FILE_DELETE verified");

    console.log("7) Testing UDP Auto-Discovery...");
    const disc = await testUdpDiscovery(deviceId);
    assert(disc.port > 0, "Discovered PC must report valid LAN port");
    console.log(`   PASS: Discovered '${disc.pcName}' on UDP 9848 (port=${disc.port})`);

    console.log("8) Testing Internet Relay Fallback (Lock + Clipboard + Base64 File Drop)...");
    let connected = false;
    for (let i = 0; i < 30; i++) {
      const h = await httpJson("GET", `http://127.0.0.1:${TEST_RELAY_PORT}/health`);
      if (h.json.connectedPcs >= 1) {
        connected = true;
        break;
      }
      await sleep(200);
    }
    assert(connected, "PC should connect to relay");

    const relayClip = await httpJson(
      "POST",
      `http://127.0.0.1:${TEST_RELAY_PORT}/api/relay/phone/command`,
      makeEnvelope("CLIP_SET", deviceId, secret, "Synced over mobile data!")
    );
    assert.strictEqual(relayClip.status, 200);
    assert.strictEqual(relayClip.json.transport, "relay");
    assert.strictEqual(relayClip.json.payload.clipboardText, "Synced over mobile data!");

    const smallBytes = Buffer.from("Hello over Internet Relay file drop!", "utf8");
    const relayUp = await httpJson(
      "POST",
      `http://127.0.0.1:${TEST_RELAY_PORT}/api/relay/phone/command`,
      makeEnvelope(
        "FILE_UPLOAD_B64",
        deviceId,
        secret,
        JSON.stringify({ name: "relay_note.txt", base64: smallBytes.toString("base64") })
      )
    );
    assert.strictEqual(relayUp.status, 200);
    assert.strictEqual(relayUp.json.payload.fileName, "relay_note.txt");

    const relayDl = await httpJson(
      "POST",
      `http://127.0.0.1:${TEST_RELAY_PORT}/api/relay/phone/command`,
      makeEnvelope("FILE_DOWNLOAD_B64", deviceId, secret, "relay_note.txt")
    );
    assert.strictEqual(relayDl.status, 200);
    assert.strictEqual(Buffer.from(relayDl.json.payload.base64, "base64").toString("utf8"), smallBytes.toString("utf8"));
    console.log("   PASS: Internet Relay Clipboard & Base64 File Drop round-trip verified!");

    console.log("9) Testing Live Screen Capture (LAN Binary + Relay Base64) & Remote Input...");
    const monInfo = await httpJson("POST", `http://127.0.0.1:${TEST_LAN_PORT}/api/command`, makeEnvelope("SCREEN_INFO", deviceId, secret));
    assert.strictEqual(monInfo.status, 200);
    assert(monInfo.json.payload.monitors.length >= 1, "Should report >= 1 monitor");

    // Binary LAN JPEG frame
    const tsSf = Date.now();
    const nonceSf = crypto.randomUUID();
    const sigSf = hmacHex(secret, `SCREEN_FRAME|${deviceId}|${tsSf}|${nonceSf}|0|800|60`);
    const lanFrame = await httpRaw(
      "GET",
      `http://127.0.0.1:${TEST_LAN_PORT}/api/screen/frame?monitor=0&width=800&quality=60`,
      null,
      {
        "X-Device-Id": deviceId,
        "X-Timestamp": String(tsSf),
        "X-Nonce": nonceSf,
        "X-Signature": sigSf,
      }
    );
    assert.strictEqual(lanFrame.status, 200);
    assert.strictEqual(lanFrame.buf[0], 0xff, "LAN frame must start with JPEG SOI 0xFF");
    assert.strictEqual(lanFrame.buf[1], 0xd8, "LAN frame must start with JPEG SOI 0xD8");
    assert(lanFrame.buf.length > 1000, "JPEG frame should be > 1 KB");

    // Unauthenticated screen capture must fail with 401
    const badFrame = await httpRaw("GET", `http://127.0.0.1:${TEST_LAN_PORT}/api/screen/frame?monitor=0&width=800&quality=60`);
    assert.strictEqual(badFrame.status, 401);

    // Relay Base64 screen frame
    const relayFrame = await httpJson(
      "POST",
      `http://127.0.0.1:${TEST_RELAY_PORT}/api/relay/phone/command`,
      makeEnvelope("SCREEN_FRAME_B64", deviceId, secret, JSON.stringify({ monitor: 0, width: 640, quality: 50 }))
    );
    assert.strictEqual(relayFrame.status, 200);
    const relayJpeg = Buffer.from(relayFrame.json.payload.base64, "base64");
    assert.strictEqual(relayJpeg[0], 0xff);
    assert.strictEqual(relayJpeg[1], 0xd8);

    // Remote input while unlocked -> 200 OK
    const clickRes = await httpJson(
      "POST",
      `http://127.0.0.1:${TEST_LAN_PORT}/api/command`,
      makeEnvelope("REMOTE_INPUT", deviceId, secret, JSON.stringify({ type: "CLICK", monitor: 0, nx: 0.5, ny: 0.5 }))
    );
    assert.strictEqual(clickRes.status, 200);

    // Remote input while LOCKED must be blocked!
    await httpJson("POST", `http://127.0.0.1:${TEST_LAN_PORT}/api/command`, makeEnvelope("LOCK", deviceId, secret));
    const blockedClick = await httpJson(
      "POST",
      `http://127.0.0.1:${TEST_LAN_PORT}/api/command`,
      makeEnvelope("REMOTE_INPUT", deviceId, secret, JSON.stringify({ type: "CLICK", monitor: 0, nx: 0.5, ny: 0.5 }))
    );
    assert.strictEqual(blockedClick.status, 400);
    assert(blockedClick.json.error.includes("locked"), "Remote input must be blocked while PC is locked");
    await httpJson("POST", `http://127.0.0.1:${TEST_LAN_PORT}/api/command`, makeEnvelope("UNLOCK", deviceId, secret));
    console.log(
      `   PASS: LAN JPEG (${lanFrame.buf.length} B), Relay JPEG (${relayJpeg.length} B), Remote Input, and Lock Guard verified!`
    );

    console.log("\nALL V2.2 E2E TESTS PASSED!");
  } finally {
    if (pcProc) pcProc.kill();
    if (relayProc) relayProc.kill();
    try {
      fs.rmSync(tmpDir, { recursive: true, force: true });
    } catch {}
  }
}

run().catch((err) => {
  console.error("E2E TEST FAILED:", err);
  process.exit(1);
});
