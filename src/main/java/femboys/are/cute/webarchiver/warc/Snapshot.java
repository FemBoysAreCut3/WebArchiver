package femboys.are.cute.webarchiver.warc;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import femboys.are.cute.webarchiver.util.Urls;

import java.io.BufferedWriter;
import java.io.Closeable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class Snapshot implements Closeable {

    public static final String WARC = "capture.warc.gz";
    public static final String CDX = "index.cdx";
    public static final String META = "snapshot.json";
    public static final String MIRROR = "mirror";
    public static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    public final Path dir;
    private final WarcWriter warc;
    private final BufferedWriter cdx;
    private final Set<String> stored = new HashSet<>();
    private final boolean perTimestamp;
    private int resources;

    private Snapshot(Path dir, boolean perTimestamp) throws IOException {
        this.dir = dir;
        this.perTimestamp = perTimestamp;
        Files.createDirectories(dir);
        Path cdxPath = dir.resolve(CDX);
        if (Files.exists(cdxPath)) {
            for (CdxEntry e : readCdx(dir)) {
                stored.add(storeKey(e.original(), e.timestamp(), e.rendered()));
                if (!e.rendered()) {
                    resources++;
                }
            }
        }
        boolean fresh = !Files.exists(cdxPath);
        this.warc = new WarcWriter(dir.resolve(WARC), "WebArchiver 1.0", "Web archive snapshot");
        this.cdx = Files.newBufferedWriter(cdxPath, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        if (fresh) {
            cdx.write(CdxEntry.HEADER);
            cdx.newLine();
            cdx.flush();
        }
    }

    public static Snapshot open(Path dir, boolean perTimestamp) throws IOException {
        return new Snapshot(dir, perTimestamp);
    }

    private String storeKey(String url, String ts, boolean rendered) {
        String k = Urls.key(url);
        if (k == null) {
            k = url;
        }
        return (rendered ? "r:" : "") + (perTimestamp ? ts + " " : "") + k;
    }

    public synchronized boolean has(String url) {
        return stored.contains(storeKey(url, "", false));
    }

    public synchronized boolean has(String url, String ts) {
        return stored.contains(storeKey(url, ts, false));
    }

    public synchronized int resources() {
        return resources;
    }

    public synchronized CdxEntry store(Capture c) throws IOException {
        String ts = femboys.are.cute.webarchiver.util.Timestamps.of(c.date);
        String k = storeKey(c.url, ts, false);
        if (stored.contains(k)) {
            return null;
        }
        CdxEntry e = warc.writeResponse(c);
        stored.add(k);
        resources++;
        cdx.write(e.toLine());
        cdx.newLine();
        cdx.flush();
        return e;
    }

    public synchronized void storeRendered(String url, String html, Instant when) throws IOException {
        String ts = femboys.are.cute.webarchiver.util.Timestamps.of(when);
        String k = storeKey(url, ts, true);
        if (stored.contains(k)) {
            return;
        }
        CdxEntry e = warc.writeRendered(url, html.getBytes(StandardCharsets.UTF_8), when);
        stored.add(k);
        cdx.write(e.toLine());
        cdx.newLine();
        cdx.flush();
    }

    public synchronized void storeOutlinks(String url, List<String> links) throws IOException {
        StringBuilder sb = new StringBuilder();
        for (String l : links) {
            sb.append("outlink: ").append(l).append("\r\n");
        }
        warc.writeMetadata(url, Instant.now(), sb.toString());
    }

    public void writeMeta(JsonObject meta) throws IOException {
        Files.writeString(dir.resolve(META), GSON.toJson(meta), StandardCharsets.UTF_8);
    }

    public static JsonObject readMeta(Path dir) {
        try {
            return GSON.fromJson(Files.readString(dir.resolve(META), StandardCharsets.UTF_8), JsonObject.class);
        } catch (Exception e) {
            return new JsonObject();
        }
    }

    public static List<CdxEntry> readCdx(Path dir) {
        List<CdxEntry> out = new ArrayList<>();
        Path p = dir.resolve(CDX);
        if (!Files.exists(p)) {
            return out;
        }
        try {
            for (String line : Files.readAllLines(p, StandardCharsets.UTF_8)) {
                CdxEntry e = CdxEntry.parse(line);
                if (e != null) {
                    out.add(e);
                }
            }
        } catch (IOException ignored) {
        }
        return out;
    }

    @Override
    public synchronized void close() throws IOException {
        cdx.close();
        warc.close();
    }
}
