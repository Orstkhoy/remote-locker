using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Net.NetworkInformation;
using System.Runtime.InteropServices;
using System.Threading;
using System.Windows.Forms;

namespace RemoteLockerPC
{
    /// <summary>
    /// Provides live Windows PC telemetry (CPU, RAM, Disk, Network speed, Uptime, Battery),
    /// Media keys, real Windows Core Audio master volume/mute control, and Power / Sleep countdown timer.
    /// </summary>
    public class DeskControlService : IDisposable
    {
        private readonly bool _headless;
        private readonly object _timerLock = new object();
        private volatile bool _running = true;

        private Thread _samplerThread;
        private PerformanceCounter _cpuCounter;

        // Cached telemetry updated every 1s
        private volatile int _cpuPercent;
        private long _ramUsedMb;
        private long _ramTotalMb;
        private int _ramPercent;
        private double _diskUsedGb;
        private double _diskTotalGb;
        private int _diskPercent;
        private double _netDownKbps;
        private double _netUpKbps;
        private long _lastBytesRecv = -1;
        private long _lastBytesSent = -1;
        private DateTime _lastNetSampleUtc = DateTime.MinValue;

        // Power countdown timer
        private DateTime _powerTimerTargetUtc = DateTime.MinValue;
        private string _powerTimerAction = "";

        public DeskControlService(bool headless)
        {
            _headless = headless;
            SampleMemoryAndDisk();
            _samplerThread = new Thread(RunSamplerLoop) { IsBackground = true, Name = "DeskStatsSampler" };
            _samplerThread.Start();
        }

        private void RunSamplerLoop()
        {
            try
            {
                _cpuCounter = new PerformanceCounter("Processor", "% Processor Time", "_Total");
                _cpuCounter.NextValue(); // prime counter
            }
            catch { }

            while (_running)
            {
                try
                {
                    if (_cpuCounter != null)
                    {
                        float val = _cpuCounter.NextValue();
                        _cpuPercent = Math.Max(0, Math.Min(100, (int)Math.Round(val)));
                    }
                }
                catch { }

                SampleMemoryAndDisk();
                SampleNetwork();
                CheckPowerTimer();

                for (int i = 0; i < 10 && _running; i++)
                    Thread.Sleep(100);
            }
        }

        private void SampleMemoryAndDisk()
        {
            try
            {
                var mem = new MEMORYSTATUSEX();
                mem.dwLength = (uint)Marshal.SizeOf(typeof(MEMORYSTATUSEX));
                if (GlobalMemoryStatusEx(ref mem))
                {
                    long totalMb = (long)(mem.ullTotalPhys / (1024UL * 1024UL));
                    long availMb = (long)(mem.ullAvailPhys / (1024UL * 1024UL));
                    _ramTotalMb = totalMb;
                    _ramUsedMb = Math.Max(0, totalMb - availMb);
                    _ramPercent = (int)mem.dwMemoryLoad;
                }
            }
            catch { }

            try
            {
                string root = Path.GetPathRoot(Environment.SystemDirectory);
                var di = new DriveInfo(root);
                if (di.IsReady)
                {
                    double totalGb = di.TotalSize / (1024.0 * 1024.0 * 1024.0);
                    double freeGb = di.AvailableFreeSpace / (1024.0 * 1024.0 * 1024.0);
                    double usedGb = Math.Max(0, totalGb - freeGb);
                    _diskTotalGb = Math.Round(totalGb, 1);
                    _diskUsedGb = Math.Round(usedGb, 1);
                    _diskPercent = totalGb > 0 ? (int)Math.Round((usedGb / totalGb) * 100.0) : 0;
                }
            }
            catch { }
        }

