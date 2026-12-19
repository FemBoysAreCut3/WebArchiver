package femboys.are.cute.webarchiver.gui;

import femboys.are.cute.webarchiver.web.Scope;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.prefs.Preferences;

public final class Settings {

    private static final Preferences P = Preferences.userRoot().node("femboys/are/cute/webarchiver");

    private Settings() {
    }

    public static Path archiveDir() {
        return Path.of(P.get("archiveDir", Path.of(System.getProperty("user.home"), "WebArchiver").toString()));
    }

    public static void archiveDir(Path p) {
        P.put("archiveDir", p.toString());
    }

    public static String browserPath() {
        return P.get("browserPath", "");
    }

    public static void browserPath(String s) {
        P.put("browserPath", s == null ? "" : s);
    }

    public static String userAgent() {
        return P.get("userAgent", "");
    }

    public static void userAgent(String s) {
        P.put("userAgent", s == null ? "" : s);
    }

    public static String headers() {
        return P.get("headers", "");
    }

    public static void headers(String s) {
        P.put("headers", s == null ? "" : s);
    }

    public static String excludes() {
        return P.get("excludes", String.join("\n", Scope.DEFAULT_EXCLUDES));
    }

    public static void excludes(String s) {
        P.put("excludes", s == null ? "" : s);
    }

    public static int viewerPort() {
        return P.getInt("viewerPort", 8090);
    }

    public static void viewerPort(int port) {
        P.putInt("viewerPort", port);
    }

    public static List<String> lines(String s) {
        List<String> out = new ArrayList<>();
        for (String l : s.split("\\r?\\n")) {
            if (!l.isBlank()) {
                out.add(l.trim());
            }
        }
        return out;
    }

    public static List<String[]> headerList() {
        List<String[]> out = new ArrayList<>();
        for (String l : lines(headers())) {
            int c = l.indexOf(':');
            if (c > 0) {
                out.add(new String[]{l.substring(0, c).trim(), l.substring(c + 1).trim()});
            }
        }
        return out;
    }
}
