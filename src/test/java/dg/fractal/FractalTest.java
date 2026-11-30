package dg.fractal;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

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
        assertEquals(40, fractal.cx);
        assertEquals(30, fractal.cy);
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
    void iterationLimitsAdaptToZoomAndDraftMode() {
        Fractal fractal = createFractal(2, 2);

        Fractal.RenderedFrame defaultFrame = fractal.render();
        assertEquals(256, defaultFrame.maxIterations);
        defaultFrame.release();

        fractal.setDraft(true);
        Fractal.RenderedFrame draftFrame = fractal.render();
        assertEquals(164, draftFrame.maxIterations);
        draftFrame.release();

        fractal.zoomAt(1.0e8, fractal.cx, fractal.cy);
        Fractal.RenderedFrame zoomedDraftFrame = fractal.render();
        assertEquals(420, zoomedDraftFrame.maxIterations);
        zoomedDraftFrame.release();

        fractal.setDraft(false);
        Fractal.RenderedFrame fullFrame = fractal.render();
        assertEquals(5000, fullFrame.maxIterations);
        fullFrame.release();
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