using System;
using System.Diagnostics;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Text.RegularExpressions;
using System.Windows.Forms;
using Microsoft.Win32;

namespace RemoteLockerPC
{
    public class DashboardForm : Form
    {
        private const string StartupRegKey = @"SOFTWARE\Microsoft\Windows\CurrentVersion\Run";
        private const string StartupAppName = "RemoteLockerPC";

        private readonly AppConfig _config;
        private readonly string _configPath;
        private readonly LockManager _lockManager;
        private readonly DeskControlService _deskService;
        private readonly ClipboardAndDropService _clipDropService;
        private readonly ScreenService _screenService;
        private readonly NetworkService _network;

        private NotifyIcon _trayIcon;
        private bool _forceExit;

        private Label _lockBadge;
        private Label _lanInfoLabel;
        private Label _relayStatusLabel;
        private Label _lastEventLabel;
        private PictureBox _qrPictureBox;
        private TextBox _pairingUriBox;
        private TextBox _relayUrlBox;
        private Label _pinBannerLabel;
        private TextBox _newPinBox;
        private CheckBox _startupCheck;
        private ProgressBar _transferBar;
        private bool _suppressStartupPrompt;

        public DashboardForm(AppConfig config, string configPath)
        {
            _config = config;
            _configPath = configPath;

            Text = "RemoteLocker PC Hub";
            Size = new Size(760, 610);
            MinimumSize = new Size(760, 610);
            MaximumSize = new Size(760, 610);
            FormBorderStyle = FormBorderStyle.FixedSingle;
            MaximizeBox = false;
            StartPosition = FormStartPosition.CenterScreen;
            BackColor = Color.FromArgb(11, 16, 29);
            ForeColor = Color.White;
            Font = new Font("Segoe UI", 9.5f);
            Icon = CreateAppIcon(false);

            _lockManager = new LockManager(_config, this, false, () => _network != null ? _network.GetConnectionSummary() : "");
            _deskService = new DeskControlService(false);
            _clipDropService = new ClipboardAndDropService(_configPath, false);
            _screenService = new ScreenService(false);
            _network = new NetworkService(_config, _lockManager, _deskService, _clipDropService, _screenService);

            BuildUi();
            BuildTrayIcon();

            AllowDrop = true;
            DragEnter += OnDashboardDragEnter;
            DragDrop += OnDashboardDragDrop;

            _lockManager.LockStateChanged += locked => SafeUiUpdate(RefreshStatus);
            _network.StatusUpdated += () => SafeUiUpdate(RefreshStatus);
            _network.TransferProgress += (label, done, total) => SafeUiUpdate(() => UpdateTransferProgress(label, done, total));

            _network.Start();
            RefreshQrAndPairing();
            RefreshStatus();
        }

