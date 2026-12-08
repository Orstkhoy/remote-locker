using System;
using System.Collections.Generic;
using System.Security.Cryptography;
using System.Text;

namespace RemoteLockerPC
{
    public static class Security
    {
        private static readonly object NonceLock = new object();
        private static readonly Dictionary<string, long> SeenNonces = new Dictionary<string, long>();
        private const long MaxClockSkewMs = 120000;   // +/- 2 minutes
        private const long NonceRetentionMs = 180000; // 3 minutes

        public static string GenerateSecretHex(int numBytes)
        {
            byte[] buf = new byte[numBytes];
            using (var rng = new RNGCryptoServiceProvider())
            {
                rng.GetBytes(buf);
            }
            return BytesToHex(buf);
        }

        public static string ComputeSha256Hex(string data)
        {
            byte[] bytes = Encoding.UTF8.GetBytes(data ?? "");
            using (var sha = SHA256.Create())
            {
                return BytesToHex(sha.ComputeHash(bytes));
            }
        }

        public static string ComputeHmacSha256Hex(string secret, string data)
        {
            byte[] keyBytes = Encoding.UTF8.GetBytes(secret);
            byte[] dataBytes = Encoding.UTF8.GetBytes(data);
            using (var hmac = new HMACSHA256(keyBytes))
            {
                byte[] hash = hmac.ComputeHash(dataBytes);
                return BytesToHex(hash);
            }
        }

        public static string HashPin(string pin, string salt)
        {
            byte[] saltBytes = Encoding.UTF8.GetBytes(salt);
            using (var pbkdf2 = new Rfc2898DeriveBytes(pin, saltBytes, 50000))
            {
                return BytesToHex(pbkdf2.GetBytes(32));
            }
        }

        public static bool VerifyPin(AppConfig cfg, string candidatePin)
        {
            if (cfg == null || string.IsNullOrEmpty(candidatePin) ||
                string.IsNullOrEmpty(cfg.EmergencyPinSalt) || string.IsNullOrEmpty(cfg.EmergencyPinHash))
            {
                return false;
            }
            string computed = HashPin(candidatePin, cfg.EmergencyPinSalt);
            return ConstantTimeEquals(computed, cfg.EmergencyPinHash);
        }

        public static long GetUnixTimeMs()
        {
            return (long)(DateTime.UtcNow - new DateTime(1970, 1, 1, 0, 0, 0, DateTimeKind.Utc)).TotalMilliseconds;
        }

        public static bool VerifyCommand(AppConfig cfg, CommandEnvelope env, out string error)
        {
            error = null;
            if (env == null)
            {
                error = "Empty command payload";
                return false;
            }
            string extra = string.IsNullOrEmpty(env.data) ? null : ComputeSha256Hex(env.data);
            return VerifyAuthCore(cfg, env.action, env.deviceId, env.timestampMs, env.nonce, env.sig, extra, out error);
        }

        public static bool VerifyHeaderAuth(
            AppConfig cfg,
            string action,
            string deviceId,
            long timestampMs,
            string nonce,
            string sig,
            string extra,
            out string error)
        {
            return VerifyAuthCore(cfg, action, deviceId, timestampMs, nonce, sig, extra, out error);
        }

        private static bool VerifyAuthCore(
            AppConfig cfg,
            string action,
            string deviceId,
            long timestampMs,
            string nonce,
            string sig,
            string extra,
            out string error)
        {
            error = null;
            if (string.IsNullOrWhiteSpace(action) ||
                string.IsNullOrWhiteSpace(deviceId) ||
                string.IsNullOrWhiteSpace(nonce) ||
                string.IsNullOrWhiteSpace(sig))
            {
                error = "Missing required fields";
                return false;
            }
            if (!ConstantTimeEquals(deviceId, cfg.DeviceId))
            {
                error = "Device ID mismatch";
                return false;
            }

            long nowMs = GetUnixTimeMs();
            if (Math.Abs(nowMs - timestampMs) > MaxClockSkewMs)
            {
                error = "Timestamp expired or clock skew too large";
                return false;
            }

            string canonical = string.IsNullOrEmpty(extra)
                ? string.Format("{0}|{1}|{2}|{3}", action.ToUpperInvariant(), deviceId, timestampMs, nonce)
                : string.Format("{0}|{1}|{2}|{3}|{4}", action.ToUpperInvariant(), deviceId, timestampMs, nonce, extra);

            string expectedSig = ComputeHmacSha256Hex(cfg.SharedSecret, canonical);
            if (!ConstantTimeEquals(expectedSig, sig.ToLowerInvariant()))
            {
                error = "Invalid signature";
                return false;
            }

            lock (NonceLock)
            {
                var expired = new List<string>();
                foreach (var kv in SeenNonces)
                {
                    if (nowMs - kv.Value > NonceRetentionMs)
                        expired.Add(kv.Key);
                }
                foreach (var k in expired)
                    SeenNonces.Remove(k);

                if (SeenNonces.ContainsKey(nonce))
                {
                    error = "Replay detected (duplicate nonce)";
                    return false;
                }
                SeenNonces[nonce] = nowMs;
            }

            return true;
        }

        public static bool ConstantTimeEquals(string a, string b)
        {
            if (a == null || b == null || a.Length != b.Length)
                return false;
            int diff = 0;
            for (int i = 0; i < a.Length; i++)
                diff |= a[i] ^ b[i];
            return diff == 0;
        }

        private static string BytesToHex(byte[] bytes)
        {
            var sb = new StringBuilder(bytes.Length * 2);
            for (int i = 0; i < bytes.Length; i++)
                sb.Append(bytes[i].ToString("x2"));
            return sb.ToString();
        }
    }
}
