package dg.fractal;

import javafx.application.Application;
import javafx.application.Platform;
import javafx.scene.Group;
import javafx.scene.Scene;
import javafx.scene.canvas.Canvas;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.PixelWriter;
import javafx.scene.input.MouseButton;
import javafx.stage.Stage;

import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

public class FractalApplication extends Application {
    private static final int WIDTH = 500;
    private static final int HEIGHT = 500;
    private static final long RENDER_DEBOUNCE_MILLIS = 30;

    private final ConcurrentLinkedQueue<Fractal.RenderedFrame> pendingFrames = new ConcurrentLinkedQueue<>();
    private final Object renderLock = new Object();
    private final RenderThrottle renderThrottle = new RenderThrottle(this::tryStartRender,
            RENDER_DEBOUNCE_MILLIS);
    private Canvas canvas;
    private Fractal fractal;
    private PixelWriter pixelWriter;
    private ExecutorService renderExecutor;
    private double lastMouseX;
    private double lastMouseY;
    private boolean renderInProgress;
    private boolean renderDue;
    private volatile boolean stopping;

    @Override
    public void start(Stage stage) {
        canvas = new Canvas(WIDTH, HEIGHT);
        pixelWriter = canvas.getGraphicsContext2D().getPixelWriter();
        fractal = new Fractal(WIDTH, HEIGHT);
        renderExecutor = Executors.newSingleThreadExecutor(task -> {
            Thread thread = new Thread(task, "fractal-renderer");
            thread.setDaemon(true);
            return thread;
        });

        canvas.setOnMousePressed(event -> {
            if (event.getButton() == MouseButton.PRIMARY) {
                lastMouseX = event.getX();
                lastMouseY = event.getY();
                fractal.setDraft(true);
                requestRender();
            }
        });
        canvas.setOnMouseDragged(event -> {
            if (event.isPrimaryButtonDown()) {
                double deltaX = event.getX() - lastMouseX;
                double deltaY = event.getY() - lastMouseY;
                lastMouseX = event.getX();
                lastMouseY = event.getY();
                fractal.panPixels(deltaX, deltaY);
                requestRender();
            }
        });
        canvas.setOnMouseReleased(event -> {
            if (event.getButton() == MouseButton.PRIMARY) {
                fractal.setDraft(false);
                requestRender();
            }
        });
        canvas.setOnScroll(event -> {
            if (event.getDeltaY() != 0) {
                double zoomFactor = Math.pow(1.15, event.getDeltaY() / 40.0);
                fractal.zoomAt(zoomFactor, event.getX(), event.getY());
                requestRender();
            }
        });

        // create a Group
        Group group = new Group(canvas);

        // create a scene
        Scene scene = new Scene(group, WIDTH, HEIGHT);
        canvas.widthProperty().bind(scene.widthProperty());
        canvas.heightProperty().bind(scene.heightProperty());
        canvas.widthProperty().addListener((observable, oldValue, newValue) -> resizeViewport());
        canvas.heightProperty().addListener((observable, oldValue, newValue) -> resizeViewport());

        // set the scene
//        stage.setScene(scene);

//        FXMLLoader fxmlLoader = new FXMLLoader(FractalApplication.class.getResource("fractal-view.fxml"));
//        Scene scene = new Scene(fxmlLoader.load(), 800, 600);
//        scene = new Scene(pane, 1000, 800);
        stage.setTitle("Fractal");
        stage.setScene(scene);
        stage.setResizable(true);
        stage.show();
        requestRender();
    }

    private void resizeViewport() {
        int width = (int) Math.floor(canvas.getWidth());
        int height = (int) Math.floor(canvas.getHeight());
        pixelWriter = canvas.getGraphicsContext2D().getPixelWriter();
        if (fractal.resize(width, height)) {
            requestRender();
        }
    }

    private void requestRender() {
        synchronized (renderLock) {
            renderDue = true;
        }
        renderThrottle.request();
    }

    private void tryStartRender() {
        synchronized (renderLock) {
            startRenderIfDue();
        }
    }

    private void startRenderIfDue() {
        if (stopping || !renderDue || renderInProgress || renderExecutor == null || renderExecutor.isShutdown()) {
            return;
        }

        renderDue = false;
        renderInProgress = true;
        try {
            renderExecutor.execute(this::renderLatest);
        } catch (RejectedExecutionException ignored) {
            renderInProgress = false;
        }
    }

    private void renderLatest() {
        try {
            if (stopping) {
                return;
            }
            if (!fractal.isDraft()) {
                paintFrame(fractal.renderProgressive());
                if (stopping) {
                    return;
                }
            }
            Fractal.RenderedFrame frame = fractal.render();
            paintFrame(frame);
        } catch (CancellationException | RejectedExecutionException ignored) {
        } finally {
            synchronized (renderLock) {
                renderInProgress = false;
                startRenderIfDue();
            }
        }
    }

    private void paintFrame(Fractal.RenderedFrame frame) {
        if (stopping) {
            frame.release();
            return;
        }

        pendingFrames.add(frame);
        if (stopping) {
            pendingFrames.remove(frame);
            frame.release();
            return;
        }

        try {
            Platform.runLater(() -> {
                try {
                    if (!stopping) {
                        int width = Math.min(frame.width, (int) Math.floor(canvas.getWidth()));
                        int height = Math.min(frame.height, (int) Math.floor(canvas.getHeight()));
                        if (width > 0 && height > 0) {
                            pixelWriter.setPixels(0, 0, width, height,
                                    PixelFormat.getIntArgbInstance(), frame.pixels, 0, frame.width);
                        }
                    }
                } finally {
                    pendingFrames.remove(frame);
                    frame.release();
                }
            });
        } catch (IllegalStateException ignored) {
            pendingFrames.remove(frame);
            frame.release();
        }
    }

    @Override
    public void stop() {
        stopping = true;
        renderThrottle.close();
        if (renderExecutor != null) {
            renderExecutor.shutdownNow();
        }
        if (fractal != null) {
            fractal.close();
        }
        for (Fractal.RenderedFrame frame : pendingFrames) {
            frame.release();
        }
        pendingFrames.clear();
    }
}
