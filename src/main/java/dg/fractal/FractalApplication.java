package dg.fractal;

import javafx.application.Application;
import javafx.scene.Group;
import javafx.scene.Scene;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.PixelWriter;
import javafx.scene.paint.Color;
import javafx.stage.Stage;

public class FractalApplication extends Application {
    @Override
    public void start(Stage stage) {
        int WIDTH = 500;
        int HEIGHT = 500;

        Canvas canvas = new Canvas(WIDTH, HEIGHT);
        GraphicsContext graphics_context =
                canvas.getGraphicsContext2D();

        // set fill for rectangle
        graphics_context.setFill(Color.GREEN);
        graphics_context.fillRect(0, 0, WIDTH, HEIGHT);


        PixelWriter pixelWriter = graphics_context.getPixelWriter();

        Fractal fractal = new Fractal(WIDTH, HEIGHT);
        int[] buff = fractal.getPixelsBuffer();

        pixelWriter.setPixels(0, 0, WIDTH, HEIGHT, PixelFormat.getIntArgbInstance(), buff, 0, WIDTH);

        // create a Group
        Group group = new Group(canvas);

        // create a scene
        Scene scene = new Scene(group, WIDTH, HEIGHT);

        // set the scene
//        stage.setScene(scene);

//        FXMLLoader fxmlLoader = new FXMLLoader(FractalApplication.class.getResource("fractal-view.fxml"));
//        Scene scene = new Scene(fxmlLoader.load(), 800, 600);
//        scene = new Scene(pane, 1000, 800);
        stage.setTitle("Fractal");
        stage.setScene(scene);
        stage.setResizable(false);
        stage.show();
    }
}