        private void BuildUi()
        {
            // Header bar
            var header = new Panel
            {
                Dock = DockStyle.Top,
                Height = 64,
                BackColor = Color.FromArgb(15, 23, 42)
            };

            var title = new Label
            {
                Text = "RemoteLocker Hub",
                Font = new Font("Segoe UI Semibold", 16f, FontStyle.Bold),
                ForeColor = Color.White,
                Location = new Point(22, 12),
                AutoSize = true
            };
            header.Controls.Add(title);

            var subtitle = new Label
            {
                Text = "Lock • Clipboard & LAN Drop • Desk • Live Screen",
                Font = new Font("Segoe UI", 8.5f),
                ForeColor = Color.FromArgb(148, 163, 184),
                Location = new Point(24, 38),
                AutoSize = true
            };
            header.Controls.Add(subtitle);

            _lockBadge = new Label
            {
                Text = "UNLOCKED",
                Font = new Font("Segoe UI Semibold", 10f, FontStyle.Bold),
                ForeColor = Color.FromArgb(52, 211, 153),
                BackColor = Color.FromArgb(6, 78, 59),
                TextAlign = ContentAlignment.MiddleCenter,
                Size = new Size(120, 30),
                Location = new Point(470, 17)
            };
            header.Controls.Add(_lockBadge);

            var lockNowBtn = CreateButton("Lock PC Now", Color.FromArgb(220, 38, 38), new Point(602, 17), new Size(124, 30));
            lockNowBtn.Click += (s, e) =>
            {
                if (_config.UsingDefaultPin)
                {
                    var res = MessageBox.Show(
                        "You are still using the default Emergency Recovery PIN (" + ConfigStore.DefaultEmergencyPin + ").\n\n" +
                        "Make sure you remember this PIN (or have your phone paired) before locking!\n\n" +
                        "Lock this PC now?",
                        "Confirm Test Lock",
                        MessageBoxButtons.YesNo,
                        MessageBoxIcon.Information);
                    if (res != DialogResult.Yes) return;
                }
                _lockManager.Lock();
            };
            header.Controls.Add(lockNowBtn);

            Controls.Add(header);

            // LEFT COLUMN: QR Pairing + File Drop Card
            var leftCard = CreateCard(new Point(22, 82), new Size(310, 474));
            Controls.Add(leftCard);

            leftCard.Controls.Add(CreateSectionHeader("1. Pair Your Android Phone", new Point(16, 14)));

            var qrContainer = new Panel
            {
                Size = new Size(212, 212),
                Location = new Point(49, 44),
                BackColor = Color.White
            };
            _qrPictureBox = new PictureBox
            {
                Dock = DockStyle.Fill,
                SizeMode = PictureBoxSizeMode.Zoom,
                BackColor = Color.White
            };
            qrContainer.Controls.Add(_qrPictureBox);
            leftCard.Controls.Add(qrContainer);

            var scanHint = new Label
            {
                Text = "Scan this QR in RemoteLocker APK\n(no re-pair needed if already paired)",
                Font = new Font("Segoe UI", 8.5f),
                ForeColor = Color.FromArgb(148, 163, 184),
                TextAlign = ContentAlignment.MiddleCenter,
                Size = new Size(280, 34),
                Location = new Point(15, 262)
            };
            leftCard.Controls.Add(scanHint);

            _pairingUriBox = new TextBox
            {
                ReadOnly = true,
                BackColor = Color.FromArgb(11, 16, 29),
                ForeColor = Color.FromArgb(148, 163, 184),
                BorderStyle = BorderStyle.FixedSingle,
                Font = new Font("Consolas", 8f),
                Size = new Size(276, 24),
                Location = new Point(16, 302)
            };
            leftCard.Controls.Add(_pairingUriBox);

            var copyBtn = CreateButton("Copy Pairing Link", Color.FromArgb(37, 99, 235), new Point(16, 334), new Size(134, 28));
            copyBtn.Click += (s, e) =>
            {
                Clipboard.SetText(_pairingUriBox.Text);
                _lastEventLabel.Text = "Pairing link copied to clipboard";
            };
            leftCard.Controls.Add(copyBtn);

            var regenBtn = CreateButton("Reset Secret", Color.FromArgb(51, 65, 85), new Point(158, 334), new Size(134, 28));
            regenBtn.Click += (s, e) =>
            {
                if (!PinVerifyDialog.Prompt(
                    this,
                    "Reset Pairing Secret",
                    "Enter your Emergency PIN to reset the secret and disconnect paired phones.",
                    _config))
                {
                    _lastEventLabel.Text = "Reset Secret cancelled (PIN required)";
                    return;
                }
                _config.SharedSecret = Security.GenerateSecretHex(32);
                ConfigStore.Save(_configPath, _config);
                RefreshQrAndPairing();
                _lastEventLabel.Text = "Secret regenerated — re-pair your phone";
            };
            leftCard.Controls.Add(regenBtn);

            _lanInfoLabel = new Label
            {
                Text = "LAN: ...",
                Font = new Font("Consolas", 8.5f),
                ForeColor = Color.FromArgb(100, 116, 139),
                Location = new Point(16, 372),
                Size = new Size(276, 18)
            };
            leftCard.Controls.Add(_lanInfoLabel);

            // Quick File Drop buttons
            var dropLabel = new Label
            {
                Text = "LAN File Drop (or drag files onto window):",
                Font = new Font("Segoe UI Semibold", 8.5f),
                ForeColor = Color.FromArgb(203, 213, 225),
                Location = new Point(16, 400),
                Size = new Size(278, 18)
            };
            leftCard.Controls.Add(dropLabel);

            var shareFileBtn = CreateButton("Share File(s) -> Phone", Color.FromArgb(16, 185, 129), new Point(16, 426), new Size(144, 30));
            shareFileBtn.Font = new Font("Segoe UI Semibold", 8.2f);
            shareFileBtn.Click += (s, e) =>
            {
                using (var ofd = new OpenFileDialog { Title = "Select file(s) to share with your phone", Multiselect = true })
                {
                    if (ofd.ShowDialog() == DialogResult.OK)
                    {
                        ShareLocalFiles(ofd.FileNames);
                    }
                }
            };
            leftCard.Controls.Add(shareFileBtn);

            var openDropsBtn = CreateButton("Open Drops Folder", Color.FromArgb(51, 65, 85), new Point(164, 426), new Size(128, 30));
            openDropsBtn.Font = new Font("Segoe UI Semibold", 8.5f);
            openDropsBtn.Click += (s, e) =>
            {
                try { Process.Start("explorer.exe", _clipDropService.DropsDirectory); } catch { }
            };
            leftCard.Controls.Add(openDropsBtn);

            // RIGHT TOP CARD: Connectivity & Internet Relay Fallback
            var netCard = CreateCard(new Point(348, 82), new Size(378, 188));
            Controls.Add(netCard);

            netCard.Controls.Add(CreateSectionHeader("2. Internet Relay (Built-in)", new Point(16, 14)));

            var relayHint = new Label
            {
                Text = "Works over Wi-Fi AND mobile data automatically out of the box.\nLeave default, change to your own relay, or clear to use LAN only:",
                Font = new Font("Segoe UI", 8.5f),
                ForeColor = Color.FromArgb(148, 163, 184),
                Location = new Point(16, 40),
                Size = new Size(346, 32)
            };
            netCard.Controls.Add(relayHint);

            _relayUrlBox = new TextBox
            {
                Text = _config.RelayUrl ?? "",
                BackColor = Color.FromArgb(11, 16, 29),
                ForeColor = Color.White,
                BorderStyle = BorderStyle.FixedSingle,
                Font = new Font("Consolas", 9f),
                Size = new Size(256, 26),
                Location = new Point(16, 78)
            };
            netCard.Controls.Add(_relayUrlBox);

            var saveRelayBtn = CreateButton("Save", Color.FromArgb(16, 185, 129), new Point(280, 77), new Size(82, 26));
            saveRelayBtn.Click += (s, e) =>
            {
                string url = _relayUrlBox.Text.Trim().TrimEnd('/');
                if (!string.IsNullOrEmpty(url) && !url.StartsWith("http://", StringComparison.OrdinalIgnoreCase) && !url.StartsWith("https://", StringComparison.OrdinalIgnoreCase))
                {
                    MessageBox.Show("Relay URL must start with http:// or https://", "Invalid URL", MessageBoxButtons.OK, MessageBoxIcon.Warning);
                    return;
                }
                _config.RelayUrl = url;
                ConfigStore.Save(_configPath, _config);
                _network.RestartRelayLoop();
                RefreshQrAndPairing();
                RefreshStatus();
            };
            netCard.Controls.Add(saveRelayBtn);

            _relayStatusLabel = new Label
            {
                Text = "Relay Status: Disabled",
                Font = new Font("Segoe UI Semibold", 9f),
                ForeColor = Color.FromArgb(148, 163, 184),
                Location = new Point(16, 114),
                Size = new Size(346, 20)
            };
            netCard.Controls.Add(_relayStatusLabel);

            var fwBtn = CreateButton("Allow Port in Windows Firewall", Color.FromArgb(51, 65, 85), new Point(16, 144), new Size(212, 28));
            fwBtn.Click += (s, e) => AddFirewallRules();
            netCard.Controls.Add(fwBtn);

            _startupCheck = new CheckBox
            {
                Text = "Start with Windows",
                ForeColor = Color.FromArgb(203, 213, 225),
                Location = new Point(238, 148),
                AutoSize = true,
                Checked = IsStartupEnabled()
            };
            _startupCheck.CheckedChanged += (s, e) =>
            {
                if (_suppressStartupPrompt) return;
                if (!_startupCheck.Checked)
                {
                    if (!PinVerifyDialog.Prompt(
                        this,
                        "Disable Auto-Startup",
                        "Enter your Emergency PIN to stop RemoteLocker from starting with Windows.",
                        _config))
                    {
                        _suppressStartupPrompt = true;
                        _startupCheck.Checked = true;
                        _suppressStartupPrompt = false;
                        _lastEventLabel.Text = "Auto-startup change blocked (PIN required)";
                        return;
                    }
                }
                SetStartupEnabled(_startupCheck.Checked);
            };
            netCard.Controls.Add(_startupCheck);

            // RIGHT MIDDLE CARD: Emergency Recovery PIN
            var pinCard = CreateCard(new Point(348, 286), new Size(378, 166));
            Controls.Add(pinCard);

            pinCard.Controls.Add(CreateSectionHeader("3. Hidden Emergency Recovery PIN", new Point(16, 14)));

            var pinDesc = new Label
            {
                Text = "If your phone dies or Wi-Fi drops, click 'Emergency PIN' in the\nbottom-right corner of the lock screen (or press Ctrl+Shift+Alt+U).",
                Font = new Font("Segoe UI", 8.5f),
                ForeColor = Color.FromArgb(148, 163, 184),
                Location = new Point(16, 40),
                Size = new Size(346, 32)
            };
            pinCard.Controls.Add(pinDesc);

            _pinBannerLabel = new Label
            {
                Font = new Font("Segoe UI Semibold", 8.5f),
                Location = new Point(16, 78),
                Size = new Size(346, 22)
            };
            pinCard.Controls.Add(_pinBannerLabel);

            _newPinBox = new TextBox
            {
                UseSystemPasswordChar = true,
                BackColor = Color.FromArgb(11, 16, 29),
                ForeColor = Color.White,
                BorderStyle = BorderStyle.FixedSingle,
                Font = new Font("Consolas", 10f),
                Size = new Size(214, 26),
                Location = new Point(16, 108),
                MaxLength = 12
            };
            pinCard.Controls.Add(_newPinBox);

            var savePinBtn = CreateButton("Update PIN (4-12 digits)", Color.FromArgb(37, 99, 235), new Point(238, 107), new Size(124, 28));
            savePinBtn.Font = new Font("Segoe UI Semibold", 8f);
            savePinBtn.Click += (s, e) =>
            {
                string pin = _newPinBox.Text.Trim();
                if (!Regex.IsMatch(pin, @"^\d{4,12}$"))
                {
                    MessageBox.Show("Emergency PIN must be 4 to 12 numeric digits.", "Invalid PIN", MessageBoxButtons.OK, MessageBoxIcon.Warning);
                    return;
                }
                if (!_config.UsingDefaultPin)
                {
                    if (!PinVerifyDialog.Prompt(
                        this,
                        "Verify Current PIN",
                        "Enter your current Emergency PIN before changing it.",
                        _config))
                    {
                        _lastEventLabel.Text = "PIN change cancelled (current PIN required)";
                        return;
                    }
                }
                ConfigStore.SetEmergencyPin(_config, pin, false);
                ConfigStore.Save(_configPath, _config);
                _newPinBox.Text = "";
                RefreshStatus();
                MessageBox.Show("Emergency Recovery PIN updated!", "Saved", MessageBoxButtons.OK, MessageBoxIcon.Information);
            };
            pinCard.Controls.Add(savePinBtn);

            // Footer event status bar
            var statusCard = CreateCard(new Point(348, 468), new Size(378, 88));
            Controls.Add(statusCard);

            statusCard.Controls.Add(CreateSectionHeader("Live Activity", new Point(14, 10)));

            _lastEventLabel = new Label
            {
                Text = "Ready — closing this window minimizes to tray. Exiting requires your PIN.",
                Font = new Font("Segoe UI", 8.5f),
                ForeColor = Color.FromArgb(148, 163, 184),
                Location = new Point(14, 34),
                Size = new Size(350, 32)
            };
            statusCard.Controls.Add(_lastEventLabel);

            _transferBar = new ProgressBar
            {
                Location = new Point(14, 70),
                Size = new Size(350, 10),
                Minimum = 0,
                Maximum = 100,
                Value = 0,
                Visible = false
            };
            statusCard.Controls.Add(_transferBar);
        }

