package femboys.are.cute.webarchiver.browser;

import femboys.are.cute.webarchiver.util.Os;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class BrowserFinder {

    public record Browser(String name, Path path) {
        @Override
        public String toString() {
            return name + " (" + path + ")";
        }
    }

    private BrowserFinder() {
    }

    public static List<Browser> findAll() {
        Map<Path, Browser> found = new LinkedHashMap<>();
        String env = System.getenv("WEBARCHIVER_BROWSER");
        if (env != null && !env.isBlank()) {
            add(found, "Custom", Path.of(env));
        }
        if (Os.windows()) {
            List<String> bases = new ArrayList<>();
            for (String v : new String[]{"ProgramFiles", "ProgramFiles(x86)", "LOCALAPPDATA", "ProgramW6432"}) {
                String b = System.getenv(v);
                if (b != null) {
                    bases.add(b);
                }
            }
            String[][] rel = {
                    {"Google Chrome", "Google\\Chrome\\Application\\chrome.exe"},
                    {"Microsoft Edge", "Microsoft\\Edge\\Application\\msedge.exe"},
                    {"Brave", "BraveSoftware\\Brave-Browser\\Application\\brave.exe"},
                    {"Vivaldi", "Vivaldi\\Application\\vivaldi.exe"},
                    {"Chromium", "Chromium\\Application\\chrome.exe"},
                    {"Thorium", "Thorium\\Application\\thorium.exe"},
                    {"Google Chrome Beta", "Google\\Chrome Beta\\Application\\chrome.exe"},
                    {"Chrome Canary", "Google\\Chrome SxS\\Application\\chrome.exe"}
            };
            for (String[] r : rel) {
                for (String b : bases) {
                    add(found, r[0], Path.of(b, r[1]));
                }
            }
        } else if (Os.mac()) {
            String[][] apps = {
                    {"Google Chrome", "Google Chrome.app/Contents/MacOS/Google Chrome"},
                    {"Microsoft Edge", "Microsoft Edge.app/Contents/MacOS/Microsoft Edge"},
                    {"Brave", "Brave Browser.app/Contents/MacOS/Brave Browser"},
                    {"Chromium", "Chromium.app/Contents/MacOS/Chromium"},
                    {"Vivaldi", "Vivaldi.app/Contents/MacOS/Vivaldi"},
                    {"Arc", "Arc.app/Contents/MacOS/Arc"},
                    {"Thorium", "Thorium.app/Contents/MacOS/Thorium"}
            };
            for (String[] a : apps) {
                add(found, a[0], Path.of("/Applications", a[1]));
                add(found, a[0], Path.of(System.getProperty("user.home"), "Applications", a[1]));
            }
        } else {
            String[][] bins = {
                    {"Google Chrome", "google-chrome-stable"}, {"Google Chrome", "google-chrome"},
                    {"Chromium", "chromium"}, {"Chromium", "chromium-browser"}, {"Ungoogled Chromium", "ungoogled-chromium"},
                    {"Brave", "brave-browser"}, {"Brave", "brave"}, {"Brave", "brave-browser-stable"},
                    {"Microsoft Edge", "microsoft-edge-stable"}, {"Microsoft Edge", "microsoft-edge"},
                    {"Vivaldi", "vivaldi-stable"}, {"Vivaldi", "vivaldi"}, {"Opera", "opera"},
                    {"Thorium", "thorium-browser"}, {"Helium", "helium-browser"}, {"Cromite", "cromite"}
            };
            String path = System.getenv("PATH");
            List<String> dirs = new ArrayList<>();
            if (path != null) {
                for (String d : path.split(File.pathSeparator)) {
                    dirs.add(d);
                }
            }
            dirs.add("/usr/bin");
            dirs.add("/usr/local/bin");
            dirs.add("/snap/bin");
            dirs.add("/opt/google/chrome");
            for (String[] b : bins) {
                for (String d : dirs) {
                    add(found, b[0], Path.of(d, b[1]));
                }
            }
            add(found, "Google Chrome", Path.of("/opt/google/chrome/chrome"));
            add(found, "Brave", Path.of("/opt/brave.com/brave/brave"));
            add(found, "Microsoft Edge", Path.of("/opt/microsoft/msedge/msedge"));
            String[][] flatpaks = {
                    {"Google Chrome (Flatpak)", "com.google.Chrome"}, {"Chromium (Flatpak)", "org.chromium.Chromium"},
                    {"Brave (Flatpak)", "com.brave.Browser"}, {"Microsoft Edge (Flatpak)", "com.microsoft.Edge"},
                    {"Ungoogled Chromium (Flatpak)", "io.github.ungoogled_software.ungoogled_chromium"},
                    {"Vivaldi (Flatpak)", "com.vivaldi.Vivaldi"}
            };
            for (String[] f : flatpaks) {
                add(found, f[0], Path.of("/var/lib/flatpak/exports/bin", f[1]));
                add(found, f[0], Path.of(System.getProperty("user.home"), ".local/share/flatpak/exports/bin", f[1]));
            }
        }
        return new ArrayList<>(found.values());
    }

    private static void add(Map<Path, Browser> found, String name, Path p) {
        try {
            if (Files.isRegularFile(p) && Files.isExecutable(p)) {
                Path real = p.toRealPath();
                for (Browser b : found.values()) {
                    if (b.path().toRealPath().equals(real)) {
                        return;
                    }
                }
                found.put(p, new Browser(name, p));
            }
        } catch (Exception ignored) {
        }
    }

    public static Browser first() {
        List<Browser> all = findAll();
        return all.isEmpty() ? null : all.get(0);
    }
}
