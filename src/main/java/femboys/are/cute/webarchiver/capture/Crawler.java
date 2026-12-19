package femboys.are.cute.webarchiver.capture;

import com.google.gson.JsonObject;
import femboys.are.cute.webarchiver.browser.BrowserFinder;
import femboys.are.cute.webarchiver.browser.BrowserSession;
import femboys.are.cute.webarchiver.browser.PageCapturer;
import femboys.are.cute.webarchiver.util.Mime;
import femboys.are.cute.webarchiver.util.Os;
import femboys.are.cute.webarchiver.util.Progress;
import femboys.are.cute.webarchiver.util.Timestamps;
import femboys.are.cute.webarchiver.util.Urls;
import femboys.are.cute.webarchiver.warc.Capture;
import femboys.are.cute.webarchiver.warc.Snapshot;
import femboys.are.cute.webarchiver.web.AssetExtractor;
import femboys.are.cute.webarchiver.web.Challenge;
import femboys.are.cute.webarchiver.web.HttpFetcher;
import femboys.are.cute.webarchiver.web.Robots;
import femboys.are.cute.webarchiver.web.Scope;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public final class Crawler {

    private final CaptureOptions o;
    private final Progress p;
    private final Scope scope;
    private final HttpFetcher http;
    private final Map<String, Robots> robots = new HashMap<>();
    private final Set<String> attempted = Collections.synchronizedSet(new HashSet<>());
    private final Set<String> browserHosts = new HashSet<>();
    private Snapshot snapshot;
    private BrowserSession browser;
    private PageCapturer capturer;
    private Path profile;
    private boolean browserUnavailable;
    private boolean warnedNoBrowser;

    public Crawler(CaptureOptions options, Progress progress) {
        this.o = options;
        this.p = progress;
        this.scope = new Scope(options.url, options.subdomains, options.stayUnderPath, options.includes, options.excludes);
        this.http = new HttpFetcher(options.userAgent, options.headers, options.maxBytes);
        if (options.cookieFile != null) {
            try {
                http.loadNetscapeCookies(Files.readAllLines(options.cookieFile, StandardCharsets.UTF_8));
            } catch (IOException e) {
                p.log("cookie file unreadable: " + e.getMessage());
            }
        }
    }

    public Path run() throws IOException {
        String start = Urls.normalize(o.url.contains("://") ? o.url : "https://" + o.url);
        if (start == null) {
            throw new IOException("invalid url: " + o.url);
        }
        String ts = Timestamps.now();
        Path dir = o.root.resolve(Urls.hostWithPort(start)).resolve(ts);
        snapshot = Snapshot.open(dir, false);
        p.log("Snapshot " + ts + " -> " + dir);
        int pages = 0;
        Deque<String[]> queue = new ArrayDeque<>();
        Set<String> seen = new HashSet<>();
        queue.add(new String[]{start, "0"});
        seen.add(Urls.key(start));
        String finalStart = start;
        try {
            while (!queue.isEmpty() && pages < o.maxPages && !p.cancelled()) {
                String[] item = queue.poll();
                String url = item[0];
                int depth = Integer.parseInt(item[1]);
                if (o.respectRobots && !robotsAllowed(url)) {
                    p.log("robots.txt blocks " + url);
                    continue;
                }
                pages++;
                p.progress(pages, Math.min(o.maxPages, pages + queue.size()));
                Page page = capturePage(url);
                if (page == null) {
                    continue;
                }
                if (pages == 1 && page.finalUrl != null) {
                    finalStart = page.finalUrl;
                }
                p.log("[" + pages + "] " + (page.status == 0 ? "ERR" : page.status) + " " + url + (page.via.isEmpty() ? "" : " (" + page.via + ")"));
                if (depth < o.depth) {
                    for (String link : page.links) {
                        String n = Urls.normalize(link);
                        if (n == null || !scope.allowPage(n)) {
                            continue;
                        }
                        if (seen.add(Urls.key(n))) {
                            queue.add(new String[]{n, Integer.toString(depth + 1)});
                        }
                    }
                }
                if (!page.links.isEmpty()) {
                    snapshot.storeOutlinks(url, page.links);
                }
                if (o.delayMs > 0 && !queue.isEmpty()) {
                    sleep(o.delayMs);
                }
            }
        } finally {
            closeBrowser();
            JsonObject meta = new JsonObject();
            meta.addProperty("source", "live");
            meta.addProperty("url", finalStart);
            meta.addProperty("requestedUrl", start);
            meta.addProperty("timestamp", ts);
            meta.addProperty("pages", pages);
            meta.addProperty("resources", snapshot.resources());
            meta.addProperty("cancelled", p.cancelled());
            snapshot.writeMeta(meta);
            snapshot.close();
        }
        p.log("Captured " + pages + " pages, " + snapshot.resources() + " resources");
        if (o.mirror) {
            p.log("Building offline mirror");
            MirrorBuilder.build(dir, o.stripScripts, false, p);
        }
        if (!o.warc) {
            Files.deleteIfExists(dir.resolve(Snapshot.WARC));
            Files.deleteIfExists(dir.resolve(Snapshot.CDX));
        }
        p.log("Done: " + dir);
        return dir;
    }

    private static final class Page {
        int status;
        String finalUrl;
        String via = "";
        final List<String> links = new ArrayList<>();
    }

    private Page capturePage(String url) {
        String host = Urls.host(url);
        boolean useBrowser = o.mode == CaptureOptions.Mode.BROWSER || browserHosts.contains(host);
        try {
            if (!useBrowser) {
                List<Capture> hops = http.fetch(url, null);
                Capture last = hops.get(hops.size() - 1);
                boolean challenge = Challenge.detect(last);
                boolean js = !challenge && Mime.isHtml(last.mime) && last.status < 400 && Challenge.needsJavascript(text(last));
                if (o.mode == CaptureOptions.Mode.HTTP || (!challenge && !js) || !browserAvailable()) {
                    if ((challenge || js) && !warnedNoBrowser && o.mode != CaptureOptions.Mode.HTTP) {
                        p.log("No Chromium-based browser available, saving without JavaScript");
                        warnedNoBrowser = true;
                    }
                    if (challenge && o.mode == CaptureOptions.Mode.HTTP) {
                        p.log("Bot protection on " + url + " (HTTP mode, not saved)");
                        Page pg = new Page();
                        pg.status = last.status;
                        return pg;
                    }
                    return storeHttpPage(url, hops);
                }
                if (challenge) {
                    p.log("Bot protection detected, switching to browser");
                    browserHosts.add(host);
                }
            }
            return browserPage(url);
        } catch (Exception e) {
            p.log("failed " + url + ": " + e.getMessage());
            return null;
        }
    }

    private boolean browserAvailable() {
        if (browserUnavailable) {
            return false;
        }
        if (o.browserPath != null && Files.isExecutable(o.browserPath)) {
            return true;
        }
        if (BrowserFinder.first() == null) {
            browserUnavailable = true;
            return false;
        }
        return true;
    }

    private Page storeHttpPage(String url, List<Capture> hops) throws IOException {
        Page pg = new Page();
        pg.via = "http";
        Capture last = hops.get(hops.size() - 1);
        pg.status = last.status;
        pg.finalUrl = last.url;
        for (Capture c : hops) {
            snapshot.store(c);
            attempted.add(Urls.key(c.url));
        }
        Set<String> assets = new LinkedHashSet<>();
        if (Mime.isHtml(last.mime)) {
            AssetExtractor.Found f = AssetExtractor.fromHtml(text(last), last.url);
            pg.links.addAll(f.pages());
            assets.addAll(f.assets());
        }
        completeAssets(assets, last.url);
        return pg;
    }

    private Page browserPage(String url) throws IOException {
        ensureBrowser(o.browserMode == CaptureOptions.BrowserMode.VISIBLE);
        PageCapturer.Result r = capturer.capture(url, o.extraWaitMs, o.scroll, p::cancelled);
        if (r.challenge && browser.headless() && o.browserMode == CaptureOptions.BrowserMode.AUTO) {
            p.log("Bot protection in headless mode, opening visible browser");
            browserHosts.add(Urls.host(url));
            ensureBrowser(true);
            r = capturer.capture(url, o.extraWaitMs, o.scroll, p::cancelled);
        }
        if (r.challenge && !browser.headless()) {
            p.log("Solve the check in the browser window (waiting up to 3 minutes)");
            long until = System.currentTimeMillis() + 180_000;
            while (System.currentTimeMillis() < until && !p.cancelled() && capturer.challengeVisible()) {
                sleep(1500);
            }
            if (!capturer.challengeVisible()) {
                sleep(1500);
                r = capturer.capture(url, o.extraWaitMs, o.scroll, p::cancelled);
            }
        }
        Page pg = new Page();
        pg.via = browser.headless() ? "browser" : "visible browser";
        pg.status = r.status;
        pg.finalUrl = r.finalUrl;
        if (r.error != null && r.captures.isEmpty()) {
            p.log("browser error " + url + ": " + r.error);
            return pg;
        }
        if (r.challenge) {
            p.log("Still blocked by bot protection: " + url);
            return pg;
        }
        syncCookies();
        Set<String> assets = new LinkedHashSet<>(r.missing);
        String origin = Urls.origin(r.finalUrl != null ? r.finalUrl : url);
        for (Capture c : r.captures) {
            snapshot.store(c);
            attempted.add(Urls.key(c.url));
        }
        for (Capture c : r.captures) {
            assets.addAll(discover(c, origin));
        }
        if (r.dom != null) {
            String pageUrl = r.finalUrl != null ? r.finalUrl : url;
            snapshot.storeRendered(pageUrl, r.dom, java.time.Instant.now());
            if (!Urls.normalize(pageUrl).equals(Urls.normalize(url))) {
                snapshot.storeRendered(url, r.dom, java.time.Instant.now());
            }
            AssetExtractor.Found f = AssetExtractor.fromHtml(r.dom, pageUrl);
            assets.addAll(f.assets());
            pg.links.addAll(f.pages());
        }
        pg.links.addAll(r.links);
        completeAssets(assets, r.finalUrl != null ? r.finalUrl : url);
        return pg;
    }

    private Set<String> discover(Capture c, String pageOrigin) {
        if (c.status >= 400 || c.body.length == 0 || c.body.length > 20_000_000) {
            return Set.of();
        }
        if (Mime.isCss(c.mime, c.url)) {
            return AssetExtractor.fromCss(text(c), c.url);
        }
        if (Mime.isScript(c.mime, c.url) || c.mime.contains("json")) {
            return AssetExtractor.fromScript(text(c), pageOrigin);
        }
        return Set.of();
    }

    private void completeAssets(Set<String> initial, String referer) {
        String origin = Urls.origin(referer);
        Set<String> round = new LinkedHashSet<>(initial);
        for (int depth = 0; depth < 4 && !round.isEmpty() && !p.cancelled(); depth++) {
            List<String> pending = new ArrayList<>();
            for (String a : round) {
                String n = Urls.normalize(a);
                if (n == null || !scope.allowAsset(n) || snapshot.has(n)) {
                    continue;
                }
                if (attempted.add(Urls.key(n))) {
                    pending.add(n);
                }
                if (pending.size() >= 3000) {
                    break;
                }
            }
            Set<String> next = Collections.synchronizedSet(new LinkedHashSet<>());
            if (pending.isEmpty()) {
                break;
            }
            ExecutorService pool = Executors.newFixedThreadPool(Math.max(1, o.assetThreads));
            List<Future<?>> futures = new ArrayList<>();
            for (String a : pending) {
                futures.add(pool.submit(() -> {
                    if (p.cancelled()) {
                        return;
                    }
                    try {
                        List<Capture> hops = http.fetch(a, referer);
                        for (Capture c : hops) {
                            if (Challenge.detect(c)) {
                                return;
                            }
                            if (c.status >= 400 && c.status != 404 && c.status != 410) {
                                continue;
                            }
                            snapshot.store(c);
                            attempted.add(Urls.key(c.url));
                            next.addAll(discover(c, origin));
                        }
                    } catch (Exception ignored) {
                    }
                }));
            }
            for (Future<?> f : futures) {
                try {
                    f.get();
                } catch (Exception ignored) {
                }
            }
            pool.shutdownNow();
            round = new LinkedHashSet<>(next);
        }
    }

    private void syncCookies() {
        if (capturer == null) {
            return;
        }
        for (String[] c : capturer.cookies()) {
            http.addCookie(c[0], c[1], c[2], c[3], Boolean.parseBoolean(c[4]));
        }
        if (browser != null && browser.userAgent() != null && !browser.userAgent().isEmpty() && (o.userAgent == null || o.userAgent.isBlank())) {
            http.userAgent(browser.userAgent());
        }
    }

    private void ensureBrowser(boolean wantVisible) throws IOException {
        boolean forceVisible = wantVisible || o.browserMode == CaptureOptions.BrowserMode.VISIBLE
                || (browser != null && browser.alive() && !browser.headless());
        if (browser != null && browser.alive() && browser.headless() == !forceVisible) {
            return;
        }
        closeBrowserOnly();
        Path exe = o.browserPath;
        String name = "custom browser";
        if (exe == null || !Files.isExecutable(exe)) {
            BrowserFinder.Browser b = BrowserFinder.first();
            if (b == null) {
                browserUnavailable = true;
                throw new IOException("no Chromium-based browser found (Chrome, Edge, Brave, Chromium, Vivaldi)");
            }
            exe = b.path();
            name = b.name();
        }
        if (profile == null) {
            profile = profileDir();
        }
        boolean headless = !forceVisible;
        p.log("Starting " + name + (headless ? " (headless)" : " (visible)"));
        browser = BrowserSession.launch(exe, headless, profile);
        capturer = new PageCapturer(browser, scope);
    }

    private static Path profileDir() throws IOException {
        Path base;
        if (Os.windows() && System.getenv("LOCALAPPDATA") != null) {
            base = Path.of(System.getenv("LOCALAPPDATA"), "WebArchiver", "profiles");
        } else if (Os.mac()) {
            base = Path.of(System.getProperty("user.home"), "Library", "Caches", "WebArchiver", "profiles");
        } else {
            base = Path.of(System.getProperty("user.home"), ".cache", "webarchiver", "profiles");
        }
        Files.createDirectories(base);
        return Files.createTempDirectory(base, "p");
    }

    private void closeBrowserOnly() {
        if (capturer != null) {
            capturer.detach();
            capturer = null;
        }
        if (browser != null) {
            browser.close();
            browser = null;
        }
    }

    private void closeBrowser() {
        closeBrowserOnly();
        if (profile != null) {
            Os.deleteTree(profile);
            profile = null;
        }
    }

    private boolean robotsAllowed(String url) {
        String origin = Urls.origin(url);
        Robots r = robots.get(origin);
        if (r == null) {
            try {
                List<Capture> hops = http.fetch(origin + "/robots.txt", null);
                Capture c = hops.get(hops.size() - 1);
                r = Robots.parse(c.status == 200 && !Mime.isHtml(c.mime) ? new String(c.body, StandardCharsets.UTF_8) : "", "WebArchiver");
            } catch (Exception e) {
                r = Robots.parse("", "WebArchiver");
            }
            robots.put(origin, r);
        }
        return r.allowed(url);
    }

    static String text(Capture c) {
        Charset cs = Mime.charset(c.contentType());
        return new String(c.body, cs != null ? cs : StandardCharsets.UTF_8);
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
