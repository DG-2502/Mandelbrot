package dg.fractal;

import java.util.ArrayDeque;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.IntStream;

public class Fractal implements AutoCloseable {
    int width;
    int height;
    int cx;
    int cy;
    double zoom = 100;
    double centerReal;
    double centerImaginary;

    private static final double MIN_ZOOM = 10.0;
    private static final double MAX_ZOOM = 1.0e12;

    private static final int MIN_FULL_ITER = 256;
    private static final int MAX_FULL_ITER = 5000;
    private static final int MIN_DRAFT_ITER = 100;
    private static final int MAX_DRAFT_ITER = 512;
    private static final int PROGRESSIVE_SCALE = 4;
    private static final double BAILOUT = 256.0;
    private static final double BAILOUT_SQ = BAILOUT * BAILOUT;
    private static final double LOG_2 = Math.log(2);
    private static final double INV_LOG_2 = 1.0 / LOG_2;
    private static final double LOG_BAILOUT = Math.log(BAILOUT);
    private static final double LOG_LOG_BAILOUT = Math.log(LOG_BAILOUT);
    private static final double ONE_QUARTER = 0.25;
    private static final double ONE_SIXTEENTH = 0.0625;

    // Number of iterations per full palette cycle. Lower = more bands.
    private static final double COLOR_SCALE = 8.0;

    private static final int[] PALETTE = buildPalette(1024);
    private final ArrayDeque<int[]> reusableBuffers = new ArrayDeque<>();
    private final ForkJoinPool renderPool = new ForkJoinPool(
            Math.max(1, Runtime.getRuntime().availableProcessors()));
    private boolean draft;
    private volatile boolean closed;

    static class RenderedFrame {
        final int width;
        final int height;
        final int[] pixels;
        final int maxIterations;
        private final Fractal owner;
        private final AtomicBoolean released = new AtomicBoolean();

        RenderedFrame(int width, int height, int[] pixels, int maxIterations, Fractal owner) {
            this.width = width;
            this.height = height;
            this.pixels = pixels;
            this.maxIterations = maxIterations;
            this.owner = owner;
        }

        void release() {
            if (released.compareAndSet(false, true)) {
                owner.recycleBuffer(pixels);
            }
        }
    }

    public Fractal(int width, int height) {
        this.width = width;
        this.height = height;
        this.cx = width / 2;
        this.cy = height / 2;
    }

    RenderedFrame render() {
        return renderAtScale(1);
    }

    RenderedFrame renderProgressive() {
        return renderAtScale(PROGRESSIVE_SCALE);
    }

    private RenderedFrame renderAtScale(int scale) {
        int currentWidth;
        int currentHeight;
        int currentCx;
        int currentCy;
        double currentZoom;
        double currentCenterReal;
        double currentCenterImaginary;
        int currentMaxIterations;
        synchronized (this) {
            currentWidth = width;
            currentHeight = height;
            currentCx = cx;
            currentCy = cy;
            currentZoom = zoom;
            currentCenterReal = centerReal;
            currentCenterImaginary = centerImaginary;
            currentMaxIterations = maxIterations(currentZoom, draft);
        }

        int[] buffer = acquireBuffer(currentWidth * currentHeight);
        if (closed) {
            recycleBuffer(buffer);
            throw new RejectedExecutionException("Fractal renderer is closed");
        }

        int tileRows = (currentHeight + scale - 1) / scale;
        int tileColumns = (currentWidth + scale - 1) / scale;
        try {
            renderPool.submit(() -> IntStream.range(0, tileRows).parallel().forEach(tileY -> {
                if (closed) {
                    throw new CancellationException("Fractal renderer is closed");
                }

                int startY = tileY * scale;
                int endY = Math.min(startY + scale, currentHeight);
                double sampleY = startY + (endY - startY - 1) / 2.0;
                double ci = currentCenterImaginary + (sampleY - currentCy) / currentZoom;
                for (int tileX = 0; tileX < tileColumns; tileX++) {
                    int startX = tileX * scale;
                    int endX = Math.min(startX + scale, currentWidth);
                    double sampleX = startX + (endX - startX - 1) / 2.0;
                    double cr = currentCenterReal + (sampleX - currentCx) / currentZoom;
                    int pixel = colorFor(cr, ci, currentMaxIterations);
                    for (int y = startY; y < endY; y++) {
                        int rowOffset = y * currentWidth;
                        for (int x = startX; x < endX; x++) {
                            buffer[rowOffset + x] = pixel;
                        }
                    }
                }
            })).join();
        } catch (RuntimeException exception) {
            recycleBuffer(buffer);
            throw exception;
        }
        return new RenderedFrame(currentWidth, currentHeight, buffer, currentMaxIterations, this);
    }