        private void SampleNetwork()
        {
            try
            {
                long recv = 0, sent = 0;
                foreach (var ni in NetworkInterface.GetAllNetworkInterfaces())
                {
                    if (ni.OperationalStatus != OperationalStatus.Up) continue;
                    if (ni.NetworkInterfaceType == NetworkInterfaceType.Loopback ||
                        ni.NetworkInterfaceType == NetworkInterfaceType.Tunnel) continue;
                    var stats = ni.GetIPv4Statistics();
                    recv += stats.BytesReceived;
                    sent += stats.BytesSent;
                }

                DateTime now = DateTime.UtcNow;
                if (_lastBytesRecv >= 0 && _lastNetSampleUtc != DateTime.MinValue)
                {
                    double dt = (now - _lastNetSampleUtc).TotalSeconds;
                    if (dt > 0.2)
                    {
                        _netDownKbps = Math.Round(Math.Max(0, recv - _lastBytesRecv) / 1024.0 / dt, 1);
                        _netUpKbps = Math.Round(Math.Max(0, sent - _lastBytesSent) / 1024.0 / dt, 1);
                    }
                }
                _lastBytesRecv = recv;
                _lastBytesSent = sent;
                _lastNetSampleUtc = now;
            }
            catch { }
        }

        private void CheckPowerTimer()
        {
            string triggerAction = null;
            lock (_timerLock)
            {
                if (!string.IsNullOrEmpty(_powerTimerAction) && DateTime.UtcNow >= _powerTimerTargetUtc)
                {
                    triggerAction = _powerTimerAction;
                    _powerTimerAction = "";
                    _powerTimerTargetUtc = DateTime.MinValue;
                }
            }

            if (triggerAction != null)
            {
                ExecutePower(triggerAction);
            }
        }

        public Dictionary<string, object> GetStatsSnapshot()
        {
            int vol = 50;
            bool muted = false;
            try { CoreAudioVolume.GetVolume(out vol, out muted); } catch { }

            int batteryPct = -1;
            bool charging = false;
            try
            {
                var ps = SystemInformation.PowerStatus;
                if (ps.BatteryChargeStatus != BatteryChargeStatus.NoSystemBattery && ps.BatteryLifePercent <= 1.0f)
                {
                    batteryPct = (int)Math.Round(ps.BatteryLifePercent * 100f);
                    charging = ps.PowerLineStatus == PowerLineStatus.Online;
                }
            }
            catch { }

            bool timerActive;
            string timerAction;
            int timerRemSec = 0;
            lock (_timerLock)
            {
                timerActive = !string.IsNullOrEmpty(_powerTimerAction) && _powerTimerTargetUtc > DateTime.UtcNow;
                timerAction = timerActive ? _powerTimerAction : "";
                if (timerActive)
                    timerRemSec = Math.Max(0, (int)Math.Ceiling((_powerTimerTargetUtc - DateTime.UtcNow).TotalSeconds));
            }

            long uptimeSec = (long)(GetTickCount64() / 1000UL);

            return new Dictionary<string, object>
            {
                { "cpuPercent", _cpuPercent },
                { "ramUsedMb", _ramUsedMb },
                { "ramTotalMb", _ramTotalMb },
                { "ramPercent", _ramPercent },
                { "diskUsedGb", _diskUsedGb },
                { "diskTotalGb", _diskTotalGb },
                { "diskPercent", _diskPercent },
                { "netDownKbps", _netDownKbps },
                { "netUpKbps", _netUpKbps },
                { "uptimeSec", uptimeSec },
                { "batteryPercent", batteryPct },
                { "isCharging", charging },
                { "volumePercent", vol },
                { "isMuted", muted },
                { "timerActive", timerActive },
                { "timerAction", timerAction },
                { "timerRemainingSec", timerRemSec }
            };
        }

        public string SendMediaKey(string action)
        {
            byte vk;
            string label;
            switch ((action ?? "").ToUpperInvariant())
            {
                case "PLAY_PAUSE": vk = 0xB3; label = "Play / Pause"; break;
                case "NEXT": vk = 0xB0; label = "Next track"; break;
                case "PREV": vk = 0xB1; label = "Previous track"; break;
                default: throw new ArgumentException("Unknown media command: " + action);
            }

            if (!_headless)
            {
                keybd_event(vk, 0, 0, UIntPtr.Zero);
                keybd_event(vk, 0, 2, UIntPtr.Zero); // KEYEVENTF_KEYUP
            }
            return label;
        }

