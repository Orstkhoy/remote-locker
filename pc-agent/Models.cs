using System;
using System.Collections.Generic;
using System.IO;
using System.Web.Script.Serialization;

namespace RemoteLockerPC
{
    public class AppConfig
    {
        public string DeviceId { get; set; }
        public string SharedSecret { get; set; }
        public string PcName { get; set; }
        public int LanPort { get; set; }
        public string RelayUrl { get; set; }
        public string EmergencyPinSalt { get; set; }
        public string EmergencyPinHash { get; set; }
        public bool UsingDefaultPin { get; set; }

        public AppConfig()
        {
            LanPort = 9847;
            RelayUrl = ConfigStore.DefaultRelayUrl;
            PcName = Environment.MachineName;
            UsingDefaultPin = true;
        }
    }

    public class CommandEnvelope
    {
        public string action { get; set; }
        public string deviceId { get; set; }
        public long timestampMs { get; set; }
        public string nonce { get; set; }
        public string data { get; set; }
        public string sig { get; set; }
    }

    public class CommandResponse
    {
        public bool ok { get; set; }
        public bool locked { get; set; }
        public string pcName { get; set; }
        public string deviceId { get; set; }
        public string message { get; set; }
        public string error { get; set; }
        public string transport { get; set; }
        public Dictionary<string, object> payload { get; set; }
    }

    public class RelayPollResult
    {
        public string reqId { get; set; }
        public CommandEnvelope envelope { get; set; }
    }

    public class ClipboardEntry
    {
        public string id { get; set; }
        public string text { get; set; }
        public string source { get; set; }
        public long timestampMs { get; set; }
    }

    public static class JsonHelper
    {
        private static JavaScriptSerializer CreateSerializer()
        {
            return new JavaScriptSerializer { MaxJsonLength = 12 * 1024 * 1024 };
        }

        public static string Serialize(object obj)
        {
            return CreateSerializer().Serialize(obj);
        }

        public static T Deserialize<T>(string json)
        {
            return CreateSerializer().Deserialize<T>(json);
        }
    }

    public static class ConfigStore
    {
        public const string DefaultEmergencyPin = "246810";
        public const string DefaultRelayUrl = "https://remotelocker.onrender.com";

        public static string GetDefaultConfigPath()
        {
            string dir = Path.Combine(
                Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData),
                "RemoteLocker");
            Directory.CreateDirectory(dir);
            return Path.Combine(dir, "config.json");
        }

        public static AppConfig LoadOrCreate(string path)
        {
            string dir = Path.GetDirectoryName(path);
            if (!string.IsNullOrEmpty(dir))
                Directory.CreateDirectory(dir);

            if (File.Exists(path))
            {
                try
                {
                    string json = File.ReadAllText(path);
                    var cfg = JsonHelper.Deserialize<AppConfig>(json);
                    if (cfg != null && !string.IsNullOrWhiteSpace(cfg.DeviceId) && !string.IsNullOrWhiteSpace(cfg.SharedSecret))
                    {
                        if (cfg.LanPort <= 0 || cfg.LanPort > 65535) cfg.LanPort = 9847;
                        if (string.IsNullOrWhiteSpace(cfg.PcName)) cfg.PcName = Environment.MachineName;
                        if (string.IsNullOrWhiteSpace(cfg.EmergencyPinHash))
                        {
                            SetEmergencyPin(cfg, DefaultEmergencyPin, true);
                            Save(path, cfg);
                        }
                        return cfg;
                    }
                }
                catch { }
            }

            var created = new AppConfig
            {
                DeviceId = Guid.NewGuid().ToString("D"),
                SharedSecret = Security.GenerateSecretHex(32),
                PcName = Environment.MachineName,
                LanPort = 9847,
                RelayUrl = DefaultRelayUrl,
                UsingDefaultPin = true
            };
            SetEmergencyPin(created, DefaultEmergencyPin, true);
            Save(path, created);
            return created;
        }

        public static void SetEmergencyPin(AppConfig cfg, string pin, bool isDefault)
        {
            string salt = Security.GenerateSecretHex(16);
            cfg.EmergencyPinSalt = salt;
            cfg.EmergencyPinHash = Security.HashPin(pin, salt);
            cfg.UsingDefaultPin = isDefault;
        }

        public static void Save(string path, AppConfig cfg)
        {
            string dir = Path.GetDirectoryName(path);
            if (!string.IsNullOrEmpty(dir))
                Directory.CreateDirectory(dir);
            File.WriteAllText(path, JsonHelper.Serialize(cfg));
        }
    }
}
