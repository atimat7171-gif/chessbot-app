import com.antigem.chessbot.Vision;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.*;

public class TestTpl {
    public static void main(String[] a) throws Exception {
        BufferedImage img = ImageIO.read(new File(a[0]));
        int W = img.getWidth(), H = img.getHeight();
        int[] argb = img.getRGB(0,0,W,H,null,0,W);
        Vision.Rect r = Vision.findBoard(argb, W, H);
        System.out.println("rect " + r);
        Vision.Feat f = Vision.features(argb, W, H, r);
        float[][] t = new float[12][];
        try (DataInputStream in = new DataInputStream(new FileInputStream(a[1]))) {
            System.out.printf("magic %08x%n", in.readInt());
            int n = in.readInt(), len = in.readInt();
            System.out.println("n " + n + " len " + len);
            for (int i = 0; i < n; i++) { t[i] = new float[len]; for (int k = 0; k < len; k++) t[i][k] = in.readFloat(); }
        }
        char[][] b = Vision.classify(f, t);
        for (int i = 0; i < 8; i++) System.out.println(new String(b[i]));
    }
}
