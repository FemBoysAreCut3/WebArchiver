package femboys.are.cute.webarchiver.wayback;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import femboys.are.cute.webarchiver.capture.MirrorBuilder;
import femboys.are.cute.webarchiver.util.Mime;
import femboys.are.cute.webarchiver.util.Progress;
import femboys.are.cute.webarchiver.util.Timestamps;
import femboys.are.cute.webarchiver.util.Urls;
import femboys.are.cute.webarchiver.warc.Capture;
import femboys.are.cute.webarchiver.warc.Snapshot;
import femboys.are.cute.webarchiver.web.AssetExtractor;
import femboys.are.cute.webarchiver.web.HttpFetcher;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URLEncoder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

public final class WaybackDownloader {

    public record Item(String timestamp, String original, String mime, String status, String digest) {
    }

    private static final String CDX_API = "https://web.archive.org/cdx/search/cdx";
    private static final String STATE_CDX = ".cdx.json";
    private static final String STATE_DONE = ".downloaded.txt";

    private final WaybackOptions o;
    private final Progress p;
    private final HttpFetcher http;
    private final Set<String> done = Collections.synchronizedSet(new HashSet<>());
    private final Set<String> knownUrls = Collections.synchronizedSet(new HashSet<>());
    private final Set<String> subdomainsSeen = Collections.synchronizedSet(new LinkedHashSet<>());
    private final List<Item> extra = Collections.synchronizedList(new ArrayList<>());
    private Snapshot snapshot;
    private Path dir;
    private String baseDomain;

    public WaybackDownloader(WaybackOptions options, Progress progress) {
        this.o = options;
        this.p = progress;
        this.http = new HttpFetcher("WebArchiver/1.0 (+wayback downloader)", List.of(), 1024L * 1024 * 1024);
    }

    public Path run() throws IOException {
        String input = o.url.trim();
        String target = input.replaceFirst("(?i)^https?://", "");
        String host = Urls.host("https://" + target);
        if (host.isEmpty()) {
            throw new IOException("invalid url: " + o.url);
        }
        baseDomain = Urls.stripWww(host);
        dir = chooseDir(host);
        if (o.reset && dir != null) {
            Files.deleteIfExists(dir.resolve(STATE_CDX));
            Files.deleteIfExists(dir.resolve(STATE_DONE));
        }
        List<Item> items = null;
        if (dir != null && Files.exists(dir.resolve(STATE_CDX))) {
            items = loadState(dir.resolve(STATE_CDX));
            p.log("Resuming with " + items.size() + " snapshots from saved listing");
        }
        if (items == null) {
            items = queryAll(target, o.exactUrl, o.subdomains);
        }
        p.log("CDX returned " + items.size() + " captures");
        List<Item> selected = select(filter(items));
        if (o.listOnly) {
            JsonArray arr = new JsonArray();
            for (Item i : selected) {
                JsonObject j = new JsonObject();
                j.addProperty("file_url", i.original());
                j.addProperty("timestamp", Long.parseLong(Timestamps.pad(i.timestamp())));
                j.addProperty("file_id", fileId(i.original()));
                arr.add(j);
            }
            p.output(Snapshot.GSON.toJson(arr));
            return null;
        }
        if (dir == null) {
            dir = o.root.resolve(Urls.hostWithPort("https://" + target)).resolve("wayback-" + Timestamps.now());
        }
        Files.createDirectories(dir);
        saveState(dir.resolve(STATE_CDX), items);
        Path doneFile = dir.resolve(STATE_DONE);
        if (Files.exists(doneFile)) {
            done.addAll(Files.readAllLines(doneFile, StandardCharsets.UTF_8));
        }
        snapshot = Snapshot.open(dir, o.allTimestamps);
        for (Item i : selected) {
            knownUrls.add(Urls.key(i.original()));
        }
        p.log("Downloading " + selected.size() + " files to " + dir);
        try {
            download(selected, doneFile);
            if (o.pageRequisites) {
                for (int round = 0; round < 3 && !extra.isEmpty() && !p.cancelled(); round++) {
                    List<Item> more;
                    synchronized (extra) {
                        more = new ArrayList<>(extra);
                        extra.clear();
                    }
                    p.log("Page requisites: " + more.size() + " more files");
                    download(more, doneFile);
                }
            }
            if (o.recursiveSubdomains) {
                Set<String> queried = new HashSet<>();
                queried.add(host);
                for (int depth = 0; depth < Math.max(1, o.subdomainDepth) && !p.cancelled(); depth++) {
                    List<String> fresh = new ArrayList<>();
                    synchronized (subdomainsSeen) {
                        for (String s : subdomainsSeen) {
                            if (queried.add(s)) {
                                fresh.add(s);
                            }
                        }
                    }
                    if (fresh.isEmpty()) {
                        break;
                    }
                    for (String sub : fresh) {
                        p.log("Subdomain " + sub);
                        List<Item> subItems = select(filter(queryAll(sub, false, false)));
                        subItems.removeIf(i -> !knownUrls.add(Urls.key(i.original())));
                        download(subItems, doneFile);
                    }
                }
            }
        } finally {
            JsonObject meta = new JsonObject();
            meta.addProperty("source", "wayback");
            meta.addProperty("url", Urls.normalize("https://" + target));
            meta.addProperty("timestamp", dir.getFileName().toString().replace("wayback-", ""));
            meta.addProperty("from", o.from == null ? "" : o.from);
            meta.addProperty("to", o.to == null ? "" : o.to);
            meta.addProperty("allTimestamps", o.allTimestamps);
            meta.addProperty("resources", snapshot.resources());
            meta.addProperty("cancelled", p.cancelled());
            snapshot.writeMeta(meta);
            snapshot.close();
        }
        if (!p.cancelled() && !o.keepState) {
            Files.deleteIfExists(dir.resolve(STATE_CDX));
            Files.deleteIfExists(doneFile);
        }
        if (o.mirror) {
            p.log("Building offline mirror");
            MirrorBuilder.build(dir, o.stripScripts, o.allTimestamps, p);
        }
        if (!o.warc) {
            Files.deleteIfExists(dir.resolve(Snapshot.WARC));
            Files.deleteIfExists(dir.resolve(Snapshot.CDX));
        }
        p.log("Done: " + dir);
        return dir;
    }

