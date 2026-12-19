using System;
using System.Collections.Generic;
using System.IO;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Text;
using System.Threading;

namespace RemoteLockerPC
{
    public class NetworkService : IDisposable
    {
        public const int DiscoveryUdpPort = 9848;
        public const string DiscoveryMagic = "REMOTELOCKER_DISCOVER_V1";
        private const int MaxJsonBodyBytes = 4 * 1024 * 1024;    // 4 MB
        private const long MaxUploadBytes = 2L * 1024L * 1024L * 1024L; // 2 GB streaming LAN drop

        private readonly AppConfig _config;
        private readonly LockManager _lockManager;
        private readonly DeskControlService _desk;
        private readonly ClipboardAndDropService _clipDrop;
        private readonly ScreenService _screen;
        private volatile bool _running;

        private TcpListener _tcpListener;
        private UdpClient _udpListener;
        private Thread _httpThread;
        private Thread _udpThread;
        private Thread _relayThread;
        private CancellationTokenSource _relayCts;

        public string RelayStatus { get; private set; }
        public string LastEvent { get; private set; }
        public event Action StatusUpdated;
        public event Action<string, long, long> TransferProgress;

        public NetworkService(
            AppConfig config,
            LockManager lockManager,
            DeskControlService desk,
            ClipboardAndDropService clipDrop,
            ScreenService screen)
        {
            _config = config;
            _lockManager = lockManager;
            _desk = desk;
            _clipDrop = clipDrop;
            _screen = screen;
            RelayStatus = string.IsNullOrWhiteSpace(config.RelayUrl) ? "Disabled" : "Connecting...";
            LastEvent = "Ready";
            ServicePointManager.SecurityProtocol =
                SecurityProtocolType.Tls12 | (SecurityProtocolType)3072;
        }

        public void Start()
        {
            _running = true;

            _httpThread = new Thread(RunHttpServer) { IsBackground = true, Name = "LanHttpServer" };
            _httpThread.Start();

            _udpThread = new Thread(RunUdpDiscovery) { IsBackground = true, Name = "LanUdpDiscovery" };
            _udpThread.Start();

            RestartRelayLoop();
        }

        public void RestartRelayLoop()
        {
            if (_relayCts != null)
            {
                try { _relayCts.Cancel(); } catch { }
            }
            _relayCts = new CancellationTokenSource();

            if (string.IsNullOrWhiteSpace(_config.RelayUrl))
            {
                RelayStatus = "Disabled";
                RaiseStatusUpdated();
                return;
            }

            RelayStatus = "Connecting...";
            RaiseStatusUpdated();

            var token = _relayCts.Token;
            _relayThread = new Thread(() => RunRelayLoop(token))
            {
                IsBackground = true,
                Name = "InternetRelayClient"
            };
            _relayThread.Start();
        }

        public string GetConnectionSummary()
        {
            string lan = "LAN :" + _config.LanPort;
            string relay = string.IsNullOrWhiteSpace(_config.RelayUrl)
                ? "Relay: Off"
                : "Relay: " + RelayStatus;
            return lan + "  •  " + relay;
        }

        public static string GetPrimaryLanIp()
        {
            try
            {
                using (var sock = new Socket(AddressFamily.InterNetwork, SocketType.Dgram, 0))
                {
                    sock.Connect("8.8.8.8", 65530);
                    var ep = sock.LocalEndPoint as IPEndPoint;
                    if (ep != null && !IPAddress.IsLoopback(ep.Address))
                        return ep.Address.ToString();
                }
            }
            catch { }

            try
            {
                foreach (var ni in NetworkInterface.GetAllNetworkInterfaces())
                {
                    if (ni.OperationalStatus != OperationalStatus.Up) continue;
                    if (ni.NetworkInterfaceType == NetworkInterfaceType.Loopback) continue;
                    foreach (var ua in ni.GetIPProperties().UnicastAddresses)
                    {
                        if (ua.Address.AddressFamily == AddressFamily.InterNetwork)
                            return ua.Address.ToString();
                    }
                }
            }
            catch { }

            return "127.0.0.1";
        }

        public string BuildPairingUri()
        {
            string host = GetPrimaryLanIp();
            string sb = "remotelocker://pair" +
                "?id=" + Uri.EscapeDataString(_config.DeviceId) +
                "&secret=" + Uri.EscapeDataString(_config.SharedSecret) +
                "&host=" + Uri.EscapeDataString(host) +
                "&port=" + _config.LanPort +
                "&name=" + Uri.EscapeDataString(_config.PcName ?? Environment.MachineName);
            if (!string.IsNullOrWhiteSpace(_config.RelayUrl))
            {
                sb += "&relay=" + Uri.EscapeDataString(_config.RelayUrl.Trim().TrimEnd('/'));
            }
            return sb;
        }

