using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Security.Cryptography;
using System.Text;
using System.Threading;
using System.Windows.Forms;

namespace RemoteLockerPC
{
    /// <summary>
    /// Manages two-way Windows Clipboard sync, persistent clipboard history,
    /// safe URL opening, and two-way LAN File/Photo Drop with streaming SHA-256 verification
    /// in Downloads\RemoteLocker Drops.
    /// </summary>
    public class ClipboardAndDropService : IDisposable
    {
        private const int MaxHistoryItems = 30;
        private const int StreamChunkSize = 65536; // 64 KB chunks
        private readonly object _historyLock = new object();
        private readonly string _historyPath;
        private readonly string _dropsDir;
        private readonly bool _headless;
        private readonly List<ClipboardEntry> _history = new List<ClipboardEntry>();

        private volatile bool _running = true;
        private string _lastObservedClip = "";
        private Thread _watcherThread;

        public string DropsDirectory { get { return _dropsDir; } }

        public ClipboardAndDropService(string configPath, bool headless)
        {
            _headless = headless;
            string cfgDir = Path.GetDirectoryName(configPath) ?? Environment.CurrentDirectory;
            _historyPath = Path.Combine(cfgDir, "clipboard_history.json");

            string userProfile = Environment.GetFolderPath(Environment.SpecialFolder.UserProfile);
            _dropsDir = headless
                ? Path.Combine(cfgDir, "drops")
                : Path.Combine(userProfile, "Downloads", "RemoteLocker Drops");
            Directory.CreateDirectory(_dropsDir);

            LoadHistory();

            if (!_headless)
            {
                _lastObservedClip = GetClipboardText();
                if (!string.IsNullOrWhiteSpace(_lastObservedClip))
                    AddHistoryItem(_lastObservedClip, "pc");

                _watcherThread = new Thread(RunClipboardWatcher) { IsBackground = true, Name = "ClipboardWatcher" };
                _watcherThread.Start();
            }
        }

        private void RunClipboardWatcher()
        {
            while (_running)
            {
                try
                {
                    string current = GetClipboardText();
                    if (!string.IsNullOrEmpty(current) && current != _lastObservedClip)
                    {
                        _lastObservedClip = current;
                        AddHistoryItem(current, "pc");
                    }
                }
                catch { }

                for (int i = 0; i < 12 && _running; i++)
                    Thread.Sleep(100);
            }
        }

        public string GetClipboardText()
        {
            if (_headless)
            {
                lock (_historyLock) { return _lastObservedClip ?? ""; }
            }

            string result = "";
            RunOnSta(() =>
            {
                try
                {
                    if (Clipboard.ContainsText())
                        result = Clipboard.GetText() ?? "";
                }
                catch { }
            });
            return result;
        }

        public void SetClipboardText(string text, string source = "phone")
        {
            string val = text ?? "";
            _lastObservedClip = val;

            if (!_headless)
            {
                RunOnSta(() =>
                {
                    try
                    {
                        if (val.Length > 0)
                            Clipboard.SetText(val);
                        else
                            Clipboard.Clear();
                    }
                    catch { }
                });
            }

            if (!string.IsNullOrWhiteSpace(val))
                AddHistoryItem(val, source);
        }

        public Dictionary<string, object> GetClipboardPayload()
        {
            string current = GetClipboardText();
            if (!string.IsNullOrWhiteSpace(current))
                AddHistoryItem(current, "pc");

            List<ClipboardEntry> copy;
            lock (_historyLock)
            {
                copy = new List<ClipboardEntry>(_history);
            }
            return new Dictionary<string, object>
            {
                { "clipboardText", current },
                { "history", copy }
            };
        }

        public string OpenUrl(string rawUrl)
        {
            string url = (rawUrl ?? "").Trim();
            Uri uri;
            if (!Uri.TryCreate(url, UriKind.Absolute, out uri) ||
                (uri.Scheme != Uri.UriSchemeHttp && uri.Scheme != Uri.UriSchemeHttps))
            {
                throw new ArgumentException("Only http:// and https:// URLs are allowed");
            }

            AddHistoryItem(url, "phone");
            if (!_headless)
            {
                Process.Start(new ProcessStartInfo(uri.AbsoluteUri) { UseShellExecute = true });
            }
            return uri.AbsoluteUri;
        }

