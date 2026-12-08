using System;
using System.Collections.Generic;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Imaging;
using System.IO;
using System.Linq;
using System.Runtime.InteropServices;
using System.Windows.Forms;

namespace RemoteLockerPC
{
    public class CapturedFrame
    {
        public byte[] JpegBytes { get; set; }
        public int Width { get; set; }
        public int Height { get; set; }
        public int MonitorIndex { get; set; }
        public int MonitorCount { get; set; }
    }

    /// <summary>
    /// Handles multi-monitor screen capture (JPEG with live cursor overlay)
    /// and Win32 remote mouse / keyboard injection.
    /// </summary>
    public class ScreenService
    {
        private readonly bool _headless;
        private readonly ImageCodecInfo _jpegCodec;

        public ScreenService(bool headless)
        {
            _headless = headless;
            _jpegCodec = ImageCodecInfo.GetImageEncoders()
                .FirstOrDefault(c => c.FormatID == ImageFormat.Jpeg.Guid);
        }

        public List<Dictionary<string, object>> GetMonitorsInfo()
        {
            var screens = Screen.AllScreens;
            var list = new List<Dictionary<string, object>>();
            for (int i = 0; i < screens.Length; i++)
            {
                var s = screens[i];
                list.Add(new Dictionary<string, object>
                {
                    { "index", i },
                    { "name", "Monitor " + (i + 1) + (s.Primary ? " (Primary)" : "") },
                    { "width", s.Bounds.Width },
                    { "height", s.Bounds.Height },
                    { "primary", s.Primary }
                });
            }
            return list;
        }

        public CapturedFrame CaptureMonitorJpeg(int monitorIndex, int maxWidth, int quality)
        {
            var screens = Screen.AllScreens;
            if (screens.Length == 0)
                throw new InvalidOperationException("No displays detected");

            int idx = Math.Max(0, Math.Min(screens.Length - 1, monitorIndex));
            Rectangle bounds = screens[idx].Bounds;

            int clampedWidth = Math.Max(320, Math.Min(1920, maxWidth));
            int clampedQuality = Math.Max(20, Math.Min(95, quality));

            int outW = bounds.Width;
            int outH = bounds.Height;
            if (outW > clampedWidth)
            {
                double ratio = (double)clampedWidth / outW;
                outW = clampedWidth;
                outH = Math.Max(1, (int)Math.Round(bounds.Height * ratio));
            }

            using (var rawBmp = new Bitmap(bounds.Width, bounds.Height, PixelFormat.Format24bppRgb))
            {
                using (var g = Graphics.FromImage(rawBmp))
                {
                    try
                    {
                        g.CopyFromScreen(bounds.X, bounds.Y, 0, 0, bounds.Size, CopyPixelOperation.SourceCopy);
                        DrawCursorOverlay(g, bounds);
                    }
                    catch
                    {
                        // Fallback if running in non-interactive session
                        g.Clear(Color.FromArgb(15, 23, 42));
                    }
                }

                if (outW == bounds.Width && outH == bounds.Height)
                {
                    return new CapturedFrame
                    {
                        JpegBytes = EncodeJpeg(rawBmp, clampedQuality),
                        Width = outW,
                        Height = outH,
                        MonitorIndex = idx,
                        MonitorCount = screens.Length
                    };
                }

                using (var scaled = new Bitmap(outW, outH, PixelFormat.Format24bppRgb))
                {
                    using (var sg = Graphics.FromImage(scaled))
                    {
                        sg.InterpolationMode = InterpolationMode.Bilinear;
                        sg.CompositingQuality = CompositingQuality.HighSpeed;
                        sg.SmoothingMode = SmoothingMode.HighSpeed;
                        sg.DrawImage(rawBmp, 0, 0, outW, outH);
                    }

                    return new CapturedFrame
                    {
                        JpegBytes = EncodeJpeg(scaled, clampedQuality),
                        Width = outW,
                        Height = outH,
                        MonitorIndex = idx,
                        MonitorCount = screens.Length
                    };
                }
            }
        }

