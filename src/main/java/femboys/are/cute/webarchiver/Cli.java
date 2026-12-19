package femboys.are.cute.webarchiver;

import femboys.are.cute.webarchiver.browser.BrowserFinder;
import femboys.are.cute.webarchiver.capture.CaptureOptions;
import femboys.are.cute.webarchiver.capture.Crawler;
import femboys.are.cute.webarchiver.capture.MirrorBuilder;
import femboys.are.cute.webarchiver.util.Os;
import femboys.are.cute.webarchiver.util.Progress;
import femboys.are.cute.webarchiver.viewer.ArchiveIndex;
import femboys.are.cute.webarchiver.viewer.ViewerServer;
import femboys.are.cute.webarchiver.wayback.WaybackDownloader;
import femboys.are.cute.webarchiver.wayback.WaybackOptions;
import femboys.are.cute.webarchiver.util.Timestamps;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

public final class Cli {

    private static final String USAGE = """
            WebArchiver 1.0

            Usage:
              webarchiver                          open the GUI
              webarchiver capture <url> [options]  save a live website
              webarchiver wayback <url> [options]  download from the Wayback Machine
              webarchiver serve [options]          start the archive viewer
              webarchiver mirror <snapshot-dir>    rebuild the offline mirror of a snapshot
              webarchiver list [options]           list snapshots in the archive
              webarchiver browsers                 list detected browsers

            Common:
              -d, --directory DIR       archive folder (default: ./archive)
                  --no-mirror           do not build the offline folder
                  --no-warc             do not keep the WARC file
                  --strip-scripts       remove scripts from the offline folder

            capture:
                  --mode auto|http|browser          fetch mode (default auto)
                  --browser-mode auto|headless|visible
                                                    auto = headless, visible on bot protection
                  --browser PATH                    browser executable
                  --depth N                         link depth (default 2)
                  --max-pages N                     page limit (default 200)
                  --delay MS                        pause between pages (default 500)
                  --wait MS                         extra wait after load
                  --no-scroll                       do not scroll to trigger lazy loading
                  --subdomains                      follow links to subdomains
                  --stay-under-path                 only pages below the start path
                  --ignore-robots                   ignore robots.txt
                  --include REGEX                   only pages matching (repeatable)
                  --exclude REGEX                   skip URLs matching (repeatable)
                  --no-default-excludes             do not skip trackers and analytics
                  --user-agent UA                   custom user agent
                  --header "Name: Value"            extra request header (repeatable)
                  --cookies FILE                    Netscape cookies.txt
                  --threads N                       parallel asset downloads (default 4)

            wayback:
              -s, --all-timestamps      download every version, one folder per timestamp
              -f, --from TS             from timestamp (e.g. 2006 or 20060716231334)
              -t, --to TS               to timestamp
                  --snapshot-at TS      newest version at or before TS for each file
              -e, --exact-url           only the exact URL
              -r, --rewritten           Wayback-rewritten files instead of originals
                  --subdomains          include all subdomains in the CDX query
                  --recursive-subdomains  discover subdomains in downloaded files
                  --subdomain-depth N   discovery rounds (default 1)
                  --page-requisites     fetch assets referenced by downloaded pages
              -o, --only FILTER         only URLs containing FILTER or matching /regex/
              -x, --exclude FILTER      skip URLs containing FILTER or matching /regex/
              -a, --all                 include redirects and error pages
                  --keep-duplicates     disable digest collapsing
              -c, --concurrency N       parallel downloads (default 1)
                  --retry N             retries per file (default 3)
                  --delay SECONDS       pause between downloads
              -p, --maximum-snapshot N  maximum CDX pages (default 100)
              -l, --list                print the file list as JSON, download nothing
                  --resume              continue the last unfinished download
                  --reset               discard saved state
                  --keep                keep state files after completion

            serve:
                  --port N              port (default 8090)
                  --open                open in the default browser
            """;

    private Cli() {
    }

