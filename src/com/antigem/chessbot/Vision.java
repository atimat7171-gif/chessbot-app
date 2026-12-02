package com.antigem.chessbot;

/** Board localisation and piece recognition (port of the Python prototype). */
public final class Vision {
    public static final String PIECES = "PNBRQKpnbrqk";
    public static final int CELL = 40;

    public static final class Rect {
        public final int x, y, s;
        public Rect(int x, int y, int s) { this.x = x; this.y = y; this.s = s; }
        public String toString() { return "(" + x + "," + y + "," + s + ")"; }
    }

    public static final class Feat {
        public final float[][] v = new float[64][];
        public final float[] energy = new float[64];
    }

    private Vision() {}

    // ---------------------------------------------------------- greyscale

    public static int[] toGray(int[] argb, int n) {
        int[] g = new int[n];
        for (int i = 0; i < n; i++) {
            int p = argb[i];
            int r = (p >> 16) & 255, gg = (p >> 8) & 255, b = p & 255;
            g[i] = (r * 77 + gg * 150 + b * 29) >> 8;
        }
        return g;
    }

    private static int percentile(int[] hist, int n, double q) {
        long target = (long) (q * n);
        long c = 0;
        for (int v = 0; v < 256; v++) {
            c += hist[v];
            if (c >= target) return v;
        }
        return 255;
    }

    private static boolean stripeOk(int[] g, int off, int stride, int len) {
        if (len < 32) return false;
        int[] hist = new int[256];
        for (int i = 0; i < len; i++) hist[g[off + i * stride]]++;
        int lo = percentile(hist, len, 0.05);
        int hi = percentile(hist, len, 0.95);
        if (hi - lo < 60) return false;
        int t = (lo + hi) / 2;
        int tr = 0, prev = -1;
        for (int i = 0; i < len; i++) {
            int b = g[off + i * stride] > t ? 1 : 0;
            if (prev >= 0 && b != prev) tr++;
            prev = b;
        }
        return tr >= 6;
    }

    private static int[] longestRun(boolean[] flags, int step, int maxGap) {
        int bs = -1, be = -1, s = -1, last = -1;
        for (int i = 0; i < flags.length; i++) {
            if (!flags[i]) continue;
            if (s < 0) s = i;
            else if ((i - last) * step > maxGap) {
                if (last - s > be - bs) { bs = s; be = last; }
                s = i;
            }
            last = i;
        }
        if (s >= 0 && last - s > be - bs) { bs = s; be = last; }
        if (bs < 0) return new int[]{0, 0};
        return new int[]{bs * step, be * step};
    }

    public static Rect findBoard(int[] argb, int W, int H) {
        int[] g = toGray(argb, W * H);
        int step = 2;
        int n = (H + step - 1) / step;
        boolean[] rows = new boolean[n];
        for (int i = 0; i < n; i++) {
            int y = i * step;
            rows[i] = stripeOk(g, y * W, 1, W);
        }
        int[] run = longestRun(rows, step, 40);
        int y0 = run[0], y1 = run[1];
        if (y1 - y0 < 0.5 * W) return null;

        boolean[] cols = new boolean[W];
        for (int x = 0; x < W; x++) cols[x] = stripeOk(g, y0 * W + x, W, y1 - y0);
        run = longestRun(cols, 1, 20);
        int x0 = run[0], x1 = run[1];
        if (x1 - x0 < 0.5 * W) return null;

        int bw = x1 - x0, bh = y1 - y0;
        if (Math.abs(bw - bh) > 0.06 * Math.max(bw, bh)) return null;
        int size = (int) Math.round((bw + bh) / 2.0);
        x0 = (int) Math.round((x0 + x1 - size) / 2.0);
        y0 = (int) Math.round((y0 + y1 - size) / 2.0);
        return refine(g, W, H, x0, y0, size);
    }

    private static double[] integral(int[] g, int W, int H) {
        double[] ii = new double[(W + 1) * (H + 1)];
        for (int y = 0; y < H; y++) {
            double row = 0;
            for (int x = 0; x < W; x++) {
                row += g[y * W + x];
                ii[(y + 1) * (W + 1) + (x + 1)] = ii[y * (W + 1) + (x + 1)] + row;
            }
        }
        return ii;
    }

