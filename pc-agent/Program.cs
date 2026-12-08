using System;
using System.Drawing;
using System.Drawing.Imaging;
using System.Runtime.InteropServices;
using System.Threading;
using System.Windows.Forms;

namespace RemoteLockerPC
{
    static class Program
    {
        [DllImport("user32.dll")]
        private static extern bool SetProcessDPIAware();

        [STAThread]
        static int Main(string[] args)
        {
            bool headless = false;
            bool minimized = false;
            int portOverride = -1;
            string configPath = ConfigStore.GetDefaultConfigPath();
            string relayOverride = null;
            string qrTestOut = null;
            string qrTestText = null;

            for (int i = 0; i < args.Length; i++)
            {
                string a = args[i];
                if (a == "--headless") headless = true;
                else if (a == "--minimized") minimized = true;
                else if (a == "--port" && i + 1 < args.Length) int.TryParse(args[++i], out portOverride);
                else if (a == "--config" && i + 1 < args.Length) configPath = args[++i];
                else if (a == "--relay" && i + 1 < args.Length) relayOverride = args[++i];
                else if (a == "--qr-out" && i + 1 < args.Length) qrTestOut = args[++i];
                else if (a == "--qr-text" && i + 1 < args.Length) qrTestText = args[++i];
            }

            if (!string.IsNullOrEmpty(qrTestOut) && !string.IsNullOrEmpty(qrTestText))
            {
                using (Bitmap bmp = QrEncoder.RenderBitmap(qrTestText, 6, 4))
                {
                    bmp.Save(qrTestOut, ImageFormat.Png);
                }
                return 0;
            }

            var config = ConfigStore.LoadOrCreate(configPath);
            if (portOverride > 0 && portOverride <= 65535) config.LanPort = portOverride;
            if (relayOverride != null) config.RelayUrl = relayOverride;

            if (headless)
            {
                using (var lockMgr = new LockManager(config, null, true, () => "headless"))
                using (var desk = new DeskControlService(true))
                using (var clipDrop = new ClipboardAndDropService(configPath, true))
                using (var net = new NetworkService(config, lockMgr, desk, clipDrop, new ScreenService(true)))
                {
                    net.Start();
                    var quitEvent = new ManualResetEventSlim(false);
                    Console.CancelKeyPress += (s, e) => { e.Cancel = true; quitEvent.Set(); };
                    quitEvent.Wait();
                }
                return 0;
            }

            bool createdNew;
            using (var mutex = new Mutex(true, @"Global\RemoteLockerPC_SingleInstance_v1", out createdNew))
            {
                if (!createdNew)
                {
                    MessageBox.Show("RemoteLocker Hub is already running (check your System Tray).", "RemoteLocker", MessageBoxButtons.OK, MessageBoxIcon.Information);
                    return 0;
                }

                try { SetProcessDPIAware(); } catch { }
                Application.EnableVisualStyles();
                Application.SetCompatibleTextRenderingDefault(false);

                var form = new DashboardForm(config, configPath);
                if (minimized)
                {
                    form.WindowState = FormWindowState.Minimized;
                    form.ShowInTaskbar = false;
                    form.Load += (s, e) => form.Hide();
                }
                Application.Run(form);
            }

            return 0;
        }
    }
}
