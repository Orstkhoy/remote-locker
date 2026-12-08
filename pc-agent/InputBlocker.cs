using System;
using System.Diagnostics;
using System.Drawing;
using System.Runtime.InteropServices;
using System.Windows.Forms;

namespace RemoteLockerPC
{
    /// <summary>
    /// Low-level Win32 keyboard hook + cursor confinement while PC is locked.
    /// Blocks Win keys, Alt+Tab, Alt+F4, Ctrl+Esc, Ctrl+Shift+Esc, etc.
    /// Permits numeric PIN entry only when EmergencyPinMode is active.
    /// </summary>
    public class InputBlocker : IDisposable
    {
        private const int WH_KEYBOARD_LL = 13;
        private const int WM_KEYDOWN = 0x0100;
        private const int WM_SYSKEYDOWN = 0x0104;

        private delegate IntPtr LowLevelKeyboardProc(int nCode, IntPtr wParam, IntPtr lParam);

        [StructLayout(LayoutKind.Sequential)]
        private struct KBDLLHOOKSTRUCT
        {
            public uint vkCode;
            public uint scanCode;
            public uint flags;
            public uint time;
            public IntPtr dwExtraInfo;
        }

        [StructLayout(LayoutKind.Sequential)]
        private struct RECT
        {
            public int Left;
            public int Top;
            public int Right;
            public int Bottom;
        }

        [DllImport("user32.dll", CharSet = CharSet.Auto, SetLastError = true)]
        private static extern IntPtr SetWindowsHookEx(int idHook, LowLevelKeyboardProc lpfn, IntPtr hMod, uint dwThreadId);

        [DllImport("user32.dll", CharSet = CharSet.Auto, SetLastError = true)]
        [return: MarshalAs(UnmanagedType.Bool)]
        private static extern bool UnhookWindowsHookEx(IntPtr hhk);

        [DllImport("user32.dll", CharSet = CharSet.Auto, SetLastError = true)]
        private static extern IntPtr CallNextHookEx(IntPtr hhk, int nCode, IntPtr wParam, IntPtr lParam);

        [DllImport("kernel32.dll", CharSet = CharSet.Auto, SetLastError = true)]
        private static extern IntPtr GetModuleHandle(string lpModuleName);

        [DllImport("user32.dll")]
        private static extern short GetAsyncKeyState(int vKey);

        [DllImport("user32.dll")]
        [return: MarshalAs(UnmanagedType.Bool)]
        private static extern bool ClipCursor(ref RECT lpRect);

        [DllImport("user32.dll")]
        [return: MarshalAs(UnmanagedType.Bool)]
        private static extern bool ClipCursor(IntPtr lpRect);

        [DllImport("user32.dll")]
        [return: MarshalAs(UnmanagedType.Bool)]
        public static extern bool SetForegroundWindow(IntPtr hWnd);

        private IntPtr _hookId = IntPtr.Zero;
        private LowLevelKeyboardProc _proc;
        public volatile bool EmergencyPinMode;
        public event Action EmergencyChordPressed;

        public InputBlocker()
        {
            _proc = HookCallback;
        }

        public void Enable(Rectangle primaryBounds)
        {
            if (_hookId == IntPtr.Zero)
            {
                using (Process curProcess = Process.GetCurrentProcess())
                using (ProcessModule curModule = curProcess.MainModule)
                {
                    _hookId = SetWindowsHookEx(WH_KEYBOARD_LL, _proc, GetModuleHandle(curModule.ModuleName), 0);
                }
            }
            ConfineCursor(primaryBounds);
        }

        public void ConfineCursor(Rectangle bounds)
        {
            var r = new RECT
            {
                Left = bounds.Left,
                Top = bounds.Top,
                Right = bounds.Right,
                Bottom = bounds.Bottom
            };
            ClipCursor(ref r);
        }

        public void Disable()
        {
            EmergencyPinMode = false;
            if (_hookId != IntPtr.Zero)
            {
                UnhookWindowsHookEx(_hookId);
                _hookId = IntPtr.Zero;
            }
            ClipCursor(IntPtr.Zero);
        }

        private static bool IsKeyDown(Keys key)
        {
            return (GetAsyncKeyState((int)key) & 0x8000) != 0;
        }

        private IntPtr HookCallback(int nCode, IntPtr wParam, IntPtr lParam)
        {
            if (nCode >= 0)
            {
                var info = (KBDLLHOOKSTRUCT)Marshal.PtrToStructure(lParam, typeof(KBDLLHOOKSTRUCT));
                Keys key = (Keys)info.vkCode;
                bool isKeyDownEvent = wParam == (IntPtr)WM_KEYDOWN || wParam == (IntPtr)WM_SYSKEYDOWN;

                bool ctrl = IsKeyDown(Keys.LControlKey) || IsKeyDown(Keys.RControlKey);
                bool shift = IsKeyDown(Keys.LShiftKey) || IsKeyDown(Keys.RShiftKey);
                bool alt = IsKeyDown(Keys.LMenu) || IsKeyDown(Keys.RMenu) || (info.flags & 0x20) != 0;

                // Secret shortcut Ctrl+Shift+Alt+U opens hidden Emergency Recovery PIN pad
                if (isKeyDownEvent && ctrl && shift && alt && key == Keys.U)
                {
                    var handler = EmergencyChordPressed;
                    if (handler != null) handler();
                    return (IntPtr)1;
                }

                // Always block system escape / window switching keys
                if (key == Keys.LWin || key == Keys.RWin || key == Keys.Apps ||
                    key == Keys.Sleep || key == Keys.Tab || key == Keys.F4)
                {
                    return (IntPtr)1;
                }
                if (alt || ctrl)
                {
                    return (IntPtr)1;
                }

                // When Emergency PIN input is visible, permit ONLY digits + Backspace + Enter + Escape
                if (EmergencyPinMode)
                {
                    bool isDigit = (key >= Keys.D0 && key <= Keys.D9) ||
                                   (key >= Keys.NumPad0 && key <= Keys.NumPad9);
                    if (isDigit || key == Keys.Back || key == Keys.Enter || key == Keys.Escape)
                    {
                        return CallNextHookEx(_hookId, nCode, wParam, lParam);
                    }
                }

                // Block everything else while locked
                return (IntPtr)1;
            }

            return CallNextHookEx(_hookId, nCode, wParam, lParam);
        }

        public void Dispose()
        {
            Disable();
        }
    }
}