        private void RunHttpServer()
        {
            try
            {
                _tcpListener = new TcpListener(IPAddress.Any, _config.LanPort);
                _tcpListener.Start();

                while (_running)
                {
                    TcpClient client;
                    try
                    {
                        client = _tcpListener.AcceptTcpClient();
                    }
                    catch (SocketException)
                    {
                        if (!_running) break;
                        continue;
                    }
                    catch (ObjectDisposedException)
                    {
                        break;
                    }

                    ThreadPool.QueueUserWorkItem(_ => HandleHttpClient(client));
                }
            }
            catch (Exception ex)
            {
                LastEvent = "LAN server error: " + ex.Message;
                RaiseStatusUpdated();
            }
        }

        private void HandleHttpClient(TcpClient client)
        {
            using (client)
            {
                try
                {
                    client.ReceiveTimeout = 30000;
                    client.SendTimeout = 30000;
                    using (NetworkStream stream = client.GetStream())
                    {
                        string method, path, query;
                        Dictionary<string, string> headers;
                        byte[] initialBody;
                        long contentLength;

                        if (!ReadHttpHeaders(stream, out method, out path, out query, out headers, out contentLength, out initialBody))
                            return;

                        if (method == "OPTIONS")
                        {
                            WriteHttpResponse(stream, 204, "No Content", "");
                            return;
                        }

                        if (method == "GET" && (path == "/api/ping" || path == "/health"))
                        {
                            var ping = new Dictionary<string, object>
                            {
                                { "ok", true },
                                { "app", "RemoteLocker" },
                                { "version", "2.3" },
                                { "deviceId", _config.DeviceId },
                                { "pcName", _config.PcName },
                                { "locked", _lockManager.IsLocked }
                            };
                            WriteHttpResponse(stream, 200, "OK", JsonHelper.Serialize(ping));
                            return;
                        }

                        // Binary file upload over LAN (up to 50 MB)
                        if (method == "POST" && path == "/api/files/upload")
                        {
                            HandleBinaryFileUpload(client, stream, headers, contentLength, initialBody);
                            return;
                        }

                        // Binary file download over LAN
                        if (method == "GET" && path == "/api/files/download")
                        {
                            HandleBinaryFileDownload(client, stream, headers, query);
                            return;
                        }

                        // Binary live screen JPEG frame over LAN (fast, zero Base64 overhead)
                        if (method == "GET" && path == "/api/screen/frame")
                        {
                            HandleBinaryScreenFrame(stream, headers, query);
                            return;
                        }

                        if (method == "POST" && path == "/api/command")
                        {
                            if (contentLength < 0 || contentLength > MaxJsonBodyBytes)
                            {
                                WriteHttpResponse(stream, 413, "Payload Too Large", "{\"ok\":false,\"error\":\"Payload too large\"}");
                                return;
                            }
                            byte[] bodyBytes = ReadRemainingBody(stream, initialBody, (int)contentLength);
                            string body = Encoding.UTF8.GetString(bodyBytes);

                            CommandEnvelope env = null;
                            try { env = JsonHelper.Deserialize<CommandEnvelope>(body); }
                            catch { }

                            int statusCode;
                            CommandResponse resp = ProcessSignedCommand(env, "lan", out statusCode);
                            string statusText = statusCode == 200 ? "OK" : (statusCode == 401 ? "Unauthorized" : "Bad Request");
                            WriteHttpResponse(stream, statusCode, statusText, JsonHelper.Serialize(resp));
                            return;
                        }

                        WriteHttpResponse(stream, 404, "Not Found", "{\"ok\":false,\"error\":\"Not found\"}");
                    }
                }
                catch { }
            }
        }