        private byte[] EncodeJpeg(Bitmap bmp, int quality)
        {
            using (var ms = new MemoryStream())
            {
                if (_jpegCodec != null)
                {
                    using (var ep = new EncoderParameters(1))
                    {
                        ep.Param[0] = new EncoderParameter(Encoder.Quality, (long)quality);
                        bmp.Save(ms, _jpegCodec, ep);
                    }
                }
                else
                {
                    bmp.Save(ms, ImageFormat.Jpeg);
                }
                return ms.ToArray();
            }
        }

        private static void DrawCursorOverlay(Graphics g, Rectangle monitorBounds)
        {
            try
            {
                Point p = Cursor.Position;
                if (!monitorBounds.Contains(p)) return;
                int x = p.X - monitorBounds.X;
                int y = p.Y - monitorBounds.Y;
                // Crisp high-visibility pointer triangle
                var pts = new[]
                {
                    new Point(x, y),
                    new Point(x, y + 18),
                    new Point(x + 5, y + 13),
                    new Point(x + 12, y + 13)
                };
                using (var fill = new SolidBrush(Color.White))
                using (var outline = new Pen(Color.Black, 1.5f))
                {
                    g.FillPolygon(fill, pts);
                    g.DrawPolygon(outline, pts);
                }
            }
            catch { }
        }

        public string HandleRemoteInput(Dictionary<string, object> args)
        {
            if (args == null)
                throw new ArgumentException("Missing input payload");

            string type = args.ContainsKey("type") ? Convert.ToString(args["type"]).ToUpperInvariant() : "";
            int monitorIdx = args.ContainsKey("monitor") ? Convert.ToInt32(args["monitor"]) : 0;

            var screens = Screen.AllScreens;
            int idx = Math.Max(0, Math.Min(screens.Length - 1, monitorIdx));
            Rectangle bounds = screens[idx].Bounds;

            double nx = args.ContainsKey("nx") ? Convert.ToDouble(args["nx"]) : 0.5;
            double ny = args.ContainsKey("ny") ? Convert.ToDouble(args["ny"]) : 0.5;
            nx = Math.Max(0.0, Math.Min(1.0, nx));
            ny = Math.Max(0.0, Math.Min(1.0, ny));

            int targetX = bounds.X + (int)Math.Round(nx * (bounds.Width - 1));
            int targetY = bounds.Y + (int)Math.Round(ny * (bounds.Height - 1));

            if (_headless)
            {
                return "Simulated " + type + " at (" + targetX + "," + targetY + ")";
            }

            switch (type)
            {
                case "MOVE":
                    SetCursorPos(targetX, targetY);
                    return "Moved cursor";

                case "CLICK":
                    SetCursorPos(targetX, targetY);
                    mouse_event(MOUSEEVENTF_LEFTDOWN, 0, 0, 0, UIntPtr.Zero);
                    mouse_event(MOUSEEVENTF_LEFTUP, 0, 0, 0, UIntPtr.Zero);
                    return "Left click";

                case "DOUBLE_CLICK":
                    SetCursorPos(targetX, targetY);
                    mouse_event(MOUSEEVENTF_LEFTDOWN, 0, 0, 0, UIntPtr.Zero);
                    mouse_event(MOUSEEVENTF_LEFTUP, 0, 0, 0, UIntPtr.Zero);
                    System.Threading.Thread.Sleep(45);
                    mouse_event(MOUSEEVENTF_LEFTDOWN, 0, 0, 0, UIntPtr.Zero);
                    mouse_event(MOUSEEVENTF_LEFTUP, 0, 0, 0, UIntPtr.Zero);
                    return "Double click";

                case "RIGHT_CLICK":
                    SetCursorPos(targetX, targetY);
                    mouse_event(MOUSEEVENTF_RIGHTDOWN, 0, 0, 0, UIntPtr.Zero);
                    mouse_event(MOUSEEVENTF_RIGHTUP, 0, 0, 0, UIntPtr.Zero);
                    return "Right click";

                case "SCROLL":
                    int delta = args.ContainsKey("delta") ? Convert.ToInt32(args["delta"]) : -3;
                    mouse_event(MOUSEEVENTF_WHEEL, 0, 0, (uint)(delta * 120), UIntPtr.Zero);
                    return "Scrolled";

                case "TYPE_TEXT":
                    string text = args.ContainsKey("text") ? Convert.ToString(args["text"]) : "";
                    if (!string.IsNullOrEmpty(text))
                        SendUnicodeString(text);
                    return "Typed text";

                case "KEY":
                    string keyName = args.ContainsKey("key") ? Convert.ToString(args["key"]).ToUpperInvariant() : "";
                    SendSpecialKey(keyName);
                    return "Key " + keyName;

                default:
                    throw new ArgumentException("Unknown remote input type: " + type);
            }
        }