    private Path chooseDir(String host) throws IOException {
        if (!o.resume) {
            return null;
        }
        Path hostDir = o.root.resolve(Urls.hostWithPort("https://" + host));
        if (!Files.isDirectory(hostDir)) {
            return null;
        }
        try (Stream<Path> s = Files.list(hostDir)) {
            return s.filter(d -> d.getFileName().toString().startsWith("wayback-") && Files.exists(d.resolve(STATE_CDX)))
                    .max(Comparator.comparing(d -> d.getFileName().toString())).orElse(null);
        }
    }

    private List<Item> queryAll(String target, boolean exact, boolean domain) throws IOException {
        List<Item> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        List<String[]> queries = new ArrayList<>();
        String host = Urls.host("https://" + target);
        if (exact) {
            queries.add(new String[]{target, "exact"});
        } else if (domain) {
            queries.add(new String[]{Urls.stripWww(host), "domain"});
        } else {
            String rest = target.substring(Math.min(target.length(), host.length()));
            String path = rest.isEmpty() ? "/" : rest;
            queries.add(new String[]{host + path, "prefix"});
            String alt = host.startsWith("www.") ? host.substring(4) : "www." + host;
            queries.add(new String[]{alt + path, "prefix"});
        }
        for (String[] q : queries) {
            for (Item i : query(q[0], q[1])) {
                String k = i.timestamp() + " " + i.original();
                if (seen.add(k)) {
                    out.add(i);
                }
            }
        }
        return out;
    }

