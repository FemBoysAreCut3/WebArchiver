package femboys.are.cute.webarchiver.util;

import java.awt.Desktop;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Locale;
import java.util.stream.Stream;

public final class Os {

    private Os() {
    }

    public static boolean windows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    public static boolean mac() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("mac");
    }

    public static void open(String target) {
        try {
            if (windows()) {
                new ProcessBuilder("rundll32", "url.dll,FileProtocolHandler", target).start();
                return;
            }
            if (mac()) {
                new ProcessBuilder("open", target).start();
                return;
            }
            new ProcessBuilder("xdg-open", target).start();
        } catch (IOException e) {
            try {
                if (Desktop.isDesktopSupported()) {
                    if (target.startsWith("http")) {
                        Desktop.getDesktop().browse(URI.create(target));
                    } else {
                        Desktop.getDesktop().open(Path.of(target).toFile());
                    }
                }
            } catch (Exception ignored) {
            }
        }
    }

    public static void deleteTree(Path dir) {
        if (dir == null || !Files.exists(dir)) {
            return;
        }
        try (Stream<Path> s = Files.walk(dir)) {
            s.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                }
            });
        } catch (IOException ignored) {
        }
    }
}