        private void HandleBinaryFileUpload(
            TcpClient client,
            NetworkStream stream,
            Dictionary<string, string> headers,
            long contentLength,
            byte[] initialBody)
        {
            if (contentLength <= 0 || contentLength > MaxUploadBytes)
            {
                WriteHttpResponse(stream, 413, "Payload Too Large", "{\"ok\":false,\"error\":\"File size must be between 1 byte and 2 GB\"}");
                return;
            }

            string rawName = GetHeader(headers, "x-filename");
            string decodedName = string.IsNullOrEmpty(rawName) ? "drop.bin" : Uri.UnescapeDataString(rawName);
            string safeName = ClipboardAndDropService.SanitizeFileName(decodedName);

            string err;
            if (!VerifyHeaders(headers, "FILE_UPLOAD", safeName, out err))
            {
                WriteHttpResponse(stream, 401, "Unauthorized", JsonHelper.Serialize(new Dictionary<string, object>
                {
                    { "ok", false }, { "error", err }
                }));
                return;
            }

            string expectedSha = GetHeader(headers, "x-content-sha256");

            try
            {
                client.ReceiveTimeout = 300000; // 5 min for large LAN transfers
                string actualSha;
                string savedName = _clipDrop.SaveDroppedFileStream(
                    safeName,
                    stream,
                    contentLength,
                    initialBody,
                    expectedSha,
                    (written, total) => RaiseTransferProgress("Receiving " + safeName, written, total),
                    out actualSha);

                RaiseTransferProgress("", 0, 0);
                LastEvent = "LAN Drop received: " + savedName + " (" + FormatSize(contentLength) + ", SHA-256 OK)";
                RaiseStatusUpdated();
                WriteHttpResponse(stream, 200, "OK", JsonHelper.Serialize(new Dictionary<string, object>
                {
                    { "ok", true },
                    { "fileName", savedName },
                    { "sizeBytes", contentLength },
                    { "sha256", actualSha },
                    { "verified", !string.IsNullOrWhiteSpace(expectedSha) },
                    { "folder", _clipDrop.DropsDirectory },
                    { "transport", "lan" }
                }));
            }
            catch (InvalidDataException ex)
            {
                RaiseTransferProgress("", 0, 0);
                LastEvent = "LAN Drop rejected: " + ex.Message;
                RaiseStatusUpdated();
                WriteHttpResponse(stream, 400, "Bad Request", JsonHelper.Serialize(new Dictionary<string, object>
                {
                    { "ok", false }, { "error", ex.Message }
                }));
            }
            catch (Exception ex)
            {
                RaiseTransferProgress("", 0, 0);
                WriteHttpResponse(stream, 500, "Internal Server Error", JsonHelper.Serialize(new Dictionary<string, object>
                {
                    { "ok", false }, { "error", ex.Message }
                }));
            }
        }

        private void HandleBinaryFileDownload(TcpClient client, NetworkStream stream, Dictionary<string, string> headers, string query)
        {
            string rawName = GetQueryParam(query, "name");
            string safeName = ClipboardAndDropService.SanitizeFileName(rawName);

            string err;
            if (!VerifyHeaders(headers, "FILE_DOWNLOAD", safeName, out err))
            {
                WriteHttpResponse(stream, 401, "Unauthorized", JsonHelper.Serialize(new Dictionary<string, object>
                {
                    { "ok", false }, { "error", err }
                }));
                return;
            }

            string fullPath = _clipDrop.ResolveDroppedFilePath(safeName);
            if (fullPath == null)
            {
                WriteHttpResponse(stream, 404, "Not Found", "{\"ok\":false,\"error\":\"File not found\"}");
                return;
            }

            try
            {
                client.SendTimeout = 300000;
                var fi = new FileInfo(fullPath);
                string sha256 = ClipboardAndDropService.ComputeFileSha256Hex(fullPath);
                string headerStr =
                    "HTTP/1.1 200 OK\r\n" +
                    "Content-Type: application/octet-stream\r\n" +
                    "Content-Length: " + fi.Length + "\r\n" +
                    "X-Content-SHA256: " + sha256 + "\r\n" +
                    "Content-Disposition: attachment; filename=\"" + fi.Name.Replace("\"", "_") + "\"\r\n" +
                    "Connection: close\r\n\r\n";
                byte[] hBytes = Encoding.ASCII.GetBytes(headerStr);
                stream.Write(hBytes, 0, hBytes.Length);

                long sent = 0;
                long lastProgress = 0;
                using (var fs = File.OpenRead(fullPath))
                {
                    byte[] buf = new byte[65536];
                    int read;
                    while ((read = fs.Read(buf, 0, buf.Length)) > 0)
                    {
                        stream.Write(buf, 0, read);
                        sent += read;
                        if (sent - lastProgress >= 262144 || sent == fi.Length)
                        {
                            lastProgress = sent;
                            RaiseTransferProgress("Sending " + fi.Name, sent, fi.Length);
                        }
                    }
                }
                stream.Flush();
                RaiseTransferProgress("", 0, 0);
                LastEvent = "LAN Drop sent to phone: " + fi.Name + " (" + FormatSize(fi.Length) + ")";
                RaiseStatusUpdated();
            }
            catch
            {
                RaiseTransferProgress("", 0, 0);
            }
        }

