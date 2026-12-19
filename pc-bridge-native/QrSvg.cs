using System;
using System.Collections.Generic;
using System.Text;

namespace PartRadarBridge
{
    /// <summary>
    /// Minimal ISO/IEC 18004 QR Code (Byte mode, ECC Level L, Versions 1..6) SVG generator.
    /// Zero external dependencies, compatible with C# 5 / .NET Framework 4.x.
    /// </summary>
    internal static class QrSvg
    {
        private static readonly byte[] GfExp = new byte[512];
        private static readonly byte[] GfLog = new byte[256];

        private class VersionSpec
        {
            public int Size;
            public int DataBytes;
            public int EcPerBlock;
            public int Blocks;
            public int[] Align;
        }

        private static readonly VersionSpec[] Specs = new VersionSpec[]
        {
            null,
            new VersionSpec { Size = 21, DataBytes = 19, EcPerBlock = 7, Blocks = 1, Align = new int[0] },
            new VersionSpec { Size = 25, DataBytes = 34, EcPerBlock = 10, Blocks = 1, Align = new int[] { 6, 18 } },
            new VersionSpec { Size = 29, DataBytes = 55, EcPerBlock = 15, Blocks = 1, Align = new int[] { 6, 22 } },
            new VersionSpec { Size = 33, DataBytes = 80, EcPerBlock = 20, Blocks = 1, Align = new int[] { 6, 26 } },
            new VersionSpec { Size = 37, DataBytes = 108, EcPerBlock = 26, Blocks = 1, Align = new int[] { 6, 30 } },
            new VersionSpec { Size = 41, DataBytes = 136, EcPerBlock = 18, Blocks = 2, Align = new int[] { 6, 34 } },
        };

        private static readonly int[] FormatBitsL = new int[]
        {
            0x77c4, 0x72f3, 0x7daa, 0x789d,
            0x662f, 0x6318, 0x6c41, 0x6976,
        };

        static QrSvg()
        {
            int x = 1;
            for (int i = 0; i < 255; i++)
            {
                GfExp[i] = (byte)x;
                GfLog[x] = (byte)i;
                x <<= 1;
                if ((x & 0x100) != 0) x ^= 0x11d;
            }
            for (int i = 255; i < 512; i++) GfExp[i] = GfExp[i - 255];
        }

        private static byte GfMul(byte a, byte b)
        {
            if (a == 0 || b == 0) return 0;
            return GfExp[GfLog[a] + GfLog[b]];
        }

        private static byte[] RsGeneratorPoly(int degree)
        {
            byte[] poly = new byte[] { 1 };
            for (int i = 0; i < degree; i++)
            {
                byte[] next = new byte[poly.Length + 1];
                byte root = GfExp[i];
                for (int j = 0; j < poly.Length; j++)
                {
                    next[j] ^= poly[j];
                    next[j + 1] ^= GfMul(poly[j], root);
                }
                poly = next;
            }
            return poly;
        }

        private static byte[] RsComputeEc(byte[] data, int ecLen)
        {
            byte[] gen = RsGeneratorPoly(ecLen);
            byte[] rem = new byte[ecLen];
            for (int d = 0; d < data.Length; d++)
            {
                byte factor = (byte)(data[d] ^ rem[0]);
                Array.Copy(rem, 1, rem, 0, ecLen - 1);
                rem[ecLen - 1] = 0;
                if (factor != 0)
                {
                    for (int i = 0; i < ecLen; i++)
                    {
                        rem[i] ^= GfMul(gen[i + 1], factor);
                    }
                }
            }
            return rem;
        }

        private static int ChooseVersion(int byteLen)
        {
            for (int v = 1; v < Specs.Length; v++)
            {
                if (byteLen <= Specs[v].DataBytes - 2) return v;
            }
            throw new ArgumentException("QR payload too long: " + byteLen);
        }