        private void BuildTrayIcon()
        {
            var menu = new ContextMenuStrip();
            menu.Items.Add("Open Hub Dashboard", null, (s, e) => RestoreFromTray());
            menu.Items.Add("Open Drops Folder", null, (s, e) => { try { Process.Start("explorer.exe", _clipDropService.DropsDirectory); } catch { } });
            menu.Items.Add("Lock PC Now", null, (s, e) => _lockManager.Lock());
            menu.Items.Add(new ToolStripSeparator());
            menu.Items.Add("Exit RemoteLocker (PIN)", null, (s, e) =>
            {
                if (_lockManager.IsLocked)
                {
                    MessageBox.Show("Unlock the PC first before exiting RemoteLocker.", "PC Locked", MessageBoxButtons.OK, MessageBoxIcon.Warning);
                    return;
                }
                if (!PinVerifyDialog.Prompt(
                    this,
                    "Exit RemoteLocker",
                    "Enter your Emergency Recovery PIN to close RemoteLocker Hub.",
                    _config))
                {
                    _lastEventLabel.Text = "Exit blocked — Emergency PIN verification required";
                    if (_trayIcon != null)
                        _trayIcon.ShowBalloonTip(2000, "Exit Protected", "RemoteLocker stays active until your Emergency PIN is verified.", ToolTipIcon.Warning);
                    return;
                }
                _forceExit = true;
                Close();
            });

            _trayIcon = new NotifyIcon
            {
                Icon = CreateAppIcon(false),
                Text = "RemoteLocker PC Hub",
                ContextMenuStrip = menu,
                Visible = true
            };
            _trayIcon.DoubleClick += (s, e) => RestoreFromTray();
        }

