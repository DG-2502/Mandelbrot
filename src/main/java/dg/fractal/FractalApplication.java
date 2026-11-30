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

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

public class FractalApplication extends Application {
    private static final int WIDTH = 500;
    private static final int HEIGHT = 500;

    private final AtomicLong renderVersion = new AtomicLong();
    private final AtomicBoolean renderInProgress = new AtomicBoolean();
    private Canvas canvas;
    private Fractal fractal;
    private PixelWriter pixelWriter;
    private ExecutorService renderExecutor;
    private double lastMouseX;
    private double lastMouseY;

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
        if (fractal.resize(width, height)) {
            requestRender();
        }
    }

    private void requestRender() {
        renderVersion.incrementAndGet();
        if (renderInProgress.compareAndSet(false, true)) {
            renderExecutor.execute(this::renderLatest);
        }
    }

    private void renderLatest() {
        while (true) {
            long version = renderVersion.get();
            Fractal.RenderedFrame frame = fractal.render();
            if (version == renderVersion.get()) {
                Platform.runLater(() -> {
                    if (version == renderVersion.get()) {
                        pixelWriter.setPixels(0, 0, frame.width, frame.height,
                                PixelFormat.getIntArgbInstance(), frame.pixels, 0, frame.width);
                    }
                });
            }

            renderInProgress.set(false);
            if (version == renderVersion.get() || !renderInProgress.compareAndSet(false, true)) {
                return;
            }
        }
    }

    @Override
    public void stop() {
        if (renderExecutor != null) {
            renderExecutor.shutdownNow();
        }
    }
}