        private void HandleBinaryScreenFrame(NetworkStream stream, Dictionary<string, string> headers, string query)
        {
            int monitor = 0;
            int width = 960;
            int quality = 60;
            int.TryParse(GetQueryParam(query, "monitor"), out monitor);
            if (!int.TryParse(GetQueryParam(query, "width"), out width) || width <= 0) width = 960;
            if (!int.TryParse(GetQueryParam(query, "quality"), out quality) || quality <= 0) quality = 60;

            string extra = monitor + "|" + width + "|" + quality;
            string err;
            if (!VerifyHeaders(headers, "SCREEN_FRAME", extra, out err))
            {
                WriteHttpResponse(stream, 401, "Unauthorized", JsonHelper.Serialize(new Dictionary<string, object>
                {
                    { "ok", false }, { "error", err }
                }));
                return;
            }

            try
            {
                CapturedFrame frame = _screen.CaptureMonitorJpeg(monitor, width, quality);
                string headerStr =
                    "HTTP/1.1 200 OK\r\n" +
                    "Content-Type: image/jpeg\r\n" +
                    "Content-Length: " + frame.JpegBytes.Length + "\r\n" +
                    "X-Frame-Width: " + frame.Width + "\r\n" +
                    "X-Frame-Height: " + frame.Height + "\r\n" +
                    "X-Monitor-Count: " + frame.MonitorCount + "\r\n" +
                    "X-Monitor-Index: " + frame.MonitorIndex + "\r\n" +
                    "Cache-Control: no-store\r\n" +
                    "Connection: close\r\n\r\n";
                byte[] hBytes = Encoding.ASCII.GetBytes(headerStr);
                stream.Write(hBytes, 0, hBytes.Length);
                stream.Write(frame.JpegBytes, 0, frame.JpegBytes.Length);
                stream.Flush();
            }
            catch (Exception ex)
            {
                WriteHttpResponse(stream, 500, "Internal Server Error", JsonHelper.Serialize(new Dictionary<string, object>
                {
                    { "ok", false }, { "error", ex.Message }
                }));
            }
        }

        private bool VerifyHeaders(Dictionary<string, string> headers, string action, string extra, out string error)
        {
            string devId = GetHeader(headers, "x-device-id");
            string tsStr = GetHeader(headers, "x-timestamp");
            string nonce = GetHeader(headers, "x-nonce");
            string sig = GetHeader(headers, "x-signature");
            long ts;
            if (!long.TryParse(tsStr, out ts))
            {
                error = "Invalid X-Timestamp header";
                return false;
            }
            return Security.VerifyHeaderAuth(_config, action, devId, ts, nonce, sig, extra, out error);
        }

        private static string GetHeader(Dictionary<string, string> headers, string key)
        {
            string v;
            return headers.TryGetValue(key.ToLowerInvariant(), out v) ? v : "";
        }

        private static string GetQueryParam(string query, string key)
        {
            if (string.IsNullOrEmpty(query)) return "";
            string[] pairs = query.TrimStart('?').Split('&');
            foreach (string pair in pairs)
            {
                int eq = pair.IndexOf('=');
                if (eq > 0)
                {
                    string k = Uri.UnescapeDataString(pair.Substring(0, eq));
                    if (string.Equals(k, key, StringComparison.OrdinalIgnoreCase))
                        return Uri.UnescapeDataString(pair.Substring(eq + 1).Replace("+", " "));
                }
            }
            return "";
        }