        private void OnDashboardDragEnter(object sender, DragEventArgs e)
        {
            if (e.Data != null && e.Data.GetDataPresent(DataFormats.FileDrop))
                e.Effect = DragDropEffects.Copy;
        }

        private void OnDashboardDragDrop(object sender, DragEventArgs e)
        {
            if (e.Data == null || !e.Data.GetDataPresent(DataFormats.FileDrop)) return;
            var paths = e.Data.GetData(DataFormats.FileDrop) as string[];
            if (paths != null && paths.Length > 0)
                ShareLocalFiles(paths);
        }

        private void ShareLocalFiles(string[] paths)
        {
            int count = 0;
            string lastSaved = "";
            foreach (string p in paths)
            {
                try
                {
                    if (System.IO.File.Exists(p))
                    {
                        lastSaved = _clipDropService.CopyLocalFileToDrops(p);
                        count++;
                    }
                }
                catch (Exception ex)
                {
                    MessageBox.Show("Failed to share file: " + ex.Message, "Error", MessageBoxButtons.OK, MessageBoxIcon.Error);
                }
            }
            if (count == 1)
                _lastEventLabel.Text = "Ready on phone (Clipboard & Drop): " + lastSaved;
            else if (count > 1)
                _lastEventLabel.Text = "Ready on phone (" + count + " files added to Drops folder)";
        }

