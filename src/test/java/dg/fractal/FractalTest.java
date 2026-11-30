package dg.fractal;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.RejectedExecutionException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FractalTest {
    private final List<Fractal> fractals = new ArrayList<>();

    private Fractal createFractal(int width, int height) {
        Fractal fractal = new Fractal(width, height);
        fractals.add(fractal);
        return fractal;
    }

    @AfterEach
    void closeRenderers() {
        fractals.forEach(Fractal::close);
    }

    @Test
    void draggingMovesTheViewInTheDirectionOfTheDrag() {
        Fractal fractal = createFractal(500, 500);

        fractal.panPixels(100, 50);

        assertEquals(-1.0, fractal.centerReal, 1.0e-12);
        assertEquals(-0.5, fractal.centerImaginary, 1.0e-12);
    }

    @Test
    void zoomKeepsTheComplexCoordinateUnderThePointerFixed() {
        Fractal fractal = createFractal(500, 500);
        double pixelX = 320;
        double pixelY = 180;
        double realAtPointer = fractal.centerReal + (pixelX - fractal.cx) / fractal.zoom;
        double imaginaryAtPointer = fractal.centerImaginary + (pixelY - fractal.cy) / fractal.zoom;

        fractal.zoomAt(2.0, pixelX, pixelY);

        assertEquals(200.0, fractal.zoom, 1.0e-12);
        assertEquals(realAtPointer,
                fractal.centerReal + (pixelX - fractal.cx) / fractal.zoom, 1.0e-12);
        assertEquals(imaginaryAtPointer,
                fractal.centerImaginary + (pixelY - fractal.cy) / fractal.zoom, 1.0e-12);
    }

    @Test
    void resizingViewportPreservesTheCurrentFractalView() {
        Fractal fractal = createFractal(500, 500);
        fractal.panPixels(75, -25);
        fractal.zoomAt(2.0, 320, 180);
        double centerReal = fractal.centerReal;
        double centerImaginary = fractal.centerImaginary;
        double zoom = fractal.zoom;

        fractal.resize(80, 60);

        assertEquals(80, fractal.width);
        assertEquals(60, fractal.height);
        assertEquals(39.5, fractal.cx);
        assertEquals(29.5, fractal.cy);
        assertEquals(centerReal, fractal.centerReal, 1.0e-12);
        assertEquals(centerImaginary, fractal.centerImaginary, 1.0e-12);
        assertEquals(zoom, fractal.zoom, 1.0e-12);

        Fractal.RenderedFrame frame = fractal.render();
        assertEquals(80, frame.width);
        assertEquals(60, frame.height);
        assertEquals(80 * 60, frame.pixels.length);
        frame.release();
    }

    @Test
    void cardioidAndPeriodTwoBulbPixelsAreRenderedAsInsideTheSet() {
        Fractal fractal = createFractal(300, 1);

        Fractal.RenderedFrame frame = fractal.render();

        assertEquals(0xFF000000, frame.pixels[170]);
        assertEquals(0xFF000000, frame.pixels[50]);
        assertNotEquals(0xFF000000, frame.pixels[250]);
        frame.release();
    }

    @Test
    void directColoringKeepsTheSameEscapeValueColorAcrossViewports() {
        Fractal small = createFractal(1, 1);
        Fractal larger = createFractal(3, 3);
        small.setView(0.3, 0.0, 100.0);
        larger.setView(0.3, 0.0, 100.0);

        Fractal.RenderedFrame smallFrame = small.render(false);
        Fractal.RenderedFrame largerFrame = larger.render(false);

        assertNotEquals(0xFF000000, smallFrame.pixels[0]);
        assertEquals(smallFrame.pixels[0], largerFrame.pixels[4]);
        smallFrame.release();
        largerFrame.release();
    }

    @Test
    void supersamplingBlendsColorsAcrossAFractalBoundary() {
        Fractal fractal = createFractal(1, 1);
        fractal.setView(0.3, 0.0, 10.0);

        Fractal.RenderedFrame singleSample = fractal.render(false);
        Fractal.RenderedFrame supersampled = fractal.renderSuperSampled(2, false);

        assertNotEquals(singleSample.pixels[0], supersampled.pixels[0]);
        assertEquals(1, supersampled.width);
        assertEquals(1, supersampled.height);
        singleSample.release();
        supersampled.release();
    }

    @Test
    void periodicityDetectorRecognizesARepeatedPeriodThreeOrbit() {
        Fractal.PeriodicityDetector detector = new Fractal.PeriodicityDetector();

        assertFalse(detector.isPeriodic(1.0, 0.0));
        assertFalse(detector.isPeriodic(2.0, 0.0));
        assertFalse(detector.isPeriodic(0.0, 0.0));
        assertFalse(detector.isPeriodic(1.0, 0.0));
        assertFalse(detector.isPeriodic(2.0, 0.0));
        assertTrue(detector.isPeriodic(0.0, 0.0));
    }

    @Test
    void iterationLimitsAdaptToZoomAndDraftMode() {
        Fractal fractal = createFractal(2, 2);

        Fractal.RenderedFrame defaultFrame = fractal.render();
        assertTrue(defaultFrame.maxIterations >= Fractal.MIN_FULL_ITER);
        defaultFrame.release();

        fractal.setDraft(true);
        Fractal.RenderedFrame draftFrame = fractal.render();
        assertTrue(draftFrame.maxIterations <= Fractal.MAX_DRAFT_ITER);
        assertTrue(draftFrame.maxIterations < defaultFrame.maxIterations);
        draftFrame.release();

        fractal.zoomAt(1.0e8, fractal.cx, fractal.cy);
        Fractal.RenderedFrame zoomedDraftFrame = fractal.render();
        assertTrue(zoomedDraftFrame.maxIterations > draftFrame.maxIterations);
        zoomedDraftFrame.release();

        fractal.setDraft(false);
        Fractal.RenderedFrame fullFrame = fractal.render();
        assertTrue(fullFrame.maxIterations >= zoomedDraftFrame.maxIterations);
        fullFrame.release();
    }

    @Test
    void renderUsesTheExplicitDraftSnapshot() {
        Fractal fractal = createFractal(2, 2);
        fractal.setDraft(true);

        Fractal.RenderedFrame fullFrame = fractal.render(false);
        assertTrue(fullFrame.maxIterations >= Fractal.MIN_FULL_ITER);
        fullFrame.release();

        Fractal.RenderedFrame draftFrame = fractal.renderProgressive(true);
        assertTrue(draftFrame.maxIterations <= Fractal.MAX_DRAFT_ITER);
        draftFrame.release();
    }

    @Test
    void centeredViewRendersSymmetricRowsIdentically() {
        Fractal fractal = createFractal(31, 24);

        Fractal.RenderedFrame frame = fractal.render(false);

        for (int y = 0; y < frame.height; y++) {
            int mirroredY = frame.height - 1 - y;
            for (int x = 0; x < frame.width; x++) {
                assertEquals(frame.pixels[y * frame.width + x],
                        frame.pixels[mirroredY * frame.width + x]);
            }
        }
        frame.release();
    }

    @Test
    void renderAfterCloseThrows() {
        Fractal fractal = createFractal(10, 10);
        fractal.close();

        assertThrows(RejectedExecutionException.class, fractal::render);
    }

    @Test
    void progressiveFramesAreUpscaledToTheViewportSize() {
        Fractal fractal = createFractal(9, 7);

        Fractal.RenderedFrame frame = fractal.renderProgressive();

        assertEquals(9, frame.width);
        assertEquals(7, frame.height);
        assertEquals(9 * 7, frame.pixels.length);
        for (int y = 0; y < 4; y++) {
            for (int x = 0; x < 4; x++) {
                assertEquals(frame.pixels[0], frame.pixels[y * frame.width + x]);
            }
        }
        frame.release();
    }

    @Test
    void refinementScalesCanRenderQuarterHalfAndFullResolutionFrames() {
        Fractal fractal = createFractal(16, 16);

        for (int scale : new int[]{4, 2}) {
            Fractal.RenderedFrame frame = fractal.renderAtScale(scale, false);
            assertEquals(16, frame.width);
            assertEquals(16, frame.height);
            assertEquals(16 * 16, frame.pixels.length);
            frame.release();
        }

        Fractal.RenderedFrame fullFrame = fractal.renderAtScale(1, false);
        assertEquals(16, fullFrame.width);
        assertEquals(16, fullFrame.height);
        assertEquals(16 * 16, fullFrame.pixels.length);
        fullFrame.release();
    }

    @Test
    void renderedBuffersAreReusedOnlyAfterTheirFrameIsReleased() {
        Fractal fractal = createFractal(2, 2);
        Fractal.RenderedFrame firstFrame = fractal.render();
        Fractal.RenderedFrame secondFrame = fractal.render();

        assertNotSame(firstFrame.pixels, secondFrame.pixels);
        firstFrame.release();
        Fractal.RenderedFrame thirdFrame = fractal.render();
        assertSame(firstFrame.pixels, thirdFrame.pixels);

        secondFrame.release();
        thirdFrame.release();
    }
}