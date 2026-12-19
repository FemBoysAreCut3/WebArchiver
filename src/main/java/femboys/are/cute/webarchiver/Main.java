package femboys.are.cute.webarchiver;

import femboys.are.cute.webarchiver.gui.MainWindow;

import java.awt.GraphicsEnvironment;

public final class Main {

    private Main() {
    }

    public static void main(String[] args) {
        if (args.length == 0 && !GraphicsEnvironment.isHeadless()) {
            MainWindow.open();
            return;
        }
        System.exit(Cli.run(args));
    }
}