        private void UpdateTransferProgress(string label, long done, long total)
        {
            if (total <= 0)
            {
                _transferBar.Visible = false;
                _transferBar.Value = 0;
                return;
            }
            int pct = (int)Math.Min(100, Math.Max(0, (done * 100L) / total));
            _transferBar.Visible = true;
            _transferBar.Value = pct;
            _lastEventLabel.Text = label + " (" + pct + "%)";
        }

        private void RestoreFromTray()
        {
            Show();
            WindowState = FormWindowState.Normal;
            Activate();
            BringToFront();
        }

        private void RefreshQrAndPairing()
        {
            string uri = _network.BuildPairingUri();
            _pairingUriBox.Text = uri;
            _lanInfoLabel.Text = "LAN: " + NetworkService.GetPrimaryLanIp() + ":" + _config.LanPort + "  (UDP :9848)";
            try
            {
                var old = _qrPictureBox.Image;
                _qrPictureBox.Image = QrEncoder.RenderBitmap(uri, 5, 3);
                if (old != null) old.Dispose();
            }
            catch { }
        }

        private void RefreshStatus()
        {
            bool locked = _lockManager.IsLocked;
            _lockBadge.Text = locked ? "LOCKED" : "UNLOCKED";
            _lockBadge.ForeColor = locked ? Color.FromArgb(248, 113, 113) : Color.FromArgb(52, 211, 153);
            _lockBadge.BackColor = locked ? Color.FromArgb(127, 29, 29) : Color.FromArgb(6, 78, 59);

            string rs = _network.RelayStatus;
            _relayStatusLabel.Text = "Relay Status: " + rs;
            _relayStatusLabel.ForeColor = rs == "Connected"
                ? Color.FromArgb(52, 211, 153)
                : (rs == "Disabled" ? Color.FromArgb(148, 163, 184) : Color.FromArgb(251, 191, 36));

            if (_config.UsingDefaultPin)
            {
                _pinBannerLabel.Text = "Default PIN active: " + ConfigStore.DefaultEmergencyPin + " (change below)";
                _pinBannerLabel.ForeColor = Color.FromArgb(251, 191, 36);
            }
            else
            {
                _pinBannerLabel.Text = "Custom Emergency PIN configured (salted PBKDF2)";
                _pinBannerLabel.ForeColor = Color.FromArgb(52, 211, 153);
            }

            if (!string.IsNullOrEmpty(_network.LastEvent))
                _lastEventLabel.Text = _network.LastEvent;

            if (_trayIcon != null)
            {
                _trayIcon.Text = "RemoteLocker Hub — " + (locked ? "LOCKED" : "Ready");
                var newIcon = CreateAppIcon(locked);
                var oldIcon = _trayIcon.Icon;
                _trayIcon.Icon = newIcon;
                if (oldIcon != null) oldIcon.Dispose();
            }
        }

