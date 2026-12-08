using System;
using System.Collections.Generic;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Windows.Forms;

namespace RemoteLockerPC
{
    public class LockOverlayForm : Form
    {
        private readonly bool _isPrimary;
        private readonly Func<string, bool> _verifyPin;
        private readonly Action _onEmergencyUnlocked;
        private readonly Func<string> _getConnectionSummary;
        private readonly InputBlocker _blocker;

        public bool AllowAuthorizedClose { get; set; }

        private Label _clockLabel;
        private Label _dateLabel;
        private Label _statusBadge;
        private Panel _pinPanel;
        private TextBox _pinInput;
        private Label _pinErrorLabel;
        private Button _emergencyTriggerBtn;
        private Timer _uiTimer;

        private int _failedAttempts;
        private DateTime _cooldownUntilUtc = DateTime.MinValue;

        public LockOverlayForm(
            Screen screen,
            bool isPrimary,
            InputBlocker blocker,
            Func<string, bool> verifyPin,
            Action onEmergencyUnlocked,
            Func<string> getConnectionSummary)
        {
            _isPrimary = isPrimary;
            _blocker = blocker;
            _verifyPin = verifyPin;
            _onEmergencyUnlocked = onEmergencyUnlocked;
            _getConnectionSummary = getConnectionSummary;

            FormBorderStyle = FormBorderStyle.None;
            StartPosition = FormStartPosition.Manual;
            Bounds = screen.Bounds;
            TopMost = true;
            ShowInTaskbar = false;
            BackColor = Color.FromArgb(8, 11, 20);
            DoubleBuffered = true;
            KeyPreview = true;

            if (_isPrimary)
            {
                BuildPrimaryUi();
            }

            _uiTimer = new Timer { Interval = 250 };
            _uiTimer.Tick += OnWatchdogTick;
            _uiTimer.Start();
        }

        private void BuildPrimaryUi()
        {
            int cx = Width / 2;
            int cy = Height / 2;

            // Center card container
            var centerPanel = new Panel
            {
                Size = new Size(520, 420),
                Location = new Point(cx - 260, cy - 230),
                BackColor = Color.Transparent
            };

            var shieldIcon = new Panel
            {
                Size = new Size(92, 92),
                Location = new Point(214, 10),
                BackColor = Color.Transparent
            };
            shieldIcon.Paint += (s, e) =>
            {
                e.Graphics.SmoothingMode = SmoothingMode.AntiAlias;
                using (var glowBrush = new SolidBrush(Color.FromArgb(40, 239, 68, 68)))
                    e.Graphics.FillEllipse(glowBrush, 4, 4, 84, 84);
                using (var pen = new Pen(Color.FromArgb(248, 113, 113), 3f))
                    e.Graphics.DrawEllipse(pen, 14, 14, 64, 64);
                // Padlock shackle
                using (var pen = new Pen(Color.White, 4f))
                    e.Graphics.DrawArc(pen, 34, 28, 24, 24, 180, 180);
                // Padlock body
                using (var bodyBrush = new SolidBrush(Color.White))
                    e.Graphics.FillRectangle(bodyBrush, 30, 42, 32, 24);
                using (var holeBrush = new SolidBrush(Color.FromArgb(8, 11, 20)))
                    e.Graphics.FillEllipse(holeBrush, 42, 50, 8, 8);
            };
            centerPanel.Controls.Add(shieldIcon);

            _clockLabel = new Label
            {
                Text = DateTime.Now.ToString("HH:mm"),
                Font = new Font("Segoe UI Light", 56f, FontStyle.Regular),
                ForeColor = Color.White,
                TextAlign = ContentAlignment.MiddleCenter,
                Size = new Size(520, 96),
                Location = new Point(0, 110),
                BackColor = Color.Transparent
            };
            centerPanel.Controls.Add(_clockLabel);

            _dateLabel = new Label
            {
                Text = DateTime.Now.ToString("dddd, MMMM d, yyyy"),
                Font = new Font("Segoe UI", 13f, FontStyle.Regular),
                ForeColor = Color.FromArgb(148, 163, 184),
                TextAlign = ContentAlignment.MiddleCenter,
                Size = new Size(520, 30),
                Location = new Point(0, 204),
                BackColor = Color.Transparent
            };
            centerPanel.Controls.Add(_dateLabel);

            var titleLabel = new Label
            {
                Text = "PC LOCKED",
                Font = new Font("Segoe UI Semibold", 18f, FontStyle.Bold),
                ForeColor = Color.FromArgb(248, 113, 113),
                TextAlign = ContentAlignment.MiddleCenter,
                Size = new Size(520, 36),
                Location = new Point(0, 256),
                BackColor = Color.Transparent
            };
            centerPanel.Controls.Add(titleLabel);

            var subLabel = new Label
            {
                Text = "Unlock remotely using your RemoteLocker Android app",
                Font = new Font("Segoe UI", 11.5f, FontStyle.Regular),
                ForeColor = Color.FromArgb(203, 213, 225),
                TextAlign = ContentAlignment.MiddleCenter,
                Size = new Size(520, 28),
                Location = new Point(0, 294),
                BackColor = Color.Transparent
            };
            centerPanel.Controls.Add(subLabel);

            _statusBadge = new Label
            {
                Text = _getConnectionSummary != null ? _getConnectionSummary() : "Waiting for phone...",
                Font = new Font("Segoe UI", 9.5f, FontStyle.Regular),
                ForeColor = Color.FromArgb(100, 116, 139),
                TextAlign = ContentAlignment.MiddleCenter,
                Size = new Size(520, 26),
                Location = new Point(0, 336),
                BackColor = Color.Transparent
            };
            centerPanel.Controls.Add(_statusBadge);

            Controls.Add(centerPanel);

            // Subtle, discrete Emergency Unlock trigger at bottom-right corner
            _emergencyTriggerBtn = new Button
            {
                Text = "Emergency PIN",
                FlatStyle = FlatStyle.Flat,
                ForeColor = Color.FromArgb(55, 65, 81),
                BackColor = Color.FromArgb(8, 11, 20),
                Font = new Font("Segoe UI", 8.5f),
                Size = new Size(116, 28),
                Location = new Point(Width - 134, Height - 44),
                Cursor = Cursors.Hand,
                TabStop = false
            };
            _emergencyTriggerBtn.FlatAppearance.BorderSize = 0;
            _emergencyTriggerBtn.FlatAppearance.MouseOverBackColor = Color.FromArgb(22, 28, 45);
            _emergencyTriggerBtn.Click += (s, e) => ShowEmergencyPinPanel();
            Controls.Add(_emergencyTriggerBtn);

            BuildEmergencyPinPanel();
        }

