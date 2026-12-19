using System;
using System.Drawing;
using System.Windows.Forms;

namespace RemoteLockerPC
{
    /// <summary>
    /// Dark-themed Emergency PIN verification modal used to guard sensitive actions
    /// (exiting RemoteLocker, resetting pairing secret, disabling auto-startup, changing PIN).
    /// Rate-limiting state is shared across instances so closing and reopening cannot bypass cooldown.
    /// </summary>
    public class PinVerifyDialog : Form
    {
        private static int _failedAttempts;
        private static DateTime _cooldownUntilUtc = DateTime.MinValue;

        private readonly Func<string, bool> _verifyPin;
        private readonly TextBox _pinInput;
        private readonly Label _errorLabel;

        public PinVerifyDialog(string title, string subtitle, Func<string, bool> verifyPin)
        {
            _verifyPin = verifyPin;

            Text = title;
            Size = new Size(344, 412);
            FormBorderStyle = FormBorderStyle.FixedDialog;
            MaximizeBox = false;
            MinimizeBox = false;
            ShowInTaskbar = false;
            TopMost = true;
            StartPosition = FormStartPosition.CenterScreen;
            BackColor = Color.FromArgb(15, 23, 42);
            ForeColor = Color.White;
            Font = new Font("Segoe UI", 9.5f);

            var hdr = new Label
            {
                Text = title,
                Font = new Font("Segoe UI Semibold", 12.5f, FontStyle.Bold),
                ForeColor = Color.White,
                TextAlign = ContentAlignment.MiddleCenter,
                Size = new Size(310, 28),
                Location = new Point(10, 14)
            };
            Controls.Add(hdr);

            var sub = new Label
            {
                Text = subtitle,
                Font = new Font("Segoe UI", 8.5f),
                ForeColor = Color.FromArgb(148, 163, 184),
                TextAlign = ContentAlignment.MiddleCenter,
                Size = new Size(306, 32),
                Location = new Point(12, 44)
            };
            Controls.Add(sub);

            _pinInput = new TextBox
            {
                Font = new Font("Consolas", 17f, FontStyle.Bold),
                UseSystemPasswordChar = true,
                TextAlign = HorizontalAlignment.Center,
                BackColor = Color.FromArgb(10, 15, 28),
                ForeColor = Color.White,
                BorderStyle = BorderStyle.FixedSingle,
                Size = new Size(256, 36),
                Location = new Point(36, 84),
                MaxLength = 12
            };
            _pinInput.KeyDown += (s, e) =>
            {
                if (e.KeyCode == Keys.Enter)
                {
                    e.SuppressKeyPress = true;
                    Submit();
                }
                else if (e.KeyCode == Keys.Escape)
                {
                    e.SuppressKeyPress = true;
                    DialogResult = DialogResult.Cancel;
                    Close();
                }
            };
            Controls.Add(_pinInput);

            _errorLabel = new Label
            {
                Text = "",
                Font = new Font("Segoe UI", 8.5f),
                ForeColor = Color.FromArgb(248, 113, 113),
                TextAlign = ContentAlignment.MiddleCenter,
                Size = new Size(306, 22),
                Location = new Point(12, 126)
            };
            Controls.Add(_errorLabel);

            string[] keys = { "1", "2", "3", "4", "5", "6", "7", "8", "9", "CLR", "0", "OK" };
            int startX = 44;
            int startY = 154;
            int btnW = 76;
            int btnH = 42;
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
                    Font = new Font("Segoe UI Semibold", 10.5f),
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
                        _errorLabel.Text = "";
                    }
                    else if (label == "OK")
                    {
                        Submit();
                    }
                    else if (_pinInput.Text.Length < 12)
                    {
                        _pinInput.Text += label;
                    }
                    _pinInput.Focus();
                    _pinInput.SelectionStart = _pinInput.Text.Length;
                };
                Controls.Add(btn);
            }

            var cancelBtn = new Button
            {
                Text = "Cancel (Esc)",
                Size = new Size(120, 26),
                Location = new Point(104, 348),
                FlatStyle = FlatStyle.Flat,
                Font = new Font("Segoe UI", 8.5f),
                ForeColor = Color.FromArgb(148, 163, 184),
                BackColor = Color.Transparent,
                Cursor = Cursors.Hand
            };
            cancelBtn.FlatAppearance.BorderSize = 0;
            cancelBtn.Click += (s, e) =>
            {
                DialogResult = DialogResult.Cancel;
                Close();
            };
            Controls.Add(cancelBtn);

            Shown += (s, e) =>
            {
                UpdateCooldownTextIfActive();
                _pinInput.Focus();
            };
        }

        private bool UpdateCooldownTextIfActive()
        {
            if (DateTime.UtcNow < _cooldownUntilUtc)
            {
                int rem = (int)Math.Ceiling((_cooldownUntilUtc - DateTime.UtcNow).TotalSeconds);
                _errorLabel.Text = "Too many wrong PINs. Wait " + rem + "s...";
                return true;
            }
            return false;
        }

        private void Submit()
        {
            if (UpdateCooldownTextIfActive())
                return;

            string entered = _pinInput.Text.Trim();
            if (_verifyPin != null && _verifyPin(entered))
            {
                _failedAttempts = 0;
                DialogResult = DialogResult.OK;
                Close();
                return;
            }

            _failedAttempts++;
            _pinInput.Text = "";
            if (_failedAttempts >= 5)
            {
                _cooldownUntilUtc = DateTime.UtcNow.AddSeconds(30);
                _failedAttempts = 0;
                _errorLabel.Text = "Too many wrong PINs. Locked for 30s.";
            }
            else
            {
                _errorLabel.Text = "Incorrect PIN (" + _failedAttempts + "/5)";
            }
        }

        public static bool Prompt(IWin32Window owner, string title, string subtitle, AppConfig config)
        {
            using (var dlg = new PinVerifyDialog(title, subtitle, pin => Security.VerifyPin(config, pin)))
            {
                return dlg.ShowDialog(owner) == DialogResult.OK;
            }
        }
    }
}