        private static bool ReadHttpHeaders(
            NetworkStream stream,
            out string method,
            out string path,
            out string query,
            out Dictionary<string, string> headers,
            out long contentLength,
            out byte[] initialBody)
        {
            method = null;
            path = null;
            query = "";
            headers = new Dictionary<string, string>();
            contentLength = 0;
            initialBody = new byte[0];

            byte[] buffer = new byte[32768];
            int totalRead = 0;
            int headerEnd = -1;

            while (totalRead < buffer.Length)
            {
                int n = stream.Read(buffer, totalRead, buffer.Length - totalRead);
                if (n <= 0) break;
                totalRead += n;
                headerEnd = FindHeaderEnd(buffer, totalRead);
                if (headerEnd >= 0) break;
            }

            if (headerEnd < 0) return false;

            string headerText = Encoding.ASCII.GetString(buffer, 0, headerEnd);
            string[] lines = headerText.Split(new[] { "\r\n" }, StringSplitOptions.None);
            if (lines.Length == 0) return false;

            string[] reqParts = lines[0].Split(' ');
            if (reqParts.Length < 2) return false;
            method = reqParts[0].ToUpperInvariant();
            string rawPath = reqParts[1];
            int qIdx = rawPath.IndexOf('?');
            if (qIdx >= 0)
            {
                path = rawPath.Substring(0, qIdx);
                query = rawPath.Substring(qIdx + 1);
            }
            else
            {
                path = rawPath;
            }

            for (int i = 1; i < lines.Length; i++)
            {
                int colon = lines[i].IndexOf(':');
                if (colon > 0)
                {
                    string name = lines[i].Substring(0, colon).Trim().ToLowerInvariant();
                    string val = lines[i].Substring(colon + 1).Trim();
                    headers[name] = val;
                    if (name == "content-length")
                        long.TryParse(val, out contentLength);
                }
            }

            int bodyStart = headerEnd + 4;
            int alreadyHave = totalRead - bodyStart;
            if (alreadyHave > 0)
            {
                initialBody = new byte[alreadyHave];
                Buffer.BlockCopy(buffer, bodyStart, initialBody, 0, alreadyHave);
            }
            return true;
        }

        private static byte[] ReadRemainingBody(NetworkStream stream, byte[] initialBody, int contentLength)
        {
            if (contentLength <= 0) return new byte[0];
            byte[] result = new byte[contentLength];
            int copied = Math.Min(initialBody.Length, contentLength);
            if (copied > 0)
                Buffer.BlockCopy(initialBody, 0, result, 0, copied);

            int offset = copied;
            while (offset < contentLength)
            {
                int n = stream.Read(result, offset, contentLength - offset);
                if (n <= 0) break;
                offset += n;
            }
            return result;
        }

        private static int FindHeaderEnd(byte[] buf, int len)
        {
            for (int i = 0; i <= len - 4; i++)
            {
                if (buf[i] == 13 && buf[i + 1] == 10 && buf[i + 2] == 13 && buf[i + 3] == 10)
                    return i;
            }
            return -1;
        }

        private static void WriteHttpResponse(NetworkStream stream, int code, string reason, string jsonBody)
        {
            byte[] bodyBytes = Encoding.UTF8.GetBytes(jsonBody ?? "");
            string headers =
                "HTTP/1.1 " + code + " " + reason + "\r\n" +
                "Content-Type: application/json; charset=utf-8\r\n" +
                "Content-Length: " + bodyBytes.Length + "\r\n" +
                "Access-Control-Allow-Origin: *\r\n" +
                "Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n" +
                "Access-Control-Allow-Headers: Content-Type, X-Device-Id, X-Timestamp, X-Nonce, X-Signature, X-Filename, X-Content-SHA256\r\n" +
                "Connection: close\r\n\r\n";
            byte[] headerBytes = Encoding.ASCII.GetBytes(headers);
            stream.Write(headerBytes, 0, headerBytes.Length);
            if (bodyBytes.Length > 0)
                stream.Write(bodyBytes, 0, bodyBytes.Length);
            stream.Flush();
        }