        private void AddFirewallRules()
        {
            try
            {
                string args =
                    "/c netsh advfirewall firewall delete rule name=\"RemoteLocker LAN TCP\" >nul 2>&1 & " +
                    "netsh advfirewall firewall add rule name=\"RemoteLocker LAN TCP\" dir=in action=allow protocol=TCP localport=" + _config.LanPort + " & " +
                    "netsh advfirewall firewall delete rule name=\"RemoteLocker LAN UDP\" >nul 2>&1 & " +
                    "netsh advfirewall firewall add rule name=\"RemoteLocker LAN UDP\" dir=in action=allow protocol=UDP localport=9848";
                var psi = new ProcessStartInfo("cmd.exe", args)
                {
                    Verb = "runas",
                    UseShellExecute = true,
                    WindowStyle = ProcessWindowStyle.Hidden
                };
                var p = Process.Start(psi);
                if (p != null) p.WaitForExit(10000);
                MessageBox.Show("Windows Firewall rules added for TCP " + _config.LanPort + " and UDP 9848.", "Firewall Updated", MessageBoxButtons.OK, MessageBoxIcon.Information);
            }
            catch (Exception ex)
            {
                MessageBox.Show("Could not add firewall rule: " + ex.Message, "Firewall", MessageBoxButtons.OK, MessageBoxIcon.Warning);
            }
        }