        public List<Dictionary<string, object>> ListDroppedFiles()
        {
            Directory.CreateDirectory(_dropsDir);
            var files = new DirectoryInfo(_dropsDir)
                .GetFiles()
                .Where(f => !f.Name.EndsWith(".part", StringComparison.OrdinalIgnoreCase))
                .OrderByDescending(f => f.LastWriteTimeUtc)
                .Take(40)
                .Select(f => new Dictionary<string, object>
                {
                    { "name", f.Name },
                    { "sizeBytes", f.Length },
                    { "modifiedMs", (long)(f.LastWriteTimeUtc - new DateTime(1970, 1, 1, 0, 0, 0, DateTimeKind.Utc)).TotalMilliseconds }
                })
                .ToList();
            return files;
        }

        public string SaveDroppedFile(string requestedName, byte[] data)
        {
            Directory.CreateDirectory(_dropsDir);
            string safeName = SanitizeFileName(requestedName);
            string targetPath = GetUniquePath(_dropsDir, safeName);
            File.WriteAllBytes(targetPath, data);
            return Path.GetFileName(targetPath);
        }

        /// <summary>
        /// Streams an incoming binary upload directly to disk in 64 KB chunks while computing SHA-256.
        /// Eliminates RAM buffering so multi-gigabyte LAN drops work reliably.
        /// If expectedSha256 is provided and does not match, deletes the temp file and throws InvalidDataException.
        /// </summary>
        public string SaveDroppedFileStream(
            string requestedName,
            Stream inputStream,
            long contentLength,
            byte[] initialBody,
            string expectedSha256,
            Action<long, long> onProgress,
            out string actualSha256)
        {
            Directory.CreateDirectory(_dropsDir);
            string safeName = SanitizeFileName(requestedName);
            string tempPath = Path.Combine(_dropsDir, ".rl_upload_" + Guid.NewGuid().ToString("N") + ".part");
            actualSha256 = "";

            try
            {
                long totalWritten = 0;
                using (var sha = SHA256.Create())
                using (var fs = new FileStream(tempPath, FileMode.Create, FileAccess.Write, FileShare.None, StreamChunkSize))
                {
                    if (initialBody != null && initialBody.Length > 0)
                    {
                        int toWrite = (int)Math.Min(initialBody.Length, contentLength);
                        if (toWrite > 0)
                        {
                            fs.Write(initialBody, 0, toWrite);
                            sha.TransformBlock(initialBody, 0, toWrite, null, 0);
                            totalWritten += toWrite;
                            if (onProgress != null) onProgress(totalWritten, contentLength);
                        }
                    }

                    byte[] buf = new byte[StreamChunkSize];
                    long lastProgressBytes = totalWritten;
                    while (totalWritten < contentLength)
                    {
                        int want = (int)Math.Min(buf.Length, contentLength - totalWritten);
                        int n = inputStream.Read(buf, 0, want);
                        if (n <= 0)
                            throw new IOException("Upload truncated before Content-Length was reached");

                        fs.Write(buf, 0, n);
                        sha.TransformBlock(buf, 0, n, null, 0);
                        totalWritten += n;

                        if (onProgress != null && (totalWritten - lastProgressBytes >= 262144 || totalWritten == contentLength))
                        {
                            lastProgressBytes = totalWritten;
                            onProgress(totalWritten, contentLength);
                        }
                    }

                    sha.TransformFinalBlock(new byte[0], 0, 0);
                    actualSha256 = BytesToHex(sha.Hash);
                    fs.Flush();
                }

                if (!string.IsNullOrWhiteSpace(expectedSha256))
                {
                    string expectedNorm = expectedSha256.Trim().ToLowerInvariant();
                    if (!Security.ConstantTimeEquals(actualSha256, expectedNorm))
                    {
                        throw new InvalidDataException("SHA-256 checksum mismatch (expected " + expectedNorm + ", got " + actualSha256 + ")");
                    }
                }

                string targetPath = GetUniquePath(_dropsDir, safeName);
                File.Move(tempPath, targetPath);
                return Path.GetFileName(targetPath);
            }
            catch
            {
                try { if (File.Exists(tempPath)) File.Delete(tempPath); } catch { }
                throw;
            }
        }

        public static string ComputeFileSha256Hex(string fullPath)
        {
            using (var sha = SHA256.Create())
            using (var fs = new FileStream(fullPath, FileMode.Open, FileAccess.Read, FileShare.Read, StreamChunkSize))
            {
                byte[] hash = sha.ComputeHash(fs);
                return BytesToHex(hash);
            }
        }