        private static void SendSpecialKey(string keyName)
        {
            byte vk;
            switch (keyName)
            {
                case "ENTER": vk = 0x0D; break;
                case "BACKSPACE": vk = 0x08; break;
                case "ESCAPE": vk = 0x1B; break;
                case "TAB": vk = 0x09; break;
                case "SPACE": vk = 0x20; break;
                case "UP": vk = 0x26; break;
                case "DOWN": vk = 0x28; break;
                case "LEFT": vk = 0x25; break;
                case "RIGHT": vk = 0x27; break;
                case "WIN": vk = 0x5B; break;
                default: throw new ArgumentException("Unsupported key: " + keyName);
            }
            keybd_event(vk, 0, 0, UIntPtr.Zero);
            keybd_event(vk, 0, KEYEVENTF_KEYUP, UIntPtr.Zero);
        }

        private static void SendUnicodeString(string text)
        {
            var inputs = new List<INPUT>(text.Length * 2);
            foreach (char ch in text)
            {
                if (ch == '\r') continue;
                if (ch == '\n')
                {
                    SendSpecialKey("ENTER");
                    continue;
                }
                inputs.Add(new INPUT
                {
                    type = INPUT_KEYBOARD,
                    U = new InputUnion
                    {
                        ki = new KEYBDINPUT { wVk = 0, wScan = ch, dwFlags = KEYEVENTF_UNICODE }
                    }
                });
                inputs.Add(new INPUT
                {
                    type = INPUT_KEYBOARD,
                    U = new InputUnion
                    {
                        ki = new KEYBDINPUT { wVk = 0, wScan = ch, dwFlags = KEYEVENTF_UNICODE | KEYEVENTF_KEYUP }
                    }
                });
            }
            if (inputs.Count > 0)
            {
                SendInput((uint)inputs.Count, inputs.ToArray(), Marshal.SizeOf(typeof(INPUT)));
            }
        }

        private const uint MOUSEEVENTF_LEFTDOWN = 0x0002;
        private const uint MOUSEEVENTF_LEFTUP = 0x0004;
        private const uint MOUSEEVENTF_RIGHTDOWN = 0x0008;
        private const uint MOUSEEVENTF_RIGHTUP = 0x0010;
        private const uint MOUSEEVENTF_WHEEL = 0x0800;

        private const int INPUT_KEYBOARD = 1;
        private const uint KEYEVENTF_KEYUP = 0x0002;
        private const uint KEYEVENTF_UNICODE = 0x0004;

        [StructLayout(LayoutKind.Sequential)]
        private struct INPUT
        {
            public int type;
            public InputUnion U;
        }

        [StructLayout(LayoutKind.Explicit)]
        private struct InputUnion
        {
            [FieldOffset(0)] public MOUSEINPUT mi;
            [FieldOffset(0)] public KEYBDINPUT ki;
        }

        [StructLayout(LayoutKind.Sequential)]
        private struct MOUSEINPUT
        {
            public int dx, dy;
            public uint mouseData, dwFlags, time;
            public UIntPtr dwExtraInfo;
        }

        [StructLayout(LayoutKind.Sequential)]
        private struct KEYBDINPUT
        {
            public ushort wVk;
            public ushort wScan;
            public uint dwFlags;
            public uint time;
            public UIntPtr dwExtraInfo;
        }

        [DllImport("user32.dll")]
        private static extern bool SetCursorPos(int X, int Y);

        [DllImport("user32.dll")]
        private static extern void mouse_event(uint dwFlags, uint dx, uint dy, uint dwData, UIntPtr dwExtraInfo);

        [DllImport("user32.dll")]
        private static extern void keybd_event(byte bVk, byte bScan, uint dwFlags, UIntPtr dwExtraInfo);

        [DllImport("user32.dll", SetLastError = true)]
        private static extern uint SendInput(uint nInputs, INPUT[] pInputs, int cbSize);
    }
}
