import com.xsave.app.ColorQuantizer;
import com.xsave.app.GifEncoder;
import java.io.*;
import java.util.*;

public class GifTest {
    public static void main(String[] args) throws Exception {
        int w = 160, h = 120, n = 12;
        ArrayList<int[]> frames = new ArrayList<>();
        for (int f = 0; f < n; f++) {
            int[] px = new int[w * h];
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    int r = (x * 255 / (w - 1));
                    int g = (y * 255 / (h - 1));
                    int b = (f * 255 / Math.max(1, n - 1));
                    int cx = 20 + f * (w - 40) / Math.max(1, n - 1);
                    int cy = h / 2 + (int)(24 * Math.sin(f * 0.6));
                    int dx = x - cx, dy = y - cy;
                    if (dx * dx + dy * dy < 18 * 18) { r = 255; g = 255; b = 255; }
                    px[y * w + x] = 0xFF000000 | (r << 16) | (g << 8) | b;
                }
            }
            frames.add(px);
        }
        long t0 = System.currentTimeMillis();
        ColorQuantizer q = ColorQuantizer.fromFrames(frames);
        System.out.println("palette+lut ms=" + (System.currentTimeMillis() - t0));
        try (OutputStream os = new BufferedOutputStream(new FileOutputStream(args[0]))) {
            GifEncoder enc = new GifEncoder(os, w, h, q.palette(), 8);
            for (int[] frame : frames) enc.writeFrame(q.quantize(frame), 8);
            enc.finish();
        }
        System.out.println("wrote " + new File(args[0]).length() + " bytes");
    }
}