        private void BuildEmergencyPinPanel()
        {
            _pinPanel = new Panel
            {
                Size = new Size(340, 370),
                Location = new Point((Width - 340) / 2, (Height - 370) / 2),
                BackColor = Color.FromArgb(18, 24, 38),
                Visible = false
            };
            _pinPanel.Paint += (s, e) =>
            {
                using (var pen = new Pen(Color.FromArgb(51, 65, 85), 1.5f))
                    e.Graphics.DrawRectangle(pen, 0, 0, _pinPanel.Width - 1, _pinPanel.Height - 1);
            };

            var hdr = new Label
            {
                Text = "Emergency Recovery PIN",
                Font = new Font("Segoe UI Semibold", 13f, FontStyle.Bold),
                ForeColor = Color.White,
                TextAlign = ContentAlignment.MiddleCenter,
                Size = new Size(340, 34),
                Location = new Point(0, 16)
            };
            _pinPanel.Controls.Add(hdr);

            _pinInput = new TextBox
            {
                Font = new Font("Consolas", 18f, FontStyle.Bold),
                UseSystemPasswordChar = true,
                TextAlign = HorizontalAlignment.Center,
                BackColor = Color.FromArgb(10, 15, 28),
                ForeColor = Color.White,
                BorderStyle = BorderStyle.FixedSingle,
                Size = new Size(260, 38),
                Location = new Point(40, 58),
                MaxLength = 12
            };
            _pinInput.KeyDown += (s, e) =>
            {
                if (e.KeyCode == Keys.Enter)
                {
                    e.SuppressKeyPress = true;
                    SubmitEmergencyPin();
                }
                else if (e.KeyCode == Keys.Escape)
                {
                    e.SuppressKeyPress = true;
                    HideEmergencyPinPanel();
                }
            };
            _pinPanel.Controls.Add(_pinInput);

            _pinErrorLabel = new Label
            {
                Text = "",
                Font = new Font("Segoe UI", 9f),
                ForeColor = Color.FromArgb(248, 113, 113),
                TextAlign = ContentAlignment.MiddleCenter,
                Size = new Size(320, 22),
                Location = new Point(10, 102)
            };
            _pinPanel.Controls.Add(_pinErrorLabel);

            // On-screen clickable numeric keypad (so unlocking works even without keyboard)
            string[] keys = { "1", "2", "3", "4", "5", "6", "7", "8", "9", "CLR", "0", "OK" };
            int startX = 48;
            int startY = 132;
            int btnW = 76;
            int btnH = 44;
            int gap = 8;

            for (int i = 0; i < keys.Length; i++)
            {
                int row = i / 3;
                int col = i % 3;
                string label = keys[i];
                var btn = new Button
                {
                    Text = label,
                    Size = new Size(btnW, btnH),
                    Location = new Point(startX + col * (btnW + gap), startY + row * (btnH + gap)),
                    FlatStyle = FlatStyle.Flat,
                    Font = new Font("Segoe UI Semibold", 11f),
                    ForeColor = Color.White,
                    BackColor = label == "OK"
                        ? Color.FromArgb(16, 185, 129)
                        : (label == "CLR" ? Color.FromArgb(51, 65, 85) : Color.FromArgb(30, 41, 59)),
                    Cursor = Cursors.Hand
                };
                btn.FlatAppearance.BorderSize = 0;
                btn.Click += (s, e) =>
                {
                    if (label == "CLR")
                    {
                        _pinInput.Text = "";
                        _pinErrorLabel.Text = "";
                    }
                    else if (label == "OK")
                    {
                        SubmitEmergencyPin();
                    }
                    else if (_pinInput.Text.Length < 12)
                    {
                        _pinInput.Text += label;
                    }
                };
                _pinPanel.Controls.Add(btn);
            }

            var cancelBtn = new Button
            {
                Text = "Cancel (Esc)",
                Size = new Size(120, 28),
                Location = new Point(110, 334),
                FlatStyle = FlatStyle.Flat,
                Font = new Font("Segoe UI", 9f),
                ForeColor = Color.FromArgb(148, 163, 184),
                BackColor = Color.Transparent,
                Cursor = Cursors.Hand
            };
            cancelBtn.FlatAppearance.BorderSize = 0;
            cancelBtn.Click += (s, e) => HideEmergencyPinPanel();
            _pinPanel.Controls.Add(cancelBtn);

            Controls.Add(_pinPanel);
            _pinPanel.BringToFront();
        }