        private static byte[] BuildCodewords(byte[] bytes, int version)
        {
            VersionSpec spec = Specs[version];
            List<int> bits = new List<int>();
            Action<int, int> pushBits = (val, len) =>
            {
                for (int i = len - 1; i >= 0; i--) bits.Add((val >> i) & 1);
            };

            pushBits(4, 4); // Byte mode 0100
            pushBits(bytes.Length, 8);
            for (int i = 0; i < bytes.Length; i++) pushBits(bytes[i], 8);

            int maxBits = spec.DataBytes * 8;
            int termLen = Math.Min(4, maxBits - bits.Count);
            pushBits(0, termLen);
            while (bits.Count % 8 != 0) bits.Add(0);

            List<byte> data = new List<byte>();
            for (int i = 0; i < bits.Count; i += 8)
            {
                int b = 0;
                for (int j = 0; j < 8; j++) b = (b << 1) | bits[i + j];
                data.Add((byte)b);
            }

            byte[] pads = new byte[] { 0xec, 0x11 };
            int padIdx = 0;
            while (data.Count < spec.DataBytes)
            {
                data.Add(pads[padIdx % 2]);
                padIdx++;
            }

            int blockDataLen = spec.DataBytes / spec.Blocks;
            byte[][] dataBlocks = new byte[spec.Blocks][];
            byte[][] ecBlocks = new byte[spec.Blocks][];
            for (int b = 0; b < spec.Blocks; b++)
            {
                byte[] slice = new byte[blockDataLen];
                data.CopyTo(b * blockDataLen, slice, 0, blockDataLen);
                dataBlocks[b] = slice;
                ecBlocks[b] = RsComputeEc(slice, spec.EcPerBlock);
            }

            List<byte> output = new List<byte>();
            for (int i = 0; i < blockDataLen; i++)
                for (int b = 0; b < spec.Blocks; b++)
                    output.Add(dataBlocks[b][i]);
            for (int i = 0; i < spec.EcPerBlock; i++)
                for (int b = 0; b < spec.Blocks; b++)
                    output.Add(ecBlocks[b][i]);

            return output.ToArray();
        }

        private static void CreateMatrix(int version, out byte[,] modules, out bool[,] isFunc)
        {
            VersionSpec spec = Specs[version];
            int n = spec.Size;
            modules = new byte[n, n];
            isFunc = new bool[n, n];

            byte[,] modRef = modules;
            bool[,] funcRef = isFunc;
            Action<int, int, bool> setFunc = (r, c, dark) =>
            {
                if (r < 0 || r >= n || c < 0 || c >= n) return;
                modRef[r, c] = (byte)(dark ? 1 : 0);
                funcRef[r, c] = true;
            };

            Action<int, int> drawFinder = (top, left) =>
            {
                for (int dr = -1; dr <= 7; dr++)
                {
                    for (int dc = -1; dc <= 7; dc++)
                    {
                        int r = top + dr;
                        int c = left + dc;
                        if (r < 0 || r >= n || c < 0 || c >= n) continue;
                        bool inBorder = dr == 0 || dr == 6 || dc == 0 || dc == 6;
                        bool inCenter = dr >= 2 && dr <= 4 && dc >= 2 && dc <= 4;
                        bool inSep = dr == -1 || dr == 7 || dc == -1 || dc == 7;
                        setFunc(r, c, !inSep && (inBorder || inCenter));
                    }
                }
            };

            drawFinder(0, 0);
            drawFinder(0, n - 7);
            drawFinder(n - 7, 0);

            for (int i = 8; i < n - 8; i++)
            {
                setFunc(6, i, i % 2 == 0);
                setFunc(i, 6, i % 2 == 0);
            }

            foreach (int r in spec.Align)
            {
                foreach (int c in spec.Align)
                {
                    if ((r == 6 && c == 6) || (r == 6 && c == n - 7) || (r == n - 7 && c == 6)) continue;
                    for (int dr = -2; dr <= 2; dr++)
                    {
                        for (int dc = -2; dc <= 2; dc++)
                        {
                            int dist = Math.Max(Math.Abs(dr), Math.Abs(dc));
                            setFunc(r + dr, c + dc, dist == 2 || dist == 0);
                        }
                    }
                }
            }

            for (int i = 0; i <= 8; i++)
            {
                if (i != 6)
                {
                    setFunc(8, i, false);
                    setFunc(i, 8, false);
                }
            }
            for (int i = 0; i < 8; i++)
            {
                setFunc(8, n - 1 - i, false);
                setFunc(n - 1 - i, 8, false);
            }
            setFunc(n - 8, 8, true);
        }

        private static void PlaceData(byte[,] modules, bool[,] isFunc, byte[] codewords)
        {
            int n = modules.GetLength(0);
            int totalBits = codewords.Length * 8;
            int bitIdx = 0;
            bool upward = true;

            for (int col = n - 1; col >= 1; col -= 2)
            {
                if (col == 6) col--;
                for (int step = 0; step < n; step++)
                {
                    int row = upward ? n - 1 - step : step;
                    for (int dc = 0; dc <= 1; dc++)
                    {
                        int c = col - dc;
                        if (isFunc[row, c]) continue;
                        byte bit = 0;
                        if (bitIdx < totalBits)
                        {
                            bit = (byte)((codewords[bitIdx >> 3] >> (7 - (bitIdx & 7))) & 1);
                            bitIdx++;
                        }
                        modules[row, c] = bit;
                    }
                }
                upward = !upward;
            }
        }

