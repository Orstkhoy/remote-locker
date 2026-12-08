using System;
using System.Collections.Generic;
using System.Drawing;
using System.Text;

namespace RemoteLockerPC
{
    /// <summary>
    /// Minimal ISO/IEC 18004 QR Code encoder (Byte mode, ECC Level L, Versions 1..15).
    /// Zero external dependencies.
    /// </summary>
    public static class QrEncoder
    {
        private struct VersionSpec
        {
            public int DataCodewords;
            public int EcPerBlock;
            public int Group1Blocks;
            public int Group1Data;
            public int Group2Blocks;
            public int Group2Data;
            public int[] Alignment;
        }

        // ISO/IEC 18004 Table 9 (ECC Level L) & Annex E alignment coordinates
        private static readonly VersionSpec[] Specs = new VersionSpec[]
        {
            new VersionSpec(), // 0 unused
            new VersionSpec { DataCodewords = 19,  EcPerBlock = 7,  Group1Blocks = 1, Group1Data = 19,  Group2Blocks = 0, Group2Data = 0,   Alignment = new int[0] },
            new VersionSpec { DataCodewords = 34,  EcPerBlock = 10, Group1Blocks = 1, Group1Data = 34,  Group2Blocks = 0, Group2Data = 0,   Alignment = new[] { 6, 18 } },
            new VersionSpec { DataCodewords = 55,  EcPerBlock = 15, Group1Blocks = 1, Group1Data = 55,  Group2Blocks = 0, Group2Data = 0,   Alignment = new[] { 6, 22 } },
            new VersionSpec { DataCodewords = 80,  EcPerBlock = 20, Group1Blocks = 1, Group1Data = 80,  Group2Blocks = 0, Group2Data = 0,   Alignment = new[] { 6, 26 } },
            new VersionSpec { DataCodewords = 108, EcPerBlock = 26, Group1Blocks = 1, Group1Data = 108, Group2Blocks = 0, Group2Data = 0,   Alignment = new[] { 6, 30 } },
            new VersionSpec { DataCodewords = 136, EcPerBlock = 18, Group1Blocks = 2, Group1Data = 68,  Group2Blocks = 0, Group2Data = 0,   Alignment = new[] { 6, 34 } },
            new VersionSpec { DataCodewords = 156, EcPerBlock = 20, Group1Blocks = 2, Group1Data = 78,  Group2Blocks = 0, Group2Data = 0,   Alignment = new[] { 6, 22, 38 } },
            new VersionSpec { DataCodewords = 194, EcPerBlock = 24, Group1Blocks = 2, Group1Data = 97,  Group2Blocks = 0, Group2Data = 0,   Alignment = new[] { 6, 24, 42 } },
            new VersionSpec { DataCodewords = 232, EcPerBlock = 30, Group1Blocks = 2, Group1Data = 116, Group2Blocks = 0, Group2Data = 0,   Alignment = new[] { 6, 26, 46 } },
            new VersionSpec { DataCodewords = 274, EcPerBlock = 18, Group1Blocks = 2, Group1Data = 68,  Group2Blocks = 2, Group2Data = 69,  Alignment = new[] { 6, 28, 50 } },
            new VersionSpec { DataCodewords = 324, EcPerBlock = 20, Group1Blocks = 4, Group1Data = 81,  Group2Blocks = 0, Group2Data = 0,   Alignment = new[] { 6, 30, 54 } },
            new VersionSpec { DataCodewords = 370, EcPerBlock = 24, Group1Blocks = 2, Group1Data = 92,  Group2Blocks = 2, Group2Data = 93,  Alignment = new[] { 6, 32, 58 } },
            new VersionSpec { DataCodewords = 428, EcPerBlock = 26, Group1Blocks = 4, Group1Data = 107, Group2Blocks = 0, Group2Data = 0,   Alignment = new[] { 6, 34, 62 } },
            new VersionSpec { DataCodewords = 461, EcPerBlock = 30, Group1Blocks = 3, Group1Data = 115, Group2Blocks = 1, Group2Data = 116, Alignment = new[] { 6, 26, 46, 66 } },
            new VersionSpec { DataCodewords = 523, EcPerBlock = 22, Group1Blocks = 5, Group1Data = 87,  Group2Blocks = 1, Group2Data = 88,  Alignment = new[] { 6, 26, 48, 70 } },
        };