        public void ShowEmergencyPinPanel()
        {
            if (!_isPrimary) return;
            if (InvokeRequired)
            {
                BeginInvoke(new Action(ShowEmergencyPinPanel));
                return;
            }
            _pinInput.Text = "";
            _pinErrorLabel.Text = "";
            _pinPanel.Visible = true;
            _pinPanel.BringToFront();
            if (_blocker != null) _blocker.EmergencyPinMode = true;
            _pinInput.Focus();
        }

        private void HideEmergencyPinPanel()
        {
            _pinPanel.Visible = false;
            _pinInput.Text = "";
            _pinErrorLabel.Text = "";
            if (_blocker != null) _blocker.EmergencyPinMode = false;
        }

        private void SubmitEmergencyPin()
        {
            if (DateTime.UtcNow < _cooldownUntilUtc)
            {
                int rem = (int)Math.Ceiling((_cooldownUntilUtc - DateTime.UtcNow).TotalSeconds);
                _pinErrorLabel.Text = "Too many tries. Wait " + rem + "s...";
                return;
            }

            string entered = _pinInput.Text.Trim();
            if (_verifyPin != null && _verifyPin(entered))
            {
                _failedAttempts = 0;
                if (_onEmergencyUnlocked != null)
                    _onEmergencyUnlocked();
            }
            else
            {
                _failedAttempts++;
                _pinInput.Text = "";
                if (_failedAttempts >= 5)
                {
                    _cooldownUntilUtc = DateTime.UtcNow.AddSeconds(30);
                    _failedAttempts = 0;
                    _pinErrorLabel.Text = "Too many wrong PINs. Locked for 30s.";
                }
                else
                {
                    _pinErrorLabel.Text = "Incorrect PIN (" + _failedAttempts + "/5)";
                }
            }
        }

        private void OnWatchdogTick(object sender, EventArgs e)
        {
            if (AllowAuthorizedClose || IsDisposed) return;

            TopMost = true;
            if (_isPrimary)
            {
                _clockLabel.Text = DateTime.Now.ToString("HH:mm");
                _dateLabel.Text = DateTime.Now.ToString("dddd, MMMM d, yyyy");
                if (_getConnectionSummary != null)
                    _statusBadge.Text = _getConnectionSummary();

                if (Form.ActiveForm != this)
                {
                    Activate();
                    BringToFront();
                    InputBlocker.SetForegroundWindow(Handle);
                }
                if (_blocker != null)
                    _blocker.ConfineCursor(Bounds);
            }
        }