    private static double rectMean(double[] ii, int W, int x, int y, int w, int h) {
        int x1 = x + w, y1 = y + h;
        double s = ii[y1 * (W + 1) + x1] - ii[y * (W + 1) + x1]
                - ii[y1 * (W + 1) + x] + ii[y * (W + 1) + x];
        return s / (double) (w * h);
    }

    private static double checker(double[] ii, int W, int x0, int y0, int size) {
        double c = size / 8.0;
        int w = Math.max(2, (int) (c * 0.6));
        double[] vals = new double[64];
        for (int r = 0; r < 8; r++) {
            for (int col = 0; col < 8; col++) {
                int x = (int) (x0 + col * c + c * 0.2);
                int y = (int) (y0 + r * c + c * 0.2);
                vals[r * 8 + col] = rectMean(ii, W, x, y, w, w);
            }
        }
        double a = 0, b = 0, sum = 0;
        int na = 0, nb = 0;
        for (int i = 0; i < 64; i++) {
            sum += vals[i];
            if (((i / 8 + i % 8) & 1) == 0) { a += vals[i]; na++; }
            else { b += vals[i]; nb++; }
        }
        double mean = sum / 64.0;
        double var = 0;
        for (int i = 0; i < 64; i++) var += (vals[i] - mean) * (vals[i] - mean);
        double sd = Math.sqrt(var / 64.0) + 1e-6;
        return Math.abs(a / na - b / nb) / sd;
    }

    private static Rect refine(int[] g, int W, int H, int bx, int by, int bs) {
        double[] ii = integral(g, W, H);
        int x = bx, y = by, s = bs;
        double best = checker(ii, W, x, y, s);
        for (int pass = 0; pass < 2; pass++) {
            for (int d = -10; d <= 10; d++) {
                int nx = Math.max(0, Math.min(x + d, W - s - 1));
                double sc = checker(ii, W, nx, y, s);
                if (sc > best) { best = sc; x = nx; }
            }
            for (int d = -10; d <= 10; d++) {
                int ny = Math.max(0, Math.min(y + d, H - s - 1));
                double sc = checker(ii, W, x, ny, s);
                if (sc > best) { best = sc; y = ny; }
            }
            for (int d = -5; d <= 5; d++) {
                int ns = Math.max(80, Math.min(s + d, Math.min(W, H) - 1));
                int nx = Math.max(0, Math.min(x, W - ns - 1));
                int ny = Math.max(0, Math.min(y, H - ns - 1));
                double sc = checker(ii, W, nx, ny, ns);
                if (sc > best) { best = sc; x = nx; y = ny; s = ns; }
            }
        }
        return new Rect(x, y, s);
    }

    // ------------------------------------------------------------ features

    private static float bilinear(int[] g, int W, int H, float x, float y) {
        int x0 = (int) Math.floor(x), y0 = (int) Math.floor(y);
        int x1 = Math.min(x0 + 1, W - 1), y1 = Math.min(y0 + 1, H - 1);
        x0 = Math.max(0, Math.min(x0, W - 1));
        y0 = Math.max(0, Math.min(y0, H - 1));
        float fx = x - x0, fy = y - y0;
        float a = g[y0 * W + x0], b = g[y0 * W + x1];
        float c = g[y1 * W + x0], d = g[y1 * W + x1];
        return a * (1 - fx) * (1 - fy) + b * fx * (1 - fy)
                + c * (1 - fx) * fy + d * fx * fy;
    }

