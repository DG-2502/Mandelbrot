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
    double cx;
    double cy;
    double zoom = 100;
    double centerReal;
    double centerImaginary;

    private static final double MIN_ZOOM = 10.0;
    private static final double MAX_ZOOM = 1.0e12;

    static final int MIN_FULL_ITER = 512;
    private static final int MAX_FULL_ITER = 5000;
    private static final int MIN_DRAFT_ITER = 100;
    static final int MAX_DRAFT_ITER = 512;
    private static final double COLOR_SCALE = 8.0;
    private static final double BAILOUT = 256.0;
    private static final double BAILOUT_SQ = BAILOUT * BAILOUT;
    private static final double LOG_2 = Math.log(2);
    private static final double INV_LOG_2 = 1.0 / LOG_2;
    private static final double LOG_BAILOUT = Math.log(BAILOUT);
    private static final double LOG_LOG_BAILOUT = Math.log(LOG_BAILOUT);
    private static final double ONE_QUARTER = 0.25;
    private static final double ONE_SIXTEENTH = 0.0625;

    private static final int[] PALETTE = buildPalette(1024);
    private final ArrayDeque<int[]> reusableBuffers = new ArrayDeque<>();
    private final ArrayDeque<float[]> reusableValueBuffers = new ArrayDeque<>();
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
        this.cx = (width - 1) / 2.0;
        this.cy = (height - 1) / 2.0;
    }

    RenderedFrame render() {
        return render(isDraft());
    }

    RenderedFrame render(boolean draftSnapshot) {
        return renderAtScale(1, draftSnapshot);
    }

    RenderedFrame renderSuperSampled(int factor, boolean draftSnapshot) {
        if (factor <= 1) {
            return render(draftSnapshot);
        }

        int currentWidth;
        int currentHeight;
        double currentCx;
        double currentCy;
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
            currentMaxIterations = maxIterations(currentZoom, draftSnapshot);
        }

        int[] buffer = acquireBuffer(currentWidth * currentHeight);
        if (closed) {
            recycleBuffer(buffer);
            throw new RejectedExecutionException("Fractal renderer is closed");
        }

        long sampleCount = (long) factor * factor;
        double currentColorScale = colorScale(currentMaxIterations);
        try {
            renderPool.submit(() -> IntStream.range(0, currentHeight).parallel().forEach(y -> {
                if (closed) {
                    throw new CancellationException("Fractal renderer is closed");
                }

                PeriodicityDetector periodicityDetector = new PeriodicityDetector();
                int rowOffset = y * currentWidth;
                for (int x = 0; x < currentWidth; x++) {
                    long red = 0;
                    long green = 0;
                    long blue = 0;
                    for (int sampleY = 0; sampleY < factor; sampleY++) {
                        double pixelY = y + (sampleY + 0.5) / factor - 0.5;
                        double ci = currentCenterImaginary + (pixelY - currentCy) / currentZoom;
                        for (int sampleX = 0; sampleX < factor; sampleX++) {
                            double pixelX = x + (sampleX + 0.5) / factor - 0.5;
                            double cr = currentCenterReal + (pixelX - currentCx) / currentZoom;
                            int color = colorizeValue(
                                    escapeValue(cr, ci, currentMaxIterations, periodicityDetector),
                                    currentColorScale);
                            red += (color >> 16) & 0xFF;
                            green += (color >> 8) & 0xFF;
                            blue += color & 0xFF;
                        }
                    }
                    buffer[rowOffset + x] = 0xFF000000
                            | ((int) ((red + sampleCount / 2) / sampleCount) << 16)
                            | ((int) ((green + sampleCount / 2) / sampleCount) << 8)
                            | (int) ((blue + sampleCount / 2) / sampleCount);
                }
            })).join();
        } catch (RuntimeException exception) {
            recycleBuffer(buffer);
            throw exception;
        }
        return new RenderedFrame(currentWidth, currentHeight, buffer, currentMaxIterations, this);
    }

    RenderedFrame renderProgressive() {
        return renderProgressive(isDraft());
    }

    RenderedFrame renderProgressive(boolean draftSnapshot) {
        return renderAtScale(progressiveScale(), draftSnapshot);
    }

    synchronized int progressiveScale() {
        return Math.max(2, Math.min(8, 2048 / Math.max(width, height)));
    }

    RenderedFrame renderAtScale(int scale, boolean draftSnapshot) {
        if (scale < 1) {
            throw new IllegalArgumentException("Scale must be positive");
        }

        int currentWidth;
        int currentHeight;
        double currentCx;
        double currentCy;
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
            currentMaxIterations = maxIterations(currentZoom, draftSnapshot);
        }

        int[] buffer = acquireBuffer(currentWidth * currentHeight);
        float[] values = acquireValueBuffer(buffer.length);
        if (closed) {
            recycleBuffer(buffer);
            recycleValueBuffer(values);
            throw new RejectedExecutionException("Fractal renderer is closed");
        }

        boolean symmetric = scale == 1 && currentCenterImaginary == 0.0;
        int tileRows = symmetric ? (currentHeight + 1) / 2 : (currentHeight + scale - 1) / scale;
        int tileColumns = (currentWidth + scale - 1) / scale;
        try {
            renderPool.submit(() -> IntStream.range(0, tileRows).parallel().forEach(tileY -> {
                if (closed) {
                    throw new CancellationException("Fractal renderer is closed");
                }

                PeriodicityDetector periodicityDetector = new PeriodicityDetector();
                int startY = tileY * scale;
                int endY = Math.min(startY + scale, currentHeight);
                double sampleY = startY + (endY - startY - 1) / 2.0;
                double ci = currentCenterImaginary + (sampleY - currentCy) / currentZoom;
                for (int tileX = 0; tileX < tileColumns; tileX++) {
                    int startX = tileX * scale;
                    int endX = Math.min(startX + scale, currentWidth);
                    double sampleX = startX + (endX - startX - 1) / 2.0;
                    double cr = currentCenterReal + (sampleX - currentCx) / currentZoom;
                    float value = escapeValue(cr, ci, currentMaxIterations, periodicityDetector);
                    for (int y = startY; y < endY; y++) {
                        int rowOffset = y * currentWidth;
                        int mirroredRowOffset = (currentHeight - 1 - y) * currentWidth;
                        for (int x = startX; x < endX; x++) {
                            values[rowOffset + x] = value;
                            if (symmetric && mirroredRowOffset != rowOffset) {
                                values[mirroredRowOffset + x] = value;
                            }
                        }
                    }
                }
            })).join();
            colorize(values, buffer, currentMaxIterations);
        } catch (RuntimeException exception) {
            recycleBuffer(buffer);
            recycleValueBuffer(values);
            throw exception;
        }
        recycleValueBuffer(values);
        return new RenderedFrame(currentWidth, currentHeight, buffer, currentMaxIterations, this);
    }

    private static void colorize(float[] values, int[] pixels, int maxIterations) {
        double scale = colorScale(maxIterations);
        for (int i = 0; i < values.length; i++) {
            pixels[i] = colorizeValue(values[i], scale);
        }
    }

    private static double colorScale(int maxIterations) {
        double iterationFactor = Math.max(1.0,
                Math.log10(maxIterations / 256.0) + 1.0);
        return COLOR_SCALE / iterationFactor;
    }

    private static int colorizeValue(float value, double scale) {
        if (value < 0.0f) {
            return 0xFF000000;
        }
        int index = (int) (value * scale) & (PALETTE.length - 1);
        return PALETTE[index];
    }

    private static int maxIterations(double zoom, boolean draft) {
        if (draft) {
            return Math.min(MAX_DRAFT_ITER, MIN_DRAFT_ITER + (int) (32 * Math.log10(zoom)));
        }
        return Math.min(MAX_FULL_ITER,
                MIN_FULL_ITER + (int) (600 * Math.log10(Math.max(1.0, zoom / 100.0))));
    }

    private static float escapeValue(double cr, double ci, int maxIterations,
                                     PeriodicityDetector periodicityDetector) {
        if (isProvablyInside(cr, ci)) {
            return -1.0f;
        }

        periodicityDetector.reset();
        double zr = 0, zi = 0;
        double zr2 = 0, zi2 = 0;
        int iter = 0;

        while (iter < maxIterations && zr2 + zi2 <= BAILOUT_SQ) {
            zi = 2 * zr * zi + ci;
            zr = zr2 - zi2 + cr;
            zr2 = zr * zr;
            zi2 = zi * zi;
            iter++;
            if (periodicityDetector.isPeriodic(zr, zi)) {
                return -1.0f;
            }
        }

        if (zr2 + zi2 <= BAILOUT_SQ) {
            return -1.0f;
        }

        double logZn = Math.log(zr2 + zi2) / 2.0; // = log|z_n|
        double nu = (Math.log(logZn) - LOG_LOG_BAILOUT) * INV_LOG_2;
        return (float) Math.max(0.0, iter + 1 - nu);
    }

    static final class PeriodicityDetector {
        private double checkpointReal;
        private double checkpointImaginary;
        private int checkpointInterval = 1;
        private int iterationsSinceCheckpoint;

        void reset() {
            checkpointReal = 0.0;
            checkpointImaginary = 0.0;
            checkpointInterval = 1;
            iterationsSinceCheckpoint = 0;
        }

        boolean isPeriodic(double real, double imaginary) {
            if (real == checkpointReal && imaginary == checkpointImaginary) {
                return true;
            }

            if (++iterationsSinceCheckpoint == checkpointInterval) {
                checkpointReal = real;
                checkpointImaginary = imaginary;
                checkpointInterval <<= 1;
                iterationsSinceCheckpoint = 0;
            }
            return false;
        }
    }

    public synchronized boolean resize(int width, int height) {
        if (width <= 0 || height <= 0 || (this.width == width && this.height == height)) {
            return false;
        }

        this.width = width;
        this.height = height;
        this.cx = (width - 1) / 2.0;
        this.cy = (height - 1) / 2.0;
        reusableBuffers.clear();
        reusableValueBuffers.clear();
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

    private synchronized float[] acquireValueBuffer(int size) {
        float[] buffer = reusableValueBuffers.peekFirst();
        if (buffer != null && buffer.length == size) {
            return reusableValueBuffers.removeFirst();
        }
        return new float[size];
    }

    private synchronized void recycleBuffer(int[] buffer) {
        if (!closed && buffer.length == width * height && reusableBuffers.size() < 2) {
            reusableBuffers.addFirst(buffer);
        }
    }

    private synchronized void recycleValueBuffer(float[] buffer) {
        if (!closed && buffer.length == width * height && reusableValueBuffers.size() < 2) {
            reusableValueBuffers.addFirst(buffer);
        }
    }

    @Override
    public void close() {
        closed = true;
        renderPool.shutdownNow();
        synchronized (this) {
            reusableBuffers.clear();
            reusableValueBuffers.clear();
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

    public synchronized void setView(double real, double imaginary, double zoom) {
        centerReal = real;
        centerImaginary = imaginary;
        this.zoom = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, zoom));
    }

    public synchronized String viewDescription() {
        return String.format(java.util.Locale.ROOT, "Center: %.12g %+.12gi | Zoom: %.6g",
                centerReal, centerImaginary, zoom);
    }

    private static int[] buildPalette(int size) {
        double[][] stops = {
                {0.00, 0.00, 0.00, 0.00},
                {0.15, 0.00, 0.06, 0.30},
                {0.32, 0.00, 0.35, 0.85},
                {0.48, 0.10, 0.85, 0.95},
                {0.60, 1.00, 1.00, 1.00},
                {0.72, 1.00, 0.90, 0.20},
                {0.85, 0.95, 0.30, 0.05},
                {0.95, 0.35, 0.00, 0.15},
                {1.00, 0.00, 0.00, 0.00}
        };
        int[] p = new int[size];
        for (int i = 0; i < size; i++) {
            double t = (double) i / size;
            int segment = 0;
            while (segment < stops.length - 2 && t > stops[segment + 1][0]) {
                segment++;
            }
            double start = stops[segment][0];
            double end = stops[segment + 1][0];
            double position = (t - start) / (end - start);
            position = position * position * (3.0 - 2.0 * position);
            int red = (int) ((stops[segment][1]
                    + position * (stops[segment + 1][1] - stops[segment][1])) * 255 + 0.5);
            int green = (int) ((stops[segment][2]
                    + position * (stops[segment + 1][2] - stops[segment][2])) * 255 + 0.5);
            int blue = (int) ((stops[segment][3]
                    + position * (stops[segment + 1][3] - stops[segment][3])) * 255 + 0.5);
            p[i] = 0xFF000000 | red << 16 | green << 8 | blue;
        }
        return p;
    }
}