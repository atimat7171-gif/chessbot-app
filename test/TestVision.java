import com.antigem.chessbot.Vision;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;

/** Desktop harness: compares Vision against the Python prototype. */
public class TestVision {

    static final String START[] = {"rnbqkbnr", "pppppppp", "........", "........",
            "........", "........", "PPPPPPPP", "RNBQKBNR"};

    public static void main(String[] args) throws Exception {
        BufferedImage img = ImageIO.read(new File(args[0]));
        int W = img.getWidth(), H = img.getHeight();
        int[] argb = img.getRGB(0, 0, W, H, null, 0, W);
        Vision.Rect r = Vision.findBoard(argb, W, H);
        System.out.println("image " + W + "x" + H + " rect " + r);
        Vision.Feat f = Vision.features(argb, W, H, r);

        BufferedImage s = ImageIO.read(new File(args[1]));
        int SW = s.getWidth(), SH = s.getHeight();
        int[] sargb = s.getRGB(0, 0, SW, SH, null, 0, SW);
        Vision.Rect sr = Vision.findBoard(sargb, SW, SH);
        System.out.println("start " + SW + "x" + SH + " rect " + sr);
        Vision.Feat sf = Vision.features(sargb, SW, SH, sr);

        float[][] t = templates(sf);
        char[][] b = Vision.classify(f, t);
        for (int i = 0; i < 8; i++) System.out.println(new String(b[i]));

        float thr = Vision.otsu(f.energy);
        System.out.printf("thr %.2f%n", thr);
        for (int i = 0; i < 64; i++) {
            if (i % 8 == 0) System.out.println();
            System.out.printf("%5.1f", f.energy[i]);
        }
        System.out.println();
        // best similarity per cell
        for (int i = 0; i < 64; i++) {
            if (i % 8 == 0) System.out.println();
            float best = -2;
            int bi = 0;
            for (int k = 0; k < t.length; k++) {
                float sim = 0;
                for (int j = 0; j < t[k].length; j++) sim += f.v[i][j] * t[k][j];
                if (sim > best) { best = sim; bi = k; }
            }
            System.out.printf("%5.2f%c", best, Vision.PIECES.charAt(bi));
        }
        System.out.println();
    }

    static float[][] templates(Vision.Feat f) {
        float[][] t = new float[12][];
        double[][] sum = new double[12][Vision.CELL * Vision.CELL];
        int[] n = new int[12];
        for (int r = 0; r < 8; r++) {
            for (int c = 0; c < 8; c++) {
                char ch = START[r].charAt(c);
                if (ch == '.') continue;
                int idx = Vision.PIECES.indexOf(ch);
                for (int k = 0; k < sum[idx].length; k++) sum[idx][k] += f.v[r * 8 + c][k];
                n[idx]++;
            }
        }
        for (int i = 0; i < 12; i++) {
            t[i] = new float[sum[i].length];
            for (int k = 0; k < t[i].length; k++) t[i][k] = (float) (sum[i][k] / n[i]);
        }
        return t;
    }
}
