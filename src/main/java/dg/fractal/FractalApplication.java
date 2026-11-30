package dg.fractal;

import javafx.application.Application;
import javafx.application.Platform;
import javafx.embed.swing.SwingFXUtils;
import javafx.scene.Scene;
import javafx.scene.canvas.Canvas;
import javafx.scene.control.Label;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.PixelWriter;
import javafx.scene.image.WritableImage;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.KeyCode;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Stage;

import javax.imageio.ImageIO;
import java.io.File;
import java.io.IOException;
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
    private Label viewLabel;
    private Fractal fractal;
    private Stage stage;
    private PixelWriter pixelWriter;
    private ExecutorService renderExecutor;
    private double lastMouseX;
    private double lastMouseY;
    private boolean renderInProgress;
    private boolean renderDue;
    private volatile boolean stopping;

    @Override
    public void start(Stage stage) {
        this.stage = stage;
        canvas = new Canvas(WIDTH, HEIGHT);
        pixelWriter = canvas.getGraphicsContext2D().getPixelWriter();
        viewLabel = new Label();
        viewLabel.setWrapText(true);
        viewLabel.setMaxWidth(Double.MAX_VALUE);
        viewLabel.setOnMouseClicked(event -> copyCoordinates());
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
                updateViewLabel();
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
                updateViewLabel();
                requestRender();
            }
        });
        canvas.setOnMouseReleased(event -> {
            if (event.getButton() == MouseButton.PRIMARY) {
                fractal.setDraft(false);
                updateViewLabel();
                requestRender();
            }
        });
        canvas.setOnScroll(event -> {
            if (event.getDeltaY() != 0) {
                double zoomFactor = Math.pow(1.15, event.getDeltaY() / 40.0);
                fractal.zoomAt(zoomFactor, event.getX(), event.getY());
                updateViewLabel();
                requestRender();
            }
        });

        VBox root = new VBox(canvas, viewLabel);
        Scene scene = new Scene(root, WIDTH, HEIGHT + 36);
        canvas.widthProperty().bind(scene.widthProperty());
        canvas.heightProperty().bind(scene.heightProperty().subtract(viewLabel.heightProperty()));
        canvas.widthProperty().addListener((observable, oldValue, newValue) -> resizeViewport());
        canvas.heightProperty().addListener((observable, oldValue, newValue) -> resizeViewport());
        scene.setOnKeyPressed(event -> {
            KeyCode code = event.getCode();
            if (code == KeyCode.R) {
                fractal.setView(0.0, 0.0, 100.0);
                fractal.setDraft(false);
                updateViewLabel();
                requestRender();
            } else if (code == KeyCode.S) {
                saveImage();
            } else if (code == KeyCode.PLUS || code == KeyCode.ADD || code == KeyCode.EQUALS) {
                zoomAtCenter(1.5);
            } else if (code == KeyCode.MINUS || code == KeyCode.SUBTRACT) {
                zoomAtCenter(1.0 / 1.5);
            } else if (code.isDigitKey()) {
                selectPreset(code.getName().charAt(code.getName().length() - 1) - '1');
            }
        });

        stage.setTitle("Fractal");
        stage.setScene(scene);
        stage.setResizable(true);
        stage.show();
        updateViewLabel();
        requestRender();
    }

    private void updateViewLabel() {
        if (viewLabel != null && fractal != null) {
            viewLabel.setText(fractal.viewDescription() + " | Click to copy | R reset | +/- zoom | 1-5 presets | S save PNG");
        }
    }

    private void copyCoordinates() {
        ClipboardContent content = new ClipboardContent();
        content.putString(fractal.viewDescription());
        Clipboard.getSystemClipboard().setContent(content);
    }

    private void zoomAtCenter(double factor) {
        fractal.zoomAt(factor, canvas.getWidth() / 2.0, canvas.getHeight() / 2.0);
        updateViewLabel();
        requestRender();
    }

    private void selectPreset(int index) {
        double[][] presets = {
                {0.0, 0.0, 100.0},
                {-1.76877882519, 0.00173887554408, 1585714676},
                {-0.743517833, 0.127094578, 113388},
                {-0.343806077, -0.61127804, 2097031},
                {-0.374004139, -0.659792175, 484254}
        };
        if (index < 0 || index >= presets.length) {
            return;
        }
        fractal.setView(presets[index][0], presets[index][1], presets[index][2]);
        fractal.setDraft(false);
        updateViewLabel();
        requestRender();
    }

    private void saveImage() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Save Fractal Image");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("PNG image", "*.png"));
        File file = chooser.showSaveDialog(stage);
        if (file == null) {
            return;
        }
        if (!file.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".png")) {
            file = new File(file.getParentFile(), file.getName() + ".png");
        }
        int width = (int) Math.ceil(canvas.getWidth());
        int height = (int) Math.ceil(canvas.getHeight());
        WritableImage image = new WritableImage(width, height);
        canvas.snapshot(null, image);
        try {
            ImageIO.write(SwingFXUtils.fromFXImage(image, null), "png", file);
        } catch (IOException exception) {
            viewLabel.setText("Unable to save image: " + exception.getMessage());
        }
    }

    private void resizeViewport() {
        int width = (int) Math.floor(canvas.getWidth());
        int height = (int) Math.floor(canvas.getHeight());
        pixelWriter = canvas.getGraphicsContext2D().getPixelWriter();
        if (fractal.resize(width, height)) {
            updateViewLabel();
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
            boolean drafting = fractal.isDraft();
            if (!drafting) {
                int scale = fractal.progressiveScale();
                while (scale > 1) {
                    paintFrame(fractal.renderAtScale(scale, false));
                    scale = Math.max(1, scale / 2);
                    if (stopping) {
                        return;
                    }
                }
                if (stopping) {
                    return;
                }
            }
            Fractal.RenderedFrame frame = drafting
                    ? fractal.render(true)
                    : fractal.renderSuperSampled(2, false);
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