        protected override void OnFormClosing(FormClosingEventArgs e)
        {
            if (!AllowAuthorizedClose)
            {
                e.Cancel = true;
                return;
            }
            if (_uiTimer != null)
            {
                _uiTimer.Stop();
                _uiTimer.Dispose();
                _uiTimer = null;
            }
            base.OnFormClosing(e);
        }

        protected override CreateParams CreateParams
        {
            get
            {
                var cp = base.CreateParams;
                cp.ExStyle |= 0x00000008; // WS_EX_TOPMOST
                cp.ExStyle |= 0x00000080; // WS_EX_TOOLWINDOW (hide from Alt+Tab switcher)
                return cp;
            }
        }
    }

    public class LockManager : IDisposable
    {
        private readonly object _sync = new object();
        private readonly AppConfig _config;
        private readonly Control _uiInvoker;
        private readonly bool _headless;
        private readonly Func<string> _getConnectionSummary;

        private readonly InputBlocker _blocker = new InputBlocker();
        private readonly List<LockOverlayForm> _overlays = new List<LockOverlayForm>();
        private LockOverlayForm _primaryOverlay;
        private volatile bool _isLocked;

        public bool IsLocked { get { return _isLocked; } }
        public event Action<bool> LockStateChanged;

        public LockManager(AppConfig config, Control uiInvoker, bool headless, Func<string> getConnectionSummary)
        {
            _config = config;
            _uiInvoker = uiInvoker;
            _headless = headless;
            _getConnectionSummary = getConnectionSummary;
            _blocker.EmergencyChordPressed += () =>
            {
                if (_primaryOverlay != null && !_primaryOverlay.IsDisposed)
                    _primaryOverlay.ShowEmergencyPinPanel();
            };
        }

        public void Lock()
        {
            lock (_sync)
            {
                if (_isLocked) return;
                _isLocked = true;
            }

            if (!_headless && _uiInvoker != null && !_uiInvoker.IsDisposed)
            {
                _uiInvoker.BeginInvoke(new Action(ShowOverlaysOnUiThread));
            }
            NotifyState(true);
        }

        public void Unlock()
        {
            lock (_sync)
            {
                if (!_isLocked) return;
                _isLocked = false;
            }

            if (!_headless && _uiInvoker != null && !_uiInvoker.IsDisposed)
            {
                _uiInvoker.BeginInvoke(new Action(CloseOverlaysOnUiThread));
            }
            NotifyState(false);
        }

        private void ShowOverlaysOnUiThread()
        {
            CloseOverlaysOnUiThread();

            Screen primary = Screen.PrimaryScreen;
            foreach (Screen screen in Screen.AllScreens)
            {
                bool isPrimary = screen.DeviceName == primary.DeviceName;
                var overlay = new LockOverlayForm(
                    screen,
                    isPrimary,
                    _blocker,
                    pin => Security.VerifyPin(_config, pin),
                    () => Unlock(),
                    _getConnectionSummary);
                _overlays.Add(overlay);
                if (isPrimary) _primaryOverlay = overlay;
                overlay.Show();
            }

            if (_primaryOverlay != null)
            {
                _primaryOverlay.Activate();
                _primaryOverlay.BringToFront();
                _blocker.Enable(primary.Bounds);
            }
        }

        private void CloseOverlaysOnUiThread()
        {
            _blocker.Disable();
            foreach (var overlay in _overlays)
            {
                if (overlay != null && !overlay.IsDisposed)
                {
                    overlay.AllowAuthorizedClose = true;
                    overlay.Close();
                    overlay.Dispose();
                }
            }
            _overlays.Clear();
            _primaryOverlay = null;
        }

        private void NotifyState(bool locked)
        {
            var handler = LockStateChanged;
            if (handler != null) handler(locked);
        }

        public void Dispose()
        {
            if (!_headless && _uiInvoker != null && !_uiInvoker.IsDisposed && _uiInvoker.InvokeRequired)
            {
                try { _uiInvoker.Invoke(new Action(CloseOverlaysOnUiThread)); } catch { }
            }
            else
            {
                CloseOverlaysOnUiThread();
            }
            _blocker.Dispose();
        }
    }
}
