package dg.fractal;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FractalTest {
    @Test
    void draggingMovesTheViewInTheDirectionOfTheDrag() {
        Fractal fractal = new Fractal(500, 500);

        fractal.panPixels(100, 50);

        assertEquals(-1.0, fractal.centerReal, 1.0e-12);
        assertEquals(-0.5, fractal.centerImaginary, 1.0e-12);
    }

    @Test
    void zoomKeepsTheComplexCoordinateUnderThePointerFixed() {
        Fractal fractal = new Fractal(500, 500);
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
        Fractal fractal = new Fractal(500, 500);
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
    }
}