        public static bool[,] Encode(string text)
        {
            byte[] payload = Encoding.UTF8.GetBytes(text);
            int version = -1;
            for (int v = 1; v < Specs.Length; v++)
            {
                int countBits = v <= 9 ? 8 : 16;
                int neededBits = 4 + countBits + payload.Length * 8;
                if (neededBits <= Specs[v].DataCodewords * 8)
                {
                    version = v;
                    break;
                }
            }
            if (version < 0)
                throw new InvalidOperationException("QR payload too long (" + payload.Length + " bytes)");

            VersionSpec spec = Specs[version];
            byte[] dataCodewords = BuildDataCodewords(payload, version, spec.DataCodewords);
            byte[] finalCodewords = BuildInterleavedCodewords(dataCodewords, spec);

            int size = version * 4 + 17;
            bool[,] isFunction = new bool[size, size];
            bool[,] modules = new bool[size, size];

            DrawFunctionPatterns(modules, isFunction, version, spec);
            DrawDataBits(modules, isFunction, finalCodewords);

            // Evaluate all 8 masks and choose lowest penalty
            int bestMask = 0;
            int bestPenalty = int.MaxValue;
            bool[,] bestMatrix = null;

            for (int mask = 0; mask < 8; mask++)
            {
                bool[,] candidate = (bool[,])modules.Clone();
                ApplyMask(candidate, isFunction, mask);
                DrawFormatBits(candidate, mask);
                int penalty = ComputePenalty(candidate);
                if (penalty < bestPenalty)
                {
                    bestPenalty = penalty;
                    bestMask = mask;
                    bestMatrix = candidate;
                }
            }

            return bestMatrix;
        }

        public static Bitmap RenderBitmap(string text, int pixelsPerModule = 5, int quietZone = 4)
        {
            bool[,] matrix = Encode(text);
            int modules = matrix.GetLength(0);
            int total = (modules + quietZone * 2) * pixelsPerModule;
            var bmp = new Bitmap(total, total);
            using (Graphics g = Graphics.FromImage(bmp))
            {
                g.Clear(Color.White);
                using (var brush = new SolidBrush(Color.FromArgb(15, 23, 42)))
                {
                    for (int y = 0; y < modules; y++)
                    {
                        for (int x = 0; x < modules; x++)
                        {
                            if (matrix[y, x])
                            {
                                g.FillRectangle(
                                    brush,
                                    (x + quietZone) * pixelsPerModule,
                                    (y + quietZone) * pixelsPerModule,
                                    pixelsPerModule,
                                    pixelsPerModule);
                            }
                        }
                    }
                }
            }
            return bmp;
        }

        private static byte[] BuildDataCodewords(byte[] payload, int version, int capacityBytes)
        {
            var bits = new List<int>(capacityBytes * 8);
            // Mode indicator: Byte mode = 0100
            AppendBits(bits, 0x4, 4);
            // Character count
            AppendBits(bits, payload.Length, version <= 9 ? 8 : 16);
            // Data bytes
            foreach (byte b in payload)
                AppendBits(bits, b, 8);

            int capBits = capacityBytes * 8;
            int term = Math.Min(4, capBits - bits.Count);
            AppendBits(bits, 0, term);
            while (bits.Count % 8 != 0)
                bits.Add(0);

            byte[] result = new byte[capacityBytes];
            int idx = 0;
            for (int i = 0; i < bits.Count; i += 8)
            {
                int val = 0;
                for (int j = 0; j < 8; j++)
                    val = (val << 1) | bits[i + j];
                result[idx++] = (byte)val;
            }

            byte[] padBytes = { 0xEC, 0x11 };
            int p = 0;
            while (idx < capacityBytes)
            {
                result[idx++] = padBytes[p++ & 1];
            }
            return result;
        }

        private static void AppendBits(List<int> bits, int val, int len)
        {
            for (int i = len - 1; i >= 0; i--)
                bits.Add((val >> i) & 1);
        }

        private static byte[] BuildInterleavedCodewords(byte[] data, VersionSpec spec)
        {
            var dataBlocks = new List<byte[]>();
            var ecBlocks = new List<byte[]>();
            byte[] generator = ReedSolomonGenerator(spec.EcPerBlock);

            int offset = 0;
            for (int i = 0; i < spec.Group1Blocks; i++)
            {
                byte[] blk = new byte[spec.Group1Data];
                Array.Copy(data, offset, blk, 0, spec.Group1Data);
                offset += spec.Group1Data;
                dataBlocks.Add(blk);
                ecBlocks.Add(ReedSolomonRemainder(blk, generator));
            }
            for (int i = 0; i < spec.Group2Blocks; i++)
            {
                byte[] blk = new byte[spec.Group2Data];
                Array.Copy(data, offset, blk, 0, spec.Group2Data);
                offset += spec.Group2Data;
                dataBlocks.Add(blk);
                ecBlocks.Add(ReedSolomonRemainder(blk, generator));
            }

            var output = new List<byte>();
            int maxDataLen = Math.Max(spec.Group1Data, spec.Group2Data);
            for (int i = 0; i < maxDataLen; i++)
            {
                foreach (var blk in dataBlocks)
                {
                    if (i < blk.Length) output.Add(blk[i]);
                }
            }
            for (int i = 0; i < spec.EcPerBlock; i++)
            {
                foreach (var ec in ecBlocks)
                    output.Add(ec[i]);
            }
            return output.ToArray();
        }

