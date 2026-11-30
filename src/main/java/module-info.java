module dg.fractal {
    requires javafx.controls;
    requires javafx.fxml;
    requires java.desktop;


    opens dg.fractal to javafx.fxml;
    exports dg.fractal;
}