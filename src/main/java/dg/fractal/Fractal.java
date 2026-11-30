package dg.fractal;

public class Fractal {
    final int width;
    final int height;
    final int cx;
    final int cy;
    final int[] buffer;
    double zoom = 100;

    private static final int    MAX_ITER   = 1000;
    private static final double BAILOUT    = 256.0;
    private static final double BAILOUT_SQ = BAILOUT * BAILOUT;
    private static final double LOG_2      = Math.log(2);
    private static final double LOG_BAILOUT = Math.log(BAILOUT);

    // Number of iterations per full palette cycle. Lower = more bands.
    private static final double COLOR_SCALE = 8.0;

    private static final int[] PALETTE = buildPalette(1024);

    public Fractal(int width, int height) {
        this.width  = width;
        this.height = height;
        this.buffer = new int[width * height];
        this.cx = width  / 2;
        this.cy = height / 2;
    }

    public int[] getPixelsBuffer() {
        for (int y = 0; y < height; y++) {
            double ci = (y - cy) / zoom;
            for (int x = 0; x < width; x++) {
                double cr = (x - cx) / zoom;

                double zr = 0, zi = 0;
                double zr2 = 0, zi2 = 0;
                int iter = 0;

                while (iter < MAX_ITER && zr2 + zi2 <= BAILOUT_SQ) {
                    zi  = 2 * zr * zi + ci;
                    zr  = zr2 - zi2 + cr;
                    zr2 = zr * zr;
                    zi2 = zi * zi;
                    iter++;
                }

                int pixel;
                if (iter == MAX_ITER) {
                    pixel = 0xFF000000;   // inside the set
                } else {
                    double logZn = Math.log(zr2 + zi2) / 2.0; // = log|z_n|
                    double nu    = Math.log(logZn / LOG_BAILOUT) / LOG_2;
                    double mu    = iter + 1 - nu;

                    int idx = (int)(mu * COLOR_SCALE) % PALETTE.length;
                    if (idx < 0) idx += PALETTE.length;
                    pixel = PALETTE[idx];
                }
                buffer[y * width + x] = pixel;
            }
        }
        return buffer;
    }

    private static int[] buildPalette(int size) {
        int[] p = new int[size];
        for (int i = 0; i < size; i++) {
            double h = 360.0 * i / size;
            p[i] = hsvToArgb(h, 1.0, 1.0);   // full hue wheel
        }
        return p;
    }

    /** Fully saturated HSV → non-premultiplied ARGB int. */
    private static int hsvToArgb(double h, double s, double v) {
        double c  = v * s;
        double hh = h / 60.0;
        double xx = c * (1 - Math.abs(hh % 2 - 1));
        double r1, g1, b1;
        if      (hh < 1) { r1 = c;  g1 = xx; b1 = 0;  }
        else if (hh < 2) { r1 = xx; g1 = c;  b1 = 0;  }
        else if (hh < 3) { r1 = 0;  g1 = c;  b1 = xx; }
        else if (hh < 4) { r1 = 0;  g1 = xx; b1 = c;  }
        else if (hh < 5) { r1 = xx; g1 = 0;  b1 = c;  }
        else             { r1 = c;  g1 = 0;  b1 = xx; }
        double m = v - c;
        int r = (int)((r1 + m) * 255 + 0.5);
        int g = (int)((g1 + m) * 255 + 0.5);
        int b = (int)((b1 + m) * 255 + 0.5);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }
}