        public Dictionary<string, object> HandleVolume(string data)
        {
            string d = (data ?? "").Trim().ToUpperInvariant();
            if (d == "MUTE_TOGGLE")
            {
                if (!_headless) CoreAudioVolume.ToggleMute();
            }
            else
            {
                int target;
                if (!int.TryParse(d, out target) || target < 0 || target > 100)
                    throw new ArgumentException("Volume must be 0..100 or MUTE_TOGGLE");
                if (!_headless) CoreAudioVolume.SetVolume(target);
            }

            int vol = 50;
            bool muted = false;
            try { CoreAudioVolume.GetVolume(out vol, out muted); } catch { }
            return new Dictionary<string, object>
            {
                { "volumePercent", vol },
                { "isMuted", muted }
            };
        }

        public string ExecutePower(string action)
        {
            string act = (action ?? "").Trim().ToUpperInvariant();
            if (act != "SLEEP" && act != "SHUTDOWN" && act != "RESTART")
                throw new ArgumentException("Unknown power action: " + action);

            if (_headless)
                return "Simulated " + act + " (headless mode)";

            // Run slightly delayed so HTTP response reaches the phone before power transition!
            ThreadPool.QueueUserWorkItem(_ =>
            {
                Thread.Sleep(450);
                try
                {
                    if (act == "SLEEP")
                    {
                        Application.SetSuspendState(PowerState.Suspend, false, false);
                    }
                    else if (act == "SHUTDOWN")
                    {
                        Process.Start(new ProcessStartInfo("shutdown", "/s /t 0")
                        {
                            CreateNoWindow = true,
                            UseShellExecute = false
                        });
                    }
                    else if (act == "RESTART")
                    {
                        Process.Start(new ProcessStartInfo("shutdown", "/r /t 0")
                        {
                            CreateNoWindow = true,
                            UseShellExecute = false
                        });
                    }
                }
                catch { }
            });

            return act == "SLEEP" ? "Putting PC to sleep..." : (act == "RESTART" ? "Restarting PC..." : "Shutting down PC...");
        }

        public Dictionary<string, object> SetPowerTimer(string action, int minutes)
        {
            string act = (action ?? "").Trim().ToUpperInvariant();
            lock (_timerLock)
            {
                if (act == "CANCEL" || minutes <= 0)
                {
                    _powerTimerAction = "";
                    _powerTimerTargetUtc = DateTime.MinValue;
                    return new Dictionary<string, object>
                    {
                        { "timerActive", false },
                        { "timerAction", "" },
                        { "timerRemainingSec", 0 }
                    };
                }

                if (act != "SLEEP" && act != "SHUTDOWN")
                    throw new ArgumentException("Timer action must be SLEEP, SHUTDOWN, or CANCEL");
                if (minutes > 720) minutes = 720;

                _powerTimerAction = act;
                _powerTimerTargetUtc = DateTime.UtcNow.AddMinutes(minutes);
                int rem = (int)Math.Ceiling((_powerTimerTargetUtc - DateTime.UtcNow).TotalSeconds);
                return new Dictionary<string, object>
                {
                    { "timerActive", true },
                    { "timerAction", _powerTimerAction },
                    { "timerRemainingSec", rem }
                };
            }
        }

        public void Dispose()
        {
            _running = false;
            try { if (_cpuCounter != null) _cpuCounter.Dispose(); } catch { }
        }

        [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Auto)]
        private struct MEMORYSTATUSEX
        {
            public uint dwLength;
            public uint dwMemoryLoad;
            public ulong ullTotalPhys;
            public ulong ullAvailPhys;
            public ulong ullTotalPageFile;
            public ulong ullAvailPageFile;
            public ulong ullTotalVirtual;
            public ulong ullAvailVirtual;
            public ulong ullAvailExtendedVirtual;
        }

        [DllImport("kernel32.dll", CharSet = CharSet.Auto, SetLastError = true)]
        [return: MarshalAs(UnmanagedType.Bool)]
        private static extern bool GlobalMemoryStatusEx(ref MEMORYSTATUSEX lpBuffer);

        [DllImport("kernel32.dll")]
        private static extern ulong GetTickCount64();