        private static byte GfMultiply(int x, int y)
        {
            int z = 0;
            for (int i = 7; i >= 0; i--)
            {
                z = (z << 1) ^ ((z >> 7) * 0x11D);
                z ^= ((y >> i) & 1) * x;
            }
            return (byte)z;
        }

        private static byte[] ReedSolomonGenerator(int degree)
        {
            byte[] result = new byte[degree];
            result[degree - 1] = 1;
            int root = 1;
            for (int i = 0; i < degree; i++)
            {
                for (int j = 0; j < degree; j++)
                {
                    result[j] = GfMultiply(result[j], root);
                    if (j + 1 < degree)
                        result[j] ^= result[j + 1];
                }
                root = GfMultiply(root, 0x02);
            }
            return result;
        }

        private static byte[] ReedSolomonRemainder(byte[] data, byte[] divisor)
        {
            byte[] result = new byte[divisor.Length];
            foreach (byte b in data)
            {
                byte factor = (byte)(b ^ result[0]);
                Array.Copy(result, 1, result, 0, result.Length - 1);
                result[result.Length - 1] = 0;
                for (int i = 0; i < divisor.Length; i++)
                    result[i] ^= GfMultiply(divisor[i], factor);
            }
            return result;
        }

        private static void SetFunc(bool[,] modules, bool[,] isFunc, int r, int c, bool dark)
        {
            int size = modules.GetLength(0);
            if (r >= 0 && r < size && c >= 0 && c < size)
            {
                modules[r, c] = dark;
                isFunc[r, c] = true;
            }
        }

        private static void DrawFinder(bool[,] modules, bool[,] isFunc, int top, int left)
        {
            for (int dr = -1; dr <= 7; dr++)
            {
                for (int dc = -1; dc <= 7; dc++)
                {
                    int r = top + dr;
                    int c = left + dc;
                    bool dark = false;
                    if (dr >= 0 && dr <= 6 && dc >= 0 && dc <= 6)
                    {
                        int dist = Math.Max(Math.Abs(dr - 3), Math.Abs(dc - 3));
                        dark = dist != 2;
                    }
                    SetFunc(modules, isFunc, r, c, dark);
                }
            }
        }

        private static void DrawAlignment(bool[,] modules, bool[,] isFunc, int centerR, int centerC)
        {
            for (int dr = -2; dr <= 2; dr++)
            {
                for (int dc = -2; dc <= 2; dc++)
                {
                    int dist = Math.Max(Math.Abs(dr), Math.Abs(dc));
                    SetFunc(modules, isFunc, centerR + dr, centerC + dc, dist != 1);
                }
            }
        }

        private static void DrawFunctionPatterns(bool[,] modules, bool[,] isFunc, int version, VersionSpec spec)
        {
            int size = modules.GetLength(0);

            // Timing patterns
            for (int i = 0; i < size; i++)
            {
                SetFunc(modules, isFunc, 6, i, i % 2 == 0);
                SetFunc(modules, isFunc, i, 6, i % 2 == 0);
            }

            // Three finder patterns
            DrawFinder(modules, isFunc, 0, 0);
            DrawFinder(modules, isFunc, 0, size - 7);
            DrawFinder(modules, isFunc, size - 7, 0);

            // Alignment patterns
            int[] align = spec.Alignment;
            for (int i = 0; i < align.Length; i++)
            {
                for (int j = 0; j < align.Length; j++)
                {
                    bool skip = (i == 0 && j == 0) ||
                                (i == 0 && j == align.Length - 1) ||
                                (i == align.Length - 1 && j == 0);
                    if (!skip)
                        DrawAlignment(modules, isFunc, align[i], align[j]);
                }
            }

            // Reserve format info areas
            for (int i = 0; i <= 8; i++)
            {
                SetFunc(modules, isFunc, 8, i, false);
                SetFunc(modules, isFunc, i, 8, false);
            }
            for (int i = size - 8; i < size; i++)
            {
                SetFunc(modules, isFunc, 8, i, false);
                SetFunc(modules, isFunc, i, 8, false);
            }
            // Dark module
            SetFunc(modules, isFunc, size - 8, 8, true);

            // Version info for version >= 7
            if (version >= 7)
            {
                int rem = version;
                for (int i = 0; i < 12; i++)
                    rem = (rem << 1) ^ ((rem >> 11) * 0x1F25);
                int bits = (version << 12) | rem;
                for (int i = 0; i < 18; i++)
                {
                    bool bit = ((bits >> i) & 1) != 0;
                    int a = size - 11 + (i % 3);
                    int b = i / 3;
                    SetFunc(modules, isFunc, a, b, bit);
                    SetFunc(modules, isFunc, b, a, bit);
                }
            }
        }