        public CommandResponse ProcessSignedCommand(CommandEnvelope env, string transport, out int statusCode)
        {
            string err;
            if (!Security.VerifyCommand(_config, env, out err))
            {
                statusCode = 401;
                LastEvent = "Rejected (" + transport + "): " + err;
                RaiseStatusUpdated();
                return new CommandResponse
                {
                    ok = false,
                    locked = _lockManager.IsLocked,
                    pcName = _config.PcName,
                    deviceId = _config.DeviceId,
                    error = err,
                    transport = transport
                };
            }

            string action = env.action.ToUpperInvariant();
            statusCode = 200;
            string message = "OK";
            Dictionary<string, object> payload = null;

            try
            {
                switch (action)
                {
                    case "LOCK":
                        _lockManager.Lock();
                        message = "PC locked";
                        LastEvent = "Locked via " + transport.ToUpperInvariant() + " at " + DateTime.Now.ToString("HH:mm:ss");
                        break;

                    case "UNLOCK":
                        _lockManager.Unlock();
                        message = "PC unlocked";
                        LastEvent = "Unlocked via " + transport.ToUpperInvariant() + " at " + DateTime.Now.ToString("HH:mm:ss");
                        break;

                    case "STATUS":
                        message = _lockManager.IsLocked ? "Locked" : "Unlocked";
                        break;

                    case "STATS":
                        payload = _desk.GetStatsSnapshot();
                        message = "Stats OK";
                        break;

                    case "MEDIA":
                        message = _desk.SendMediaKey(env.data);
                        LastEvent = "Media: " + message;
                        break;

                    case "VOLUME_SET":
                        payload = _desk.HandleVolume(env.data);
                        message = "Volume updated";
                        break;

                    case "POWER":
                        message = _desk.ExecutePower(env.data);
                        LastEvent = message;
                        break;

                    case "POWER_TIMER":
                        var timerArgs = JsonHelper.Deserialize<Dictionary<string, object>>(env.data ?? "{}");
                        string tAct = timerArgs != null && timerArgs.ContainsKey("action") ? Convert.ToString(timerArgs["action"]) : "CANCEL";
                        int tMin = timerArgs != null && timerArgs.ContainsKey("minutes") ? Convert.ToInt32(timerArgs["minutes"]) : 0;
                        payload = _desk.SetPowerTimer(tAct, tMin);
                        message = tAct == "CANCEL" ? "Timer cancelled" : ("Timer set: " + tAct + " in " + tMin + "m");
                        LastEvent = message;
                        break;

                    case "CLIP_GET":
                        payload = _clipDrop.GetClipboardPayload();
                        message = "Clipboard fetched";
                        break;

                    case "CLIP_SET":
                        _clipDrop.SetClipboardText(env.data ?? "", "phone");
                        payload = _clipDrop.GetClipboardPayload();
                        message = "Copied to PC clipboard";
                        LastEvent = "Clipboard updated from phone";
                        break;

                    case "OPEN_URL":
                        string opened = _clipDrop.OpenUrl(env.data);
                        message = "Opened in PC browser";
                        LastEvent = "Opened URL from phone";
                        payload = new Dictionary<string, object> { { "url", opened } };
                        break;

                    case "FILE_LIST":
                        payload = new Dictionary<string, object>
                        {
                            { "folder", _clipDrop.DropsDirectory },
                            { "files", _clipDrop.ListDroppedFiles() }
                        };
                        message = "File list OK";
                        break;

                    case "FILE_DELETE":
                        string delName = (env.data ?? "").Trim();
                        if (!_clipDrop.DeleteDroppedFile(delName))
                            throw new FileNotFoundException("File not found");
                        payload = new Dictionary<string, object>
                        {
                            { "deleted", ClipboardAndDropService.SanitizeFileName(delName) },
                            { "files", _clipDrop.ListDroppedFiles() }
                        };
                        message = "Deleted " + ClipboardAndDropService.SanitizeFileName(delName);
                        LastEvent = "Deleted dropped file: " + ClipboardAndDropService.SanitizeFileName(delName);
                        break;

                    case "FILE_UPLOAD_B64":
                        var upObj = JsonHelper.Deserialize<Dictionary<string, object>>(env.data ?? "{}");
                        string fName = upObj != null && upObj.ContainsKey("name") ? Convert.ToString(upObj["name"]) : "drop.bin";
                        string b64 = upObj != null && upObj.ContainsKey("base64") ? Convert.ToString(upObj["base64"]) : "";
                        byte[] raw = Convert.FromBase64String(b64);
                        string saved = _clipDrop.SaveDroppedFile(fName, raw);
                        payload = new Dictionary<string, object>
                        {
                            { "fileName", saved },
                            { "sizeBytes", raw.Length },
                            { "folder", _clipDrop.DropsDirectory }
                        };
                        message = "Dropped " + saved;
                        LastEvent = "File dropped (" + transport.ToUpperInvariant() + "): " + saved;
                        break;

                    case "FILE_DOWNLOAD_B64":
                        string reqName = (env.data ?? "").Trim();
                        string resolved = _clipDrop.ResolveDroppedFilePath(reqName);
                        if (resolved == null)
                            throw new FileNotFoundException("File not found");
                        var info = new FileInfo(resolved);
                        if (info.Length > 2600000)
                            throw new InvalidOperationException("File exceeds 2.5 MB relay limit — connect to Wi-Fi LAN for large files");
                        byte[] content = File.ReadAllBytes(resolved);
                        payload = new Dictionary<string, object>
                        {
                            { "fileName", info.Name },
                            { "sizeBytes", content.Length },
                            { "base64", Convert.ToBase64String(content) }
                        };
                        message = "Downloaded " + info.Name;
                        break;

                    case "SCREEN_INFO":
                        payload = new Dictionary<string, object>
                        {
                            { "monitors", _screen.GetMonitorsInfo() }
                        };
                        message = "Screen info OK";
                        break;

                    case "SCREEN_FRAME_B64":
                        var sfArgs = JsonHelper.Deserialize<Dictionary<string, object>>(env.data ?? "{}");
                        int sMon = sfArgs != null && sfArgs.ContainsKey("monitor") ? Convert.ToInt32(sfArgs["monitor"]) : 0;
                        int sW = sfArgs != null && sfArgs.ContainsKey("width") ? Convert.ToInt32(sfArgs["width"]) : 720;
                        int sQ = sfArgs != null && sfArgs.ContainsKey("quality") ? Convert.ToInt32(sfArgs["quality"]) : 55;
                        CapturedFrame b64Frame = _screen.CaptureMonitorJpeg(sMon, sW, sQ);
                        payload = new Dictionary<string, object>
                        {
                            { "width", b64Frame.Width },
                            { "height", b64Frame.Height },
                            { "monitorIndex", b64Frame.MonitorIndex },
                            { "monitorCount", b64Frame.MonitorCount },
                            { "monitors", _screen.GetMonitorsInfo() },
                            { "base64", Convert.ToBase64String(b64Frame.JpegBytes) }
                        };
                        message = "Frame captured";
                        break;

                    case "REMOTE_INPUT":
                        if (_lockManager.IsLocked)
                            throw new InvalidOperationException("PC is locked — unlock first to use remote control");
                        var inArgs = JsonHelper.Deserialize<Dictionary<string, object>>(env.data ?? "{}");
                        message = _screen.HandleRemoteInput(inArgs);
                        break;

                    default:
                        statusCode = 400;
                        return new CommandResponse
                        {
                            ok = false,
                            locked = _lockManager.IsLocked,
                            pcName = _config.PcName,
                            deviceId = _config.DeviceId,
                            error = "Unknown action: " + env.action,
                            transport = transport
                        };
                }
            }
            catch (Exception ex)
            {
                statusCode = 400;
                return new CommandResponse
                {
                    ok = false,
                    locked = _lockManager.IsLocked,
                    pcName = _config.PcName,
                    deviceId = _config.DeviceId,
                    error = ex.Message,
                    transport = transport
                };
            }

            if (action != "STATS" && action != "CLIP_GET" && action != "FILE_LIST" &&
                action != "SCREEN_INFO" && action != "SCREEN_FRAME_B64" && action != "REMOTE_INPUT")
                RaiseStatusUpdated();

            return new CommandResponse
            {
                ok = true,
                locked = _lockManager.IsLocked,
                pcName = _config.PcName,
                deviceId = _config.DeviceId,
                message = message,
                transport = transport,
                payload = payload
            };
        }