        private static byte[,] ApplyMask(byte[,] modules, bool[,] isFunc, int maskId)
        {
            int n = modules.GetLength(0);
            byte[,] masked = (byte[,])modules.Clone();
            for (int r = 0; r < n; r++)
            {
                for (int c = 0; c < n; c++)
                {
                    if (isFunc[r, c]) continue;
                    bool invert = false;
                    switch (maskId)
                    {
                        case 0: invert = (r + c) % 2 == 0; break;
                        case 1: invert = r % 2 == 0; break;
                        case 2: invert = c % 3 == 0; break;
                        case 3: invert = (r + c) % 3 == 0; break;
                        case 4: invert = ((r / 2) + (c / 3)) % 2 == 0; break;
                        case 5: invert = ((r * c) % 2 + (r * c) % 3) == 0; break;
                        case 6: invert = (((r * c) % 2 + (r * c) % 3) % 2) == 0; break;
                        case 7: invert = (((r + c) % 2 + (r * c) % 3) % 2) == 0; break;
                    }
                    if (invert) masked[r, c] ^= 1;
                }
            }

            int fmt = FormatBitsL[maskId];
            int[,] coords1 = new int[,]
            {
                {8,0},{8,1},{8,2},{8,3},{8,4},{8,5},{8,7},{8,8},
                {7,8},{5,8},{4,8},{3,8},{2,8},{1,8},{0,8}
            };
            for (int i = 0; i < 15; i++)
            {
                byte bit = (byte)((fmt >> (14 - i)) & 1);
                masked[coords1[i, 0], coords1[i, 1]] = bit;
            }
            for (int i = 0; i < 7; i++)
            {
                masked[n - 1 - i, 8] = (byte)((fmt >> (14 - i)) & 1);
            }
            for (int i = 0; i < 8; i++)
            {
                masked[8, n - 8 + i] = (byte)((fmt >> (7 - i)) & 1);
            }
            return masked;
        }

        private static int Penalty(byte[,] grid)
        {
            int n = grid.GetLength(0);
            int score = 0;
            for (int r = 0; r < n; r++)
            {
                int run = 1;
                for (int c = 1; c < n; c++)
                {
                    if (grid[r, c] == grid[r, c - 1]) run++;
                    else { if (run >= 5) score += 3 + (run - 5); run = 1; }
                }
                if (run >= 5) score += 3 + (run - 5);
            }
            for (int c = 0; c < n; c++)
            {
                int run = 1;
                for (int r = 1; r < n; r++)
                {
                    if (grid[r, c] == grid[r - 1, c]) run++;
                    else { if (run >= 5) score += 3 + (run - 5); run = 1; }
                }
                if (run >= 5) score += 3 + (run - 5);
            }
            for (int r = 0; r < n - 1; r++)
            {
                for (int c = 0; c < n - 1; c++)
                {
                    byte v = grid[r, c];
                    if (v == grid[r, c + 1] && v == grid[r + 1, c] && v == grid[r + 1, c + 1]) score += 3;
                }
            }
            int dark = 0;
            for (int r = 0; r < n; r++)
                for (int c = 0; c < n; c++)
                    if (grid[r, c] != 0) dark++;
            int pct = (dark * 100) / (n * n);
            score += (Math.Abs(pct - 50) / 5) * 10;
            return score;
        }

        public static string GenerateSvg(string text, int pixelSize)
        {
            byte[] bytes = Encoding.UTF8.GetBytes(text ?? "");
            int version = ChooseVersion(bytes.Length);
            byte[] codewords = BuildCodewords(bytes, version);
            byte[,] modules;
            bool[,] isFunc;
            CreateMatrix(version, out modules, out isFunc);
            PlaceData(modules, isFunc, codewords);

            byte[,] best = null;
            int bestScore = int.MaxValue;
            for (int m = 0; m < 8; m++)
            {
                byte[,] cand = ApplyMask(modules, isFunc, m);
                int sc = Penalty(cand);
                if (sc < bestScore) { bestScore = sc; best = cand; }
            }

            int n = best.GetLength(0);
            int quiet = 4;
            int total = n + quiet * 2;
            StringBuilder sb = new StringBuilder();
            sb.Append("<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 ");
            sb.Append(total).Append(" ").Append(total);
            sb.Append("\" width=\"").Append(pixelSize).Append("\" height=\"").Append(pixelSize);
            sb.Append("\" shape-rendering=\"crispEdges\"><rect width=\"100%\" height=\"100%\" fill=\"#ffffff\"/><path d=\"");
            for (int r = 0; r < n; r++)
            {
                for (int c = 0; c < n; c++)
                {
                    if (best[r, c] != 0)
                    {
                        sb.Append("M").Append(c + quiet).Append(",").Append(r + quiet).Append("h1v1h-1z");
                    }
                }
            }
            sb.Append("\" fill=\"#0f172a\"/></svg>");
            return sb.ToString();
        }
    }
}