    private List<Item> query(String url, String matchType) throws IOException {
        List<Item> out = new ArrayList<>();
        String resumeKey = null;
        for (int page = 0; page < Math.max(1, o.maxPages) && !p.cancelled(); page++) {
            StringBuilder q = new StringBuilder(CDX_API).append("?url=").append(enc(url))
                    .append("&matchType=").append(matchType)
                    .append("&output=json&fl=timestamp,original,mimetype,statuscode,digest&limit=150000&showResumeKey=true");
            if (o.from != null && !o.from.isBlank()) {
                q.append("&from=").append(enc(o.from.trim()));
            }
            if (o.to != null && !o.to.isBlank()) {
                q.append("&to=").append(enc(o.to.trim()));
            }
            if (!o.keepDuplicates) {
                q.append("&collapse=digest");
            }
            if (!o.all) {
                q.append("&filter=statuscode:200");
            }
            if (resumeKey != null) {
                q.append("&resumeKey=").append(enc(resumeKey));
            }
            p.log("CDX query " + url + (page > 0 ? " (page " + (page + 1) + ")" : ""));
            Capture c = withRetry(q.toString());
            if (c == null || c.status != 200) {
                throw new IOException("CDX API failed" + (c == null ? "" : " (" + c.status + ")"));
            }
            String body = new String(c.body, StandardCharsets.UTF_8).trim();
            if (body.isEmpty()) {
                break;
            }
            JsonArray rows = JsonParser.parseString(body).getAsJsonArray();
            resumeKey = null;
            boolean afterEmpty = false;
            for (int i = 0; i < rows.size(); i++) {
                JsonArray row = rows.get(i).getAsJsonArray();
                if (row.isEmpty()) {
                    afterEmpty = true;
                    continue;
                }
                if (afterEmpty) {
                    resumeKey = row.get(0).getAsString();
                    continue;
                }
                if (i == 0 && row.get(0).getAsString().equals("timestamp")) {
                    continue;
                }
                out.add(new Item(str(row, 0), str(row, 1), str(row, 2), str(row, 3), str(row, 4)));
            }
            if (resumeKey == null) {
                break;
            }
        }
        return out;
    }

