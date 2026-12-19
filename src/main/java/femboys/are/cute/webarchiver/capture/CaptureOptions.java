package femboys.are.cute.webarchiver.capture;

import femboys.are.cute.webarchiver.web.Scope;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public final class CaptureOptions {

    public enum Mode {AUTO, HTTP, BROWSER}

    public enum BrowserMode {AUTO, HEADLESS, VISIBLE}

    public String url;
    public Path root = Path.of("archive");
    public Mode mode = Mode.AUTO;
    public BrowserMode browserMode = BrowserMode.AUTO;
    public Path browserPath;
    public int depth = 2;
    public int maxPages = 200;
    public long delayMs = 500;
    public long extraWaitMs = 0;
    public boolean scroll = true;
    public boolean subdomains;
    public boolean stayUnderPath;
    public boolean respectRobots = true;
    public boolean mirror = true;
    public boolean warc = true;
    public boolean stripScripts;
    public int assetThreads = 4;
    public long maxBytes = 500L * 1024 * 1024;
    public String userAgent;
    public Path cookieFile;
    public final List<String[]> headers = new ArrayList<>();
    public final List<String> includes = new ArrayList<>();
    public final List<String> excludes = new ArrayList<>(Scope.DEFAULT_EXCLUDES);
}