        private void RunUdpDiscovery()
        {
            try
            {
                _udpListener = new UdpClient();
                _udpListener.Client.SetSocketOption(SocketOptionLevel.Socket, SocketOptionName.ReuseAddress, true);
                _udpListener.Client.Bind(new IPEndPoint(IPAddress.Any, DiscoveryUdpPort));

                while (_running)
                {
                    try
                    {
                        var remoteEp = new IPEndPoint(IPAddress.Any, 0);
                        byte[] data = _udpListener.Receive(ref remoteEp);
                        string msg = Encoding.UTF8.GetString(data).Trim();
                        if (msg == DiscoveryMagic)
                        {
                            var replyObj = new Dictionary<string, object>
                            {
                                { "app", "RemoteLocker" },
                                { "deviceId", _config.DeviceId },
                                { "pcName", _config.PcName },
                                { "port", _config.LanPort },
                                { "locked", _lockManager.IsLocked }
                            };
                            byte[] replyBytes = Encoding.UTF8.GetBytes(JsonHelper.Serialize(replyObj));
                            _udpListener.Send(replyBytes, replyBytes.Length, remoteEp);
                        }
                    }
                    catch (SocketException)
                    {
                        if (!_running) break;
                    }
                    catch (ObjectDisposedException)
                    {
                        break;
                    }
                }
            }
            catch { }
        }