    private static int maxIterations(double zoom, boolean draft) {
        if (draft) {
            return Math.min(MAX_DRAFT_ITER, MIN_DRAFT_ITER + (int) (32 * Math.log10(zoom)));
        }
        return Math.min(MAX_FULL_ITER,
                MIN_FULL_ITER + (int) (600 * Math.log10(Math.max(1.0, zoom / 100.0))));
    }

    private static int colorFor(double cr, double ci, int maxIterations) {
        if (isProvablyInside(cr, ci)) {
            return 0xFF000000;
        }

        double zr = 0, zi = 0;
        double zr2 = 0, zi2 = 0;
        int iter = 0;

        while (iter < maxIterations && zr2 + zi2 <= BAILOUT_SQ) {
            zi = 2 * zr * zi + ci;
            zr = zr2 - zi2 + cr;
            zr2 = zr * zr;
            zi2 = zi * zi;
            iter++;
        }

        if (iter == maxIterations) {
            return 0xFF000000;   // inside the set
        }

        double logZn = Math.log(zr2 + zi2) / 2.0; // = log|z_n|
        double nu = (Math.log(logZn) - LOG_LOG_BAILOUT) * INV_LOG_2;
        double mu = iter + 1 - nu;

        int idx = (int) (mu * COLOR_SCALE) % PALETTE.length;
        if (idx < 0) idx += PALETTE.length;
        return PALETTE[idx];
    }

    public synchronized boolean resize(int width, int height) {
        if (width <= 0 || height <= 0 || (this.width == width && this.height == height)) {
            return false;
        }

        this.width = width;
        this.height = height;
        this.cx = width / 2;
        this.cy = height / 2;
        reusableBuffers.clear();
        return true;
    }

    public synchronized void setDraft(boolean draft) {
        this.draft = draft;
    }

    public synchronized boolean isDraft() {
        return draft;
    }

    private synchronized int[] acquireBuffer(int size) {
        int[] buffer = reusableBuffers.peekFirst();
        if (buffer != null && buffer.length == size) {
            return reusableBuffers.removeFirst();
        }
        return new int[size];
    }

    private synchronized void recycleBuffer(int[] buffer) {
        if (!closed && buffer.length == width * height && reusableBuffers.size() < 2) {
            reusableBuffers.addFirst(buffer);
        }
    }

    @Override
    public void close() {
        closed = true;
        renderPool.shutdownNow();
        synchronized (this) {
            reusableBuffers.clear();
        }
    }

    private static boolean isProvablyInside(double cr, double ci) {
        double xq = cr - 0.25;
        double q = xq * xq + ci * ci;
        if (q * (q + xq) <= ONE_QUARTER * ci * ci) {
            return true;
        }

        double xp = cr + 1.0;
        return xp * xp + ci * ci <= ONE_SIXTEENTH;
    }

    public synchronized void panPixels(double deltaX, double deltaY) {
        centerReal -= deltaX / zoom;
        centerImaginary -= deltaY / zoom;
    }

    public synchronized void zoomAt(double factor, double pixelX, double pixelY) {
        if (!(factor > 0)) {
            return;
        }

        double realAtPointer = centerReal + (pixelX - cx) / zoom;
        double imaginaryAtPointer = centerImaginary + (pixelY - cy) / zoom;
        double newZoom = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, zoom * factor));

        centerReal = realAtPointer - (pixelX - cx) / newZoom;
        centerImaginary = imaginaryAtPointer - (pixelY - cy) / newZoom;
        zoom = newZoom;
    }

    private static int[] buildPalette(int size) {
        int[] p = new int[size];
        for (int i = 0; i < size; i++) {
            double h = 360.0 * i / size;
            p[i] = hsvToArgb(h, 1.0, 1.0);   // full hue wheel
        }
        return p;
    }

    /**
     * Fully saturated HSV → non-premultiplied ARGB int.
     */
    private static int hsvToArgb(double h, double s, double v) {
        double c = v * s;
        double hh = h / 60.0;
        double xx = c * (1 - Math.abs(hh % 2 - 1));
        double r1, g1, b1;
        if (hh < 1) {
            r1 = c;
            g1 = xx;
            b1 = 0;
        } else if (hh < 2) {
            r1 = xx;
            g1 = c;
            b1 = 0;
        } else if (hh < 3) {
            r1 = 0;
            g1 = c;
            b1 = xx;
        } else if (hh < 4) {
            r1 = 0;
            g1 = xx;
            b1 = c;
        } else if (hh < 5) {
            r1 = xx;
            g1 = 0;
            b1 = c;
        } else {
            r1 = c;
            g1 = 0;
            b1 = xx;
        }
        double m = v - c;
        int r = (int) ((r1 + m) * 255 + 0.5);
        int g = (int) ((g1 + m) * 255 + 0.5);
        int b = (int) ((b1 + m) * 255 + 0.5);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }
}