        private static bool IsStartupEnabled()
        {
            try
            {
                using (var key = Registry.CurrentUser.OpenSubKey(StartupRegKey, false))
                {
                    return key != null && key.GetValue(StartupAppName) != null;
                }
            }
            catch { return false; }
        }

        private static void SetStartupEnabled(bool enable)
        {
            try
            {
                using (var key = Registry.CurrentUser.OpenSubKey(StartupRegKey, true))
                {
                    if (key == null) return;
                    if (enable)
                        key.SetValue(StartupAppName, "\"" + Application.ExecutablePath + "\" --minimized");
                    else
                        key.DeleteValue(StartupAppName, false);
                }
            }
            catch { }
        }

        private void SafeUiUpdate(Action action)
        {
            if (IsDisposed || !IsHandleCreated) return;
            if (InvokeRequired) BeginInvoke(action);
            else action();
        }

        protected override void OnFormClosing(FormClosingEventArgs e)
        {
            if (!_forceExit && e.CloseReason == CloseReason.UserClosing)
            {
                e.Cancel = true;
                Hide();
                _trayIcon.ShowBalloonTip(2000, "RemoteLocker Hub Running", "Minimized to system tray. Lock, Clipboard & Desk controls stay active.", ToolTipIcon.Info);
                return;
            }
            if (_trayIcon != null)
            {
                _trayIcon.Visible = false;
                _trayIcon.Dispose();
            }
            _network.Dispose();
            _clipDropService.Dispose();
            _deskService.Dispose();
            _lockManager.Dispose();
            base.OnFormClosing(e);
        }

        private static Panel CreateCard(Point loc, Size size)
        {
            var p = new Panel
            {
                Location = loc,
                Size = size,
                BackColor = Color.FromArgb(18, 25, 43)
            };
            p.Paint += (s, e) =>
            {
                using (var pen = new Pen(Color.FromArgb(30, 41, 59), 1f))
                    e.Graphics.DrawRectangle(pen, 0, 0, p.Width - 1, p.Height - 1);
            };
            return p;
        }

        private static Label CreateSectionHeader(string text, Point loc)
        {
            return new Label
            {
                Text = text,
                Font = new Font("Segoe UI Semibold", 10.5f, FontStyle.Bold),
                ForeColor = Color.White,
                Location = loc,
                AutoSize = true
            };
        }

        private static Button CreateButton(string text, Color bg, Point loc, Size size)
        {
            var b = new Button
            {
                Text = text,
                BackColor = bg,
                ForeColor = Color.White,
                FlatStyle = FlatStyle.Flat,
                Font = new Font("Segoe UI Semibold", 9f),
                Location = loc,
                Size = size,
                Cursor = Cursors.Hand
            };
            b.FlatAppearance.BorderSize = 0;
            return b;
        }

        private static Icon CreateAppIcon(bool locked)
        {
            using (var bmp = new Bitmap(32, 32))
            using (var g = Graphics.FromImage(bmp))
            {
                g.SmoothingMode = SmoothingMode.AntiAlias;
                Color bg = locked ? Color.FromArgb(220, 38, 38) : Color.FromArgb(16, 185, 129);
                using (var brush = new SolidBrush(bg))
                    g.FillEllipse(brush, 2, 2, 28, 28);
                using (var pen = new Pen(Color.White, 2.5f))
                    g.DrawArc(pen, 11, 7, 10, 10, 180, 180);
                using (var brush = new SolidBrush(Color.White))
                    g.FillRectangle(brush, 9, 14, 14, 10);
                return Icon.FromHandle(bmp.GetHicon());
            }
        }
    }
}