    public static Feat features(int[] argb, int W, int H, Rect r) {
        int[] g = toGray(argb, W * H);
        Feat f = new Feat();
        double c = r.s / 8.0;
        for (int row = 0; row < 8; row++) {
            for (int col = 0; col < 8; col++) {
                float x0 = (float) (r.x + col * c + c * 0.16);
                float y0 = (float) (r.y + row * c + c * 0.16);
                float x1 = (float) (r.x + (col + 1) * c - c * 0.16);
                float y1 = (float) (r.y + (row + 1) * c - c * 0.16);
                float[] cell = new float[CELL * CELL];
                for (int yy = 0; yy < CELL; yy++) {
                    float sy = y0 + (yy + 0.5f) * (y1 - y0) / CELL;
                    for (int xx = 0; xx < CELL; xx++) {
                        float sx = x0 + (xx + 0.5f) * (x1 - x0) / CELL;
                        cell[yy * CELL + xx] = bilinear(g, W, H, sx, sy);
                    }
                }
                float[] mag = new float[CELL * CELL];
                double sum = 0;
                for (int yy = 0; yy < CELL; yy++) {
                    for (int xx = 0; xx < CELL; xx++) {
                        int xm = Math.max(0, xx - 1), xp = Math.min(CELL - 1, xx + 1);
                        int ym = Math.max(0, yy - 1), yp = Math.min(CELL - 1, yy + 1);
                        float gx = (cell[yy * CELL + xp] - cell[yy * CELL + xm]) / 2f;
                        float gy = (cell[yp * CELL + xx] - cell[ym * CELL + xx]) / 2f;
                        float m = (float) Math.hypot(gx, gy);
                        mag[yy * CELL + xx] = m;
                        sum += m;
                    }
                }
                float mean = (float) (sum / (CELL * CELL));
                f.energy[row * 8 + col] = mean;
                double norm = 0;
                for (int i = 0; i < mag.length; i++) {
                    mag[i] -= mean;
                    norm += mag[i] * mag[i];
                }
                norm = Math.sqrt(norm);
                if (norm > 1e-6) {
                    for (int i = 0; i < mag.length; i++) mag[i] /= norm;
                }
                f.v[row * 8 + col] = mag;
            }
        }
        return f;
    }

    public static float otsu(float[] values) {
        float[] v = values.clone();
        java.util.Arrays.sort(v);
        float total = 0;
        for (float x : v) total += x;
        float bestVar = -1, bestT = v[0];
        float sumLow = 0;
        for (int i = 0; i < v.length - 1; i++) {
            sumLow += v[i];
            float w0 = (i + 1f) / v.length;
            float w1 = 1f - w0;
            float m0 = sumLow / (i + 1);
            float m1 = (total - sumLow) / (v.length - i - 1);
            float var = w0 * w1 * (m0 - m1) * (m0 - m1);
            if (var > bestVar) { bestVar = var; bestT = (v[i] + v[i + 1]) / 2f; }
        }
        return bestT;
    }

    /**
     * Counts occupied squares whose best template match is weak. A position
     * recognised with the wrong board theme produces many weak matches, which
     * is a reliable signal to stop instead of tapping random squares.
     */
    public static int weakCells(Feat f, float[][] templates) {
        float thr = otsu(f.energy);
        int weak = 0;
        for (int i = 0; i < 64; i++) {
            if (f.energy[i] <= thr) continue;
            float best = -2;
            for (int t = 0; t < templates.length; t++) {
                float sim = 0;
                float[] a = f.v[i], b = templates[t];
                for (int k = 0; k < a.length; k++) sim += a[k] * b[k];
                if (sim > best) best = sim;
            }
            if (best < 0.62f) weak++;
        }
        return weak;
    }

    public static char[][] classify(Feat f, float[][] templates) {
        float thr = otsu(f.energy);
        char[][] board = new char[8][8];
        for (int i = 0; i < 64; i++) {
            int best = 0;
            float bestSim = -2;
            for (int t = 0; t < templates.length; t++) {
                float sim = 0;
                float[] a = f.v[i], b = templates[t];
                for (int k = 0; k < a.length; k++) sim += a[k] * b[k];
                if (sim > bestSim) { bestSim = sim; best = t; }
            }
            // A tinted (highlighted) piece still matches its template even when
            // its raw gradient energy is low, so accept either signal.
            if (f.energy[i] <= thr && bestSim < 0.62f) {
                board[i / 8][i % 8] = '.';
                continue;
            }
            board[i / 8][i % 8] = PIECES.charAt(best);
        }
        return board;
    }

    public static boolean sameBoard(char[][] a, char[][] b) {
        if (a == null || b == null) return false;
        for (int r = 0; r < 8; r++)
            for (int c = 0; c < 8; c++)
                if (a[r][c] != b[r][c]) return false;
        return true;
    }

    public static String toFen(char[][] b, boolean whiteToMove, boolean flip) {
        StringBuilder sb = new StringBuilder();
        for (int r = 0; r < 8; r++) {
            int empty = 0;
            for (int c = 0; c < 8; c++) {
                char ch = flip ? b[7 - r][7 - c] : b[r][c];
                if (ch == '.') { empty++; continue; }
                if (empty > 0) { sb.append(empty); empty = 0; }
                sb.append(ch);
            }
            if (empty > 0) sb.append(empty);
            if (r < 7) sb.append('/');
        }
        sb.append(whiteToMove ? " w - - 0 1" : " b - - 0 1");
        return sb.toString();
    }
}