    private static String str(JsonArray row, int i) {
        return i < row.size() && !row.get(i).isJsonNull() ? row.get(i).getAsString() : "-";
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    private List<Item> filter(List<Item> items) {
        List<Item> out = new ArrayList<>();
        for (Item i : items) {
            if (!o.only.isEmpty() && o.only.stream().noneMatch(f -> matches(f, i.original()))) {
                continue;
            }
            if (o.exclude.stream().anyMatch(f -> matches(f, i.original()))) {
                continue;
            }
            out.add(i);
        }
        return out;
    }

    static boolean matches(String filter, String url) {
        if (filter == null || filter.isBlank()) {
            return false;
        }
        String f = filter.trim();
        Matcher m = Pattern.compile("^/(.*)/([a-z]*)$").matcher(f);
        if (m.matches()) {
            int flags = m.group(2).contains("i") ? Pattern.CASE_INSENSITIVE : 0;
            try {
                return Pattern.compile(m.group(1), flags).matcher(url).find();
            } catch (Exception e) {
                return false;
            }
        }
        return url.toLowerCase(Locale.ROOT).contains(f.toLowerCase(Locale.ROOT));
    }

    private List<Item> select(List<Item> items) {
        String cutoff = o.snapshotAt != null && !o.snapshotAt.isBlank() ? Timestamps.pad(o.snapshotAt) : null;
        if (o.allTimestamps) {
            List<Item> out = new ArrayList<>();
            for (Item i : items) {
                if (cutoff == null || Timestamps.pad(i.timestamp()).compareTo(cutoff) <= 0) {
                    out.add(i);
                }
            }
            out.sort(Comparator.comparing(Item::timestamp));
            return out;
        }
        Map<String, Item> best = new LinkedHashMap<>();
        for (Item i : items) {
            if (cutoff != null && Timestamps.pad(i.timestamp()).compareTo(cutoff) > 0) {
                continue;
            }
            String k = Urls.key(i.original().contains("://") ? i.original() : "http://" + i.original());
            if (k == null) {
                continue;
            }
            k = k.replaceFirst("^www\\d*\\.", "");
            Item prev = best.get(k);
            if (prev == null || better(i, prev)) {
                best.put(k, i);
            }
        }
        return new ArrayList<>(best.values());
    }

    private static boolean better(Item a, Item b) {
        boolean aok = a.status().equals("200");
        boolean bok = b.status().equals("200");
        if (aok != bok) {
            return aok;
        }
        return a.timestamp().compareTo(b.timestamp()) > 0;
    }

    private void download(List<Item> items, Path doneFile) {
        AtomicInteger counter = new AtomicInteger();
        int total = items.size();
        ExecutorService pool = Executors.newFixedThreadPool(Math.max(1, o.concurrency));
        List<Future<?>> futures = new ArrayList<>();
        for (Item item : items) {
            futures.add(pool.submit(() -> {
                if (p.cancelled()) {
                    return;
                }
                String key = item.timestamp() + " " + item.original();
                int n = counter.incrementAndGet();
                p.progress(n, total);
                if (done.contains(key)) {
                    return;
                }
                try {
                    Capture c = fetchItem(item);
                    if (c == null) {
                        p.log("[" + n + "/" + total + "] failed " + item.original());
                        return;
                    }
                    snapshot.store(c);
                    afterStore(c, item);
                    done.add(key);
                    synchronized (this) {
                        Files.writeString(doneFile, key + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
                    }
                    p.log("[" + n + "/" + total + "] " + c.status + " " + item.timestamp() + " " + item.original());
                } catch (IOException e) {
                    p.log("[" + n + "/" + total + "] failed " + item.original() + ": " + e.getMessage());
                }
                if (o.delaySeconds > 0) {
                    try {
                        Thread.sleep((long) (o.delaySeconds * 1000));
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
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
    }

    private Capture fetchItem(Item item) throws IOException {
        String original = item.original().contains("://") ? item.original() : "http://" + item.original();
        String url = "https://web.archive.org/web/" + item.timestamp() + (o.rewritten ? "" : "id_") + "/" + original;
        Capture last = null;
        for (int hop = 0; hop < 8; hop++) {
            Capture c = withRetry(url);
            if (c == null) {
                return null;
            }
            last = c;
            if (!c.redirect()) {
                break;
            }
            String loc = Urls.resolve(url, c.header("location"));
            if (loc == null) {
                break;
            }
            boolean internal = loc.startsWith("https://web.archive.org/web/") || loc.startsWith("http://web.archive.org/web/");
            if (o.all && item.status().startsWith("3")) {
                break;
            }
            if (!internal) {
                break;
            }
            Matcher m = Pattern.compile("^https?://web\\.archive\\.org/web/(\\d+)[a-z_]*/(.*)$").matcher(loc);
            if (m.matches() && !Urls.key(fixScheme(m.group(2))).equals(Urls.key(original))
                    && !item.status().startsWith("3")) {
                String origRedirectTarget = fixScheme(m.group(2));
                Capture redirect = new Capture();
                redirect.url = original;
                redirect.status = 302;
                redirect.responseHeaders.add(new String[]{"Location", origRedirectTarget});
                redirect.date = Timestamps.parse(item.timestamp());
                redirect.mime = "text/html";
                return redirect;
            }
            url = loc;
        }
        if (last == null) {
            return null;
        }
        if (last.status >= 500 || last.status == 429) {
            return null;
        }
        Capture c = new Capture();
        c.url = original;
        c.date = Timestamps.parse(item.timestamp());
        c.status = last.status;
        if (last.redirect()) {
            String loc = Urls.resolve(url, last.header("location"));
            Matcher m = loc == null ? null : Pattern.compile("^https?://web\\.archive\\.org/web/(\\d+)[a-z_]*/(.*)$").matcher(loc);
            String target = m != null && m.matches() ? fixScheme(m.group(2)) : loc;
            if (target != null) {
                c.responseHeaders.add(new String[]{"Location", target});
            }
        }
        String ct = last.header("content-type");
        if (ct == null || ct.isBlank()) {
            ct = item.mime() != null && !item.mime().equals("-") && !item.mime().equals("unk") ? item.mime() : Mime.guess(original);
        }
        c.responseHeaders.add(new String[]{"Content-Type", ct});
        for (String[] h : last.responseHeaders) {
            String n = h[0].toLowerCase(Locale.ROOT);
            if (n.startsWith("x-archive-orig-")) {
                String orig = h[0].substring("x-archive-orig-".length());
                String ol = orig.toLowerCase(Locale.ROOT);
                if (!ol.equals("content-length") && !ol.equals("transfer-encoding") && !ol.equals("content-encoding")
                        && !ol.equals("content-type") && !ol.equals("location") && !ol.equals("connection")) {
                    c.responseHeaders.add(new String[]{orig, h[1]});
                }
            }
        }
        c.body = last.body;
        c.decoded = last.decoded;
        c.mime = Mime.base(ct);
        c.requestHeaders.add(new String[]{"User-Agent", http.userAgent()});
        return c;
    }

    private static String fixScheme(String s) {
        if (s.matches("^https?:/[^/].*")) {
            return s.replaceFirst(":/", "://");
        }
        if (!s.contains("://")) {
            return "http://" + s;
        }
        return s;
    }

    private Capture withRetry(String url) throws IOException {
        IOException lastError = null;
        for (int attempt = 0; attempt <= Math.max(0, o.retry); attempt++) {
            if (p.cancelled()) {
                return null;
            }
            try {
                List<Capture> hops = List.of(http.single(url, null, null));
                Capture c = hops.get(0);
                if (c.status == 429 || c.status >= 500) {
                    long wait = 2000L << Math.min(attempt, 5);
                    String ra = c.header("retry-after");
                    if (ra != null && ra.matches("\\d+")) {
                        wait = Math.max(wait, Long.parseLong(ra) * 1000);
                    }
                    if (attempt < o.retry) {
                        p.log("rate limited (" + c.status + "), waiting " + (wait / 1000) + "s");
                        Thread.sleep(wait);
                        continue;
                    }
                }
                return c;
            } catch (IOException e) {
                lastError = e;
                try {
                    Thread.sleep(2000L << Math.min(attempt, 5));
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return null;
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            }
        }
        if (lastError != null) {
            throw lastError;
        }
        return null;
    }

    private void afterStore(Capture c, Item item) {
        if (c.status >= 300 || c.body.length == 0) {
            return;
        }
        boolean html = Mime.isHtml(c.mime);
        boolean css = Mime.isCss(c.mime, c.url);
        boolean js = Mime.isScript(c.mime, c.url);
        if (!html && !css && !js) {
            return;
        }
        Charset cs = Mime.charset(c.contentType());
        String text = new String(c.body, cs == null ? StandardCharsets.UTF_8 : cs);
        if (o.recursiveSubdomains) {
            Matcher m = Pattern.compile("(?i)(?:https?:)?//([a-z0-9\\-]+(?:\\.[a-z0-9\\-]+)*\\." + Pattern.quote(baseDomain) + ")\\b").matcher(text);
            while (m.find()) {
                String h = m.group(1).toLowerCase(Locale.ROOT);
                if (!Urls.stripWww(h).equals(baseDomain)) {
                    subdomainsSeen.add(h);
                }
            }
        }
        if (o.pageRequisites && (html || css)) {
            Set<String> found = html ? AssetExtractor.fromHtml(text, c.url).assets() : AssetExtractor.fromCss(text, c.url);
            String host = Urls.stripWww(Urls.host(c.url));
            for (String a : found) {
                if (!Urls.stripWww(Urls.host(a)).equals(host)) {
                    continue;
                }
                String k = Urls.key(a);
                if (k != null && knownUrls.add(k)) {
                    extra.add(new Item(item.timestamp(), a, Mime.guess(a), "200", "-"));
                }
            }
        }
    }

    private static String fileId(String original) {
        String p = Urls.path(original.contains("://") ? original : "http://" + original);
        return p.equals("/") ? "" : p.substring(1);
    }

    private static void saveState(Path file, List<Item> items) throws IOException {
        JsonArray arr = new JsonArray();
        for (Item i : items) {
            JsonArray row = new JsonArray();
            row.add(i.timestamp());
            row.add(i.original());
            row.add(i.mime());
            row.add(i.status());
            row.add(i.digest());
            arr.add(row);
        }
        Files.writeString(file, arr.toString(), StandardCharsets.UTF_8);
    }

    private static List<Item> loadState(Path file) {
        try {
            List<Item> out = new ArrayList<>();
            for (JsonElement e : JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonArray()) {
                JsonArray r = e.getAsJsonArray();
                out.add(new Item(str(r, 0), str(r, 1), str(r, 2), str(r, 3), str(r, 4)));
            }
            return out;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