        [DllImport("user32.dll")]
        private static extern void keybd_event(byte bVk, byte bScan, uint dwFlags, UIntPtr dwExtraInfo);
    }

    /// <summary>
    /// Minimal Windows Core Audio COM interop for reading & setting master volume and mute state.
    /// </summary>
    internal static class CoreAudioVolume
    {
        private static readonly Guid CLSID_MMDeviceEnumerator = new Guid("BCDE0395-E52F-467C-8E3D-C4579291692E");
        private static readonly Guid IID_IAudioEndpointVolume = new Guid("5CDF2C82-841E-4546-9722-0CF74078229A");

        [ComImport, Guid("A95664D2-9614-4F35-A746-DE8DB63617E6"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
        private interface IMMDeviceEnumerator
        {
            int EnumAudioEndpoints(int dataFlow, int dwStateMask, out IntPtr ppDevices);
            int GetDefaultAudioEndpoint(int dataFlow, int role, out IMMDevice ppEndpoint);
        }

        [ComImport, Guid("D666063F-1587-4E43-81F1-B948E807363F"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
        private interface IMMDevice
        {
            int Activate(ref Guid iid, int dwClsCtx, IntPtr pActivationParams, [MarshalAs(UnmanagedType.IUnknown)] out object ppInterface);
        }

        [ComImport, Guid("5CDF2C82-841E-4546-9722-0CF74078229A"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
        private interface IAudioEndpointVolume
        {
            int RegisterControlChangeNotify(IntPtr pNotify);
            int UnregisterControlChangeNotify(IntPtr pNotify);
            int GetChannelCount(out uint pnChannelCount);
            int SetMasterVolumeLevel(float fLevelDB, Guid pguidEventContext);
            int SetMasterVolumeLevelScalar(float fLevel, Guid pguidEventContext);
            int GetMasterVolumeLevel(out float pfLevelDB);
            int GetMasterVolumeLevelScalar(out float pfLevel);
            int SetChannelVolumeLevel(uint nChannel, float fLevelDB, Guid pguidEventContext);
            int SetChannelVolumeLevelScalar(uint nChannel, float fLevel, Guid pguidEventContext);
            int GetChannelVolumeLevel(uint nChannel, out float pfLevelDB);
            int GetChannelVolumeLevelScalar(uint nChannel, out float pfLevel);
            int SetMute([MarshalAs(UnmanagedType.Bool)] bool bMute, Guid pguidEventContext);
            int GetMute([MarshalAs(UnmanagedType.Bool)] out bool pbMute);
        }

        private static IAudioEndpointVolume GetEndpointVolume()
        {
            Type type = Type.GetTypeFromCLSID(CLSID_MMDeviceEnumerator);
            var enumerator = (IMMDeviceEnumerator)Activator.CreateInstance(type);
            IMMDevice device;
            // eRender = 0, eMultimedia = 1
            Marshal.ThrowExceptionForHR(enumerator.GetDefaultAudioEndpoint(0, 1, out device));
            object epObj;
            Guid iid = IID_IAudioEndpointVolume;
            Marshal.ThrowExceptionForHR(device.Activate(ref iid, 23, IntPtr.Zero, out epObj));
            return (IAudioEndpointVolume)epObj;
        }

        public static void GetVolume(out int percent, out bool muted)
        {
            var ep = GetEndpointVolume();
            float scalar;
            Marshal.ThrowExceptionForHR(ep.GetMasterVolumeLevelScalar(out scalar));
            Marshal.ThrowExceptionForHR(ep.GetMute(out muted));
            percent = Math.Max(0, Math.Min(100, (int)Math.Round(scalar * 100f)));
        }

        public static void SetVolume(int percent)
        {
            var ep = GetEndpointVolume();
            float scalar = Math.Max(0f, Math.Min(1f, percent / 100f));
            Marshal.ThrowExceptionForHR(ep.SetMasterVolumeLevelScalar(scalar, Guid.Empty));
            if (percent > 0)
            {
                bool muted;
                if (ep.GetMute(out muted) == 0 && muted)
                    ep.SetMute(false, Guid.Empty);
            }
        }

        public static void ToggleMute()
        {
            var ep = GetEndpointVolume();
            bool muted;
            Marshal.ThrowExceptionForHR(ep.GetMute(out muted));
            Marshal.ThrowExceptionForHR(ep.SetMute(!muted, Guid.Empty));
        }
    }
}