        private void RunRelayLoop(CancellationToken token)
        {
            int backoffMs = 2000;
            while (_running && !token.IsCancellationRequested)
            {
                string baseUrl = (_config.RelayUrl ?? "").Trim().TrimEnd('/');
                if (string.IsNullOrEmpty(baseUrl))
                {
                    RelayStatus = "Disabled";
                    RaiseStatusUpdated();
                    return;
                }

                try
                {
                    string pollUrl = baseUrl + "/api/relay/pc/poll?deviceId=" + Uri.EscapeDataString(_config.DeviceId);
                    var req = (HttpWebRequest)WebRequest.Create(pollUrl);
                    req.Method = "GET";
                    req.Timeout = 35000;
                    req.ReadWriteTimeout = 35000;
                    req.KeepAlive = true;

                    using (token.Register(() => { try { req.Abort(); } catch { } }))
                    using (var resp = (HttpWebResponse)req.GetResponse())
                    {
                        backoffMs = 2000;
                        if (RelayStatus != "Connected")
                        {
                            RelayStatus = "Connected";
                            RaiseStatusUpdated();
                        }

                        if (resp.StatusCode == HttpStatusCode.OK)
                        {
                            using (var sr = new StreamReader(resp.GetResponseStream(), Encoding.UTF8))
                            {
                                string body = sr.ReadToEnd();
                                var poll = JsonHelper.Deserialize<RelayPollResult>(body);
                                if (poll != null && !string.IsNullOrEmpty(poll.reqId))
                                {
                                    int statusCode;
                                    var cmdResp = ProcessSignedCommand(poll.envelope, "relay", out statusCode);
                                    PostRelayReply(baseUrl, poll.reqId, cmdResp);
                                }
                            }
                        }
                    }
                }
                catch (WebException wex)
                {
                    if (token.IsCancellationRequested || !_running) break;
                    var httpResp = wex.Response as HttpWebResponse;
                    if (httpResp != null && httpResp.StatusCode == HttpStatusCode.NoContent)
                    {
                        backoffMs = 2000;
                        RelayStatus = "Connected";
                        RaiseStatusUpdated();
                        continue;
                    }
                    RelayStatus = "Reconnecting...";
                    RaiseStatusUpdated();
                    WaitWithCancel(backoffMs, token);
                    backoffMs = Math.Min(backoffMs * 2, 10000);
                }
                catch
                {
                    if (token.IsCancellationRequested || !_running) break;
                    RelayStatus = "Reconnecting...";
                    RaiseStatusUpdated();
                    WaitWithCancel(backoffMs, token);
                    backoffMs = Math.Min(backoffMs * 2, 10000);
                }
            }
        }

        private static void PostRelayReply(string baseUrl, string reqId, CommandResponse response)
        {
            try
            {
                var payload = new Dictionary<string, object>
                {
                    { "reqId", reqId },
                    { "response", response }
                };
                byte[] data = Encoding.UTF8.GetBytes(JsonHelper.Serialize(payload));
                var req = (HttpWebRequest)WebRequest.Create(baseUrl + "/api/relay/pc/reply");
                req.Method = "POST";
                req.ContentType = "application/json; charset=utf-8";
                req.ContentLength = data.Length;
                req.Timeout = 15000;
                using (var s = req.GetRequestStream())
                    s.Write(data, 0, data.Length);
                using (var resp = (HttpWebResponse)req.GetResponse()) { }
            }
            catch { }
        }

        private static void WaitWithCancel(int ms, CancellationToken token)
        {
            try { token.WaitHandle.WaitOne(ms); } catch { }
        }

        private static string FormatSize(long bytes)
        {
            if (bytes < 1024) return bytes + " B";
            if (bytes < 1024 * 1024) return Math.Round(bytes / 1024.0, 1) + " KB";
            if (bytes < 1024L * 1024L * 1024L) return Math.Round(bytes / (1024.0 * 1024.0), 2) + " MB";
            return Math.Round(bytes / (1024.0 * 1024.0 * 1024.0), 2) + " GB";
        }

        private void RaiseStatusUpdated()
        {
            var handler = StatusUpdated;
            if (handler != null) handler();
        }

        private void RaiseTransferProgress(string label, long transferred, long total)
        {
            var handler = TransferProgress;
            if (handler != null) handler(label, transferred, total);
        }

        public void Dispose()
        {
            _running = false;
            try { if (_relayCts != null) _relayCts.Cancel(); } catch { }
            try { if (_tcpListener != null) _tcpListener.Stop(); } catch { }
            try { if (_udpListener != null) _udpListener.Close(); } catch { }
        }
    }
}