    public static int run(String[] args) {
        if (args.length == 0 || args[0].equals("-h") || args[0].equals("--help") || args[0].equals("help")) {
            System.out.println(USAGE);
            return 0;
        }
        AtomicBoolean cancel = new AtomicBoolean();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> cancel.set(true)));
        Progress progress = new Progress() {
            @Override
            public void log(String line) {
                System.out.println(line);
            }

            @Override
            public boolean cancelled() {
                return cancel.get();
            }

            @Override
            public void output(String text) {
                System.out.println(text);
            }
        };
        try {
            return switch (args[0].toLowerCase(Locale.ROOT)) {
                case "capture" -> capture(args, progress);
                case "wayback" -> wayback(args, progress);
                case "serve" -> serve(args);
                case "mirror" -> mirror(args, progress);
                case "list" -> list(args);
                case "browsers" -> browsers();
                default -> {
                    System.err.println("Unknown command: " + args[0]);
                    System.out.println(USAGE);
                    yield 2;
                }
            };
        } catch (IllegalArgumentException e) {
            System.err.println(e.getMessage());
            return 2;
        } catch (Exception e) {
            System.err.println("Error: " + e.getMessage());
            return 1;
        }
    }

    private static final class Args {
        final List<String> positional = new ArrayList<>();
        private final String[] a;
        private int i = 1;

        Args(String[] a) {
            this.a = a;
        }

        boolean hasNext() {
            return i < a.length;
        }

        String next() {
            return a[i++];
        }

        String value(String flag) {
            if (i >= a.length) {
                throw new IllegalArgumentException("Missing value for " + flag);
            }
            return a[i++];
        }

        int intValue(String flag) {
            try {
                return Integer.parseInt(value(flag));
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("Invalid number for " + flag);
            }
        }
    }

    private static int capture(String[] argv, Progress progress) throws Exception {
        CaptureOptions o = new CaptureOptions();
        Args a = new Args(argv);
        boolean defaultExcludes = true;
        List<String> userExcludes = new ArrayList<>();
        while (a.hasNext()) {
            String f = a.next();
            switch (f) {
                case "-d", "--directory", "--out" -> o.root = Path.of(a.value(f));
                case "--mode" -> o.mode = CaptureOptions.Mode.valueOf(a.value(f).toUpperCase(Locale.ROOT));
                case "--browser-mode" -> o.browserMode = CaptureOptions.BrowserMode.valueOf(a.value(f).toUpperCase(Locale.ROOT));
                case "--browser" -> o.browserPath = Path.of(a.value(f));
                case "--depth" -> o.depth = a.intValue(f);
                case "--max-pages" -> o.maxPages = a.intValue(f);
                case "--delay" -> o.delayMs = a.intValue(f);
                case "--wait" -> o.extraWaitMs = a.intValue(f);
                case "--no-scroll" -> o.scroll = false;
                case "--subdomains" -> o.subdomains = true;
                case "--stay-under-path" -> o.stayUnderPath = true;
                case "--ignore-robots" -> o.respectRobots = false;
                case "--include" -> o.includes.add(a.value(f));
                case "--exclude" -> userExcludes.add(a.value(f));
                case "--no-default-excludes" -> defaultExcludes = false;
                case "--user-agent" -> o.userAgent = a.value(f);
                case "--header" -> {
                    String h = a.value(f);
                    int c = h.indexOf(':');
                    if (c <= 0) {
                        throw new IllegalArgumentException("Header must be \"Name: Value\"");
                    }
                    o.headers.add(new String[]{h.substring(0, c).trim(), h.substring(c + 1).trim()});
                }
                case "--cookies" -> o.cookieFile = Path.of(a.value(f));
                case "--threads" -> o.assetThreads = a.intValue(f);
                case "--no-mirror" -> o.mirror = false;
                case "--no-warc" -> o.warc = false;
                case "--strip-scripts" -> o.stripScripts = true;
                default -> {
                    if (f.startsWith("-")) {
                        throw new IllegalArgumentException("Unknown option: " + f);
                    }
                    a.positional.add(f);
                }
            }
        }
        if (a.positional.isEmpty()) {
            throw new IllegalArgumentException("Missing URL");
        }
        if (!defaultExcludes) {
            o.excludes.clear();
        }
        o.excludes.addAll(userExcludes);
        if (!o.mirror && !o.warc) {
            throw new IllegalArgumentException("--no-mirror and --no-warc together would save nothing");
        }
        o.url = a.positional.get(0);
        new Crawler(o, progress).run();
        return 0;
    }

    private static int wayback(String[] argv, Progress progress) throws Exception {
        WaybackOptions o = new WaybackOptions();
        Args a = new Args(argv);
        while (a.hasNext()) {
            String f = a.next();
            switch (f) {
                case "-d", "--directory", "--out" -> o.root = Path.of(a.value(f));
                case "-s", "--all-timestamps" -> o.allTimestamps = true;
                case "-f", "--from" -> o.from = a.value(f);
                case "-t", "--to" -> o.to = a.value(f);
                case "--snapshot-at" -> o.snapshotAt = a.value(f);
                case "-e", "--exact-url" -> o.exactUrl = true;
                case "-r", "--rewritten" -> o.rewritten = true;
                case "--subdomains" -> o.subdomains = true;
                case "--recursive-subdomains" -> o.recursiveSubdomains = true;
                case "--subdomain-depth" -> o.subdomainDepth = a.intValue(f);
                case "--page-requisites" -> o.pageRequisites = true;
                case "-o", "--only" -> o.only.add(a.value(f));
                case "-x", "--exclude" -> o.exclude.add(a.value(f));
                case "-a", "--all" -> o.all = true;
                case "--keep-duplicates" -> o.keepDuplicates = true;
                case "-c", "--concurrency" -> o.concurrency = a.intValue(f);
                case "--retry", "--rt" -> o.retry = a.intValue(f);
                case "--delay" -> {
                    try {
                        o.delaySeconds = Double.parseDouble(a.value(f));
                    } catch (NumberFormatException e) {
                        throw new IllegalArgumentException("Invalid number for --delay");
                    }
                }
                case "-p", "--maximum-snapshot" -> o.maxPages = a.intValue(f);
                case "-l", "--list" -> o.listOnly = true;
                case "--resume" -> o.resume = true;
                case "--reset" -> o.reset = true;
                case "--keep" -> o.keepState = true;
                case "--no-mirror" -> o.mirror = false;
                case "--no-warc" -> o.warc = false;
                case "--strip-scripts" -> o.stripScripts = true;
                default -> {
                    if (f.startsWith("-")) {
                        throw new IllegalArgumentException("Unknown option: " + f);
                    }
                    a.positional.add(f);
                }
            }
        }
        if (a.positional.isEmpty()) {
            throw new IllegalArgumentException("Missing URL");
        }
        if (!o.mirror && !o.warc && !o.listOnly) {
            throw new IllegalArgumentException("--no-mirror and --no-warc together would save nothing");
        }
        o.url = a.positional.get(0);
        new WaybackDownloader(o, progress).run();
        return 0;
    }

    private static int serve(String[] argv) throws Exception {
        Path root = Path.of("archive");
        int port = 8090;
        boolean open = false;
        Args a = new Args(argv);
        while (a.hasNext()) {
            String f = a.next();
            switch (f) {
                case "-d", "--directory", "--out" -> root = Path.of(a.value(f));
                case "--port" -> port = a.intValue(f);
                case "--open" -> open = true;
                default -> throw new IllegalArgumentException("Unknown option: " + f);
            }
        }
        ViewerServer server = new ViewerServer(root, port);
        server.start();
        System.out.println("Viewer running at " + server.base() + " (Ctrl+C to stop)");
        if (open) {
            Os.open(server.base());
        }
        Thread.currentThread().join();
        return 0;
    }

    private static int mirror(String[] argv, Progress progress) throws Exception {
        Args a = new Args(argv);
        boolean strip = false;
        boolean perTs = false;
        while (a.hasNext()) {
            String f = a.next();
            switch (f) {
                case "--strip-scripts" -> strip = true;
                case "-s", "--all-timestamps" -> perTs = true;
                default -> {
                    if (f.startsWith("-")) {
                        throw new IllegalArgumentException("Unknown option: " + f);
                    }
                    a.positional.add(f);
                }
            }
        }
        if (a.positional.isEmpty()) {
            throw new IllegalArgumentException("Missing snapshot folder");
        }
        MirrorBuilder.build(Path.of(a.positional.get(0)), strip, perTs, progress);
        return 0;
    }

    private static int list(String[] argv) {
        Path root = Path.of("archive");
        Args a = new Args(argv);
        while (a.hasNext()) {
            String f = a.next();
            if (f.equals("-d") || f.equals("--directory") || f.equals("--out")) {
                root = Path.of(a.value(f));
            } else {
                throw new IllegalArgumentException("Unknown option: " + f);
            }
        }
        ArchiveIndex index = new ArchiveIndex(root);
        List<ArchiveIndex.SnapshotInfo> snaps = index.snapshots();
        if (snaps.isEmpty()) {
            System.out.println("No snapshots in " + root.toAbsolutePath());
        }
        for (ArchiveIndex.SnapshotInfo s : snaps) {
            System.out.printf("%-28s %-24s %-8s %6d  %s%n", s.host(), Timestamps.pretty(s.timestamp()), s.source(), s.resources(), s.url());
        }
        return 0;
    }

    private static int browsers() {
        List<BrowserFinder.Browser> all = BrowserFinder.findAll();
        if (all.isEmpty()) {
            System.out.println("No Chromium-based browser found. Install Chrome, Chromium, Edge, Brave or Vivaldi, or set WEBARCHIVER_BROWSER.");
        }
        for (BrowserFinder.Browser b : all) {
            System.out.println(b.name() + "  " + b.path());
        }
        return 0;
    }
}