        private static void DrawDataBits(bool[,] modules, bool[,] isFunc, byte[] codewords)
        {
            int size = modules.GetLength(0);
            int bitIndex = 0;
            int totalBits = codewords.Length * 8;

            for (int right = size - 1; right >= 1; right -= 2)
            {
                if (right == 6) right = 5;
                for (int vert = 0; vert < size; vert++)
                {
                    for (int j = 0; j < 2; j++)
                    {
                        int col = right - j;
                        bool upward = ((right + 1) & 2) == 0;
                        int row = upward ? size - 1 - vert : vert;
                        if (!isFunc[row, col])
                        {
                            bool dark = false;
                            if (bitIndex < totalBits)
                                dark = ((codewords[bitIndex >> 3] >> (7 - (bitIndex & 7))) & 1) != 0;
                            modules[row, col] = dark;
                            bitIndex++;
                        }
                    }
                }
            }
        }

        private static void ApplyMask(bool[,] modules, bool[,] isFunc, int mask)
        {
            int size = modules.GetLength(0);
            for (int r = 0; r < size; r++)
            {
                for (int c = 0; c < size; c++)
                {
                    if (isFunc[r, c]) continue;
                    bool invert = false;
                    switch (mask)
                    {
                        case 0: invert = (r + c) % 2 == 0; break;
                        case 1: invert = r % 2 == 0; break;
                        case 2: invert = c % 3 == 0; break;
                        case 3: invert = (r + c) % 3 == 0; break;
                        case 4: invert = (r / 2 + c / 3) % 2 == 0; break;
                        case 5: invert = (r * c) % 2 + (r * c) % 3 == 0; break;
                        case 6: invert = ((r * c) % 2 + (r * c) % 3) % 2 == 0; break;
                        case 7: invert = ((r + c) % 2 + (r * c) % 3) % 2 == 0; break;
                    }
                    if (invert) modules[r, c] = !modules[r, c];
                }
            }
        }

        private static void DrawFormatBits(bool[,] modules, int mask)
        {
            // ECC Level L = 01
            int data = (0x1 << 3) | mask;
            int rem = data;
            for (int i = 0; i < 10; i++)
                rem = (rem << 1) ^ ((rem >> 9) * 0x537);
            int bits = ((data << 10) | rem) ^ 0x5412;

            int size = modules.GetLength(0);

            // First copy (top-left)
            for (int i = 0; i <= 5; i++) modules[8, i] = ((bits >> i) & 1) != 0;
            modules[8, 7] = ((bits >> 6) & 1) != 0;
            modules[8, 8] = ((bits >> 7) & 1) != 0;
            modules[7, 8] = ((bits >> 8) & 1) != 0;
            for (int i = 9; i < 15; i++) modules[14 - i, 8] = ((bits >> i) & 1) != 0;

            // Second copy (bottom-left and top-right)
            for (int i = 0; i < 8; i++) modules[size - 1 - i, 8] = ((bits >> i) & 1) != 0;
            for (int i = 8; i < 15; i++) modules[8, size - 15 + i] = ((bits >> i) & 1) != 0;
            modules[size - 8, 8] = true;
        }

        private static int ComputePenalty(bool[,] m)
        {
            int n = m.GetLength(0);
            int penalty = 0;

            // Rule 1: adjacent runs
            for (int r = 0; r < n; r++)
            {
                int run = 1;
                for (int c = 1; c < n; c++)
                {
                    if (m[r, c] == m[r, c - 1]) { run++; if (run == 5) penalty += 3; else if (run > 5) penalty++; }
                    else run = 1;
                }
            }
            for (int c = 0; c < n; c++)
            {
                int run = 1;
                for (int r = 1; r < n; r++)
                {
                    if (m[r, c] == m[r - 1, c]) { run++; if (run == 5) penalty += 3; else if (run > 5) penalty++; }
                    else run = 1;
                }
            }

            // Rule 2: 2x2 blocks
            for (int r = 0; r < n - 1; r++)
                for (int c = 0; c < n - 1; c++)
                    if (m[r, c] == m[r, c + 1] && m[r, c] == m[r + 1, c] && m[r, c] == m[r + 1, c + 1])
                        penalty += 3;

            // Rule 4: dark ratio balance
            int dark = 0;
            for (int r = 0; r < n; r++)
                for (int c = 0; c < n; c++)
                    if (m[r, c]) dark++;
            int total = n * n;
            int k = Math.Abs(dark * 20 - total * 10) / total;
            penalty += k * 10;

            return penalty;
        }
    }
}