        public bool DeleteDroppedFile(string requestedName)
        {
            string fullPath = ResolveDroppedFilePath(requestedName);
            if (fullPath == null) return false;
            File.Delete(fullPath);
            return true;
        }

        public string CopyLocalFileToDrops(string sourcePath)
        {
            if (string.IsNullOrEmpty(sourcePath) || !File.Exists(sourcePath))
                throw new FileNotFoundException("File not found");
            Directory.CreateDirectory(_dropsDir);
            string safeName = SanitizeFileName(Path.GetFileName(sourcePath));
            string targetPath = GetUniquePath(_dropsDir, safeName);
            File.Copy(sourcePath, targetPath, false);
            return Path.GetFileName(targetPath);
        }

        public string ResolveDroppedFilePath(string requestedName)
        {
            string safeName = SanitizeFileName(requestedName);
            string full = Path.GetFullPath(Path.Combine(_dropsDir, safeName));
            string dirFull = Path.GetFullPath(_dropsDir);
            if (!dirFull.EndsWith(Path.DirectorySeparatorChar.ToString()))
                dirFull += Path.DirectorySeparatorChar;
            if (!full.StartsWith(dirFull, StringComparison.OrdinalIgnoreCase) || !File.Exists(full))
                return null;
            return full;
        }

        public static string SanitizeFileName(string name)
        {
            string baseName = Path.GetFileName((name ?? "").Trim());
            if (string.IsNullOrWhiteSpace(baseName))
                baseName = "drop_" + DateTime.Now.ToString("yyyyMMdd_HHmmss") + ".bin";

            foreach (char bad in Path.GetInvalidFileNameChars())
                baseName = baseName.Replace(bad, '_');

            baseName = baseName.Replace("..", "_");
            if (baseName.Length > 120)
                baseName = baseName.Substring(baseName.Length - 120);
            return baseName;
        }

        private static string GetUniquePath(string dir, string fileName)
        {
            string path = Path.Combine(dir, fileName);
            if (!File.Exists(path)) return path;

            string stem = Path.GetFileNameWithoutExtension(fileName);
            string ext = Path.GetExtension(fileName);
            for (int i = 1; i < 1000; i++)
            {
                string candidate = Path.Combine(dir, stem + " (" + i + ")" + ext);
                if (!File.Exists(candidate)) return candidate;
            }
            return Path.Combine(dir, stem + "_" + Guid.NewGuid().ToString("N").Substring(0, 6) + ext);
        }

        private static string BytesToHex(byte[] bytes)
        {
            var sb = new StringBuilder(bytes.Length * 2);
            for (int i = 0; i < bytes.Length; i++)
                sb.Append(bytes[i].ToString("x2"));
            return sb.ToString();
        }

        private void AddHistoryItem(string text, string source)
        {
            if (string.IsNullOrWhiteSpace(text)) return;
            string clipped = text.Length > 4000 ? text.Substring(0, 4000) : text;

            lock (_historyLock)
            {
                if (_history.Count > 0 && _history[0].text == clipped)
                    return;

                _history.RemoveAll(h => h.text == clipped);
                _history.Insert(0, new ClipboardEntry
                {
                    id = Guid.NewGuid().ToString("N").Substring(0, 12),
                    text = clipped,
                    source = source,
                    timestampMs = Security.GetUnixTimeMs()
                });
                if (_history.Count > MaxHistoryItems)
                    _history.RemoveRange(MaxHistoryItems, _history.Count - MaxHistoryItems);

                SaveHistoryLocked();
            }
        }

        private void LoadHistory()
        {
            try
            {
                if (File.Exists(_historyPath))
                {
                    var loaded = JsonHelper.Deserialize<List<ClipboardEntry>>(File.ReadAllText(_historyPath));
                    if (loaded != null)
                    {
                        lock (_historyLock)
                        {
                            _history.Clear();
                            _history.AddRange(loaded.Take(MaxHistoryItems));
                        }
                    }
                }
            }
            catch { }
        }

        private void SaveHistoryLocked()
        {
            try
            {
                File.WriteAllText(_historyPath, JsonHelper.Serialize(_history));
            }
            catch { }
        }

        private static void RunOnSta(Action action)
        {
            Exception captured = null;
            var t = new Thread(() =>
            {
                try { action(); }
                catch (Exception ex) { captured = ex; }
            });
            t.SetApartmentState(ApartmentState.STA);
            t.IsBackground = true;
            t.Start();
            t.Join(1500);
            if (captured != null) throw captured;
        }

        public void Dispose()
        {
            _running = false;
        }
    }
}
