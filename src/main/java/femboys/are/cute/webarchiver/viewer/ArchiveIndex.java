package femboys.are.cute.webarchiver.viewer;

import com.google.gson.JsonObject;
import femboys.are.cute.webarchiver.util.Timestamps;
import femboys.are.cute.webarchiver.util.Urls;
import femboys.are.cute.webarchiver.warc.CdxEntry;
import femboys.are.cute.webarchiver.warc.Snapshot;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

public final class ArchiveIndex {

    public record Hit(CdxEntry entry, Path dir) {
        public Path warc() {
            return dir.resolve(entry.filename());
        }
    }

    public record SnapshotInfo(Path dir, String host, String name, String source, String url, String timestamp, int resources,
                               boolean hasMirror, boolean hasWarc) {
    }

    private final Path root;
    private volatile Map<String, List<Hit>> byKey = new HashMap<>();
    private volatile TreeMap<String, String> originals = new TreeMap<>();
    private volatile List<SnapshotInfo> snapshots = new ArrayList<>();
    private volatile long signature = -1;

    public ArchiveIndex(Path root) {
        this.root = root;
    }

    public Path root() {
        return root;
    }

    public synchronized void refresh() {
        long sig = computeSignature();
        if (sig == signature) {
            return;
        }
        Map<String, List<Hit>> map = new HashMap<>();
        TreeMap<String, String> orig = new TreeMap<>();
        List<SnapshotInfo> snaps = new ArrayList<>();
        for (Path dir : snapshotDirs(root)) {
            JsonObject meta = Snapshot.readMeta(dir);
            List<CdxEntry> entries = Snapshot.readCdx(dir);
            int resources = 0;
            for (CdxEntry e : entries) {
                map.computeIfAbsent(e.urlkey(), k -> new ArrayList<>()).add(new Hit(e, dir));
                if (!e.rendered()) {
                    resources++;
                    orig.putIfAbsent(e.urlkey(), e.original());
                }
            }
            String name = dir.getFileName().toString();
            snaps.add(new SnapshotInfo(dir, dir.getParent().getFileName().toString(), name,
                    meta.has("source") ? meta.get("source").getAsString() : "live",
                    meta.has("url") ? meta.get("url").getAsString() : "",
                    meta.has("timestamp") ? meta.get("timestamp").getAsString() : name.replace("wayback-", ""),
                    meta.has("resources") ? meta.get("resources").getAsInt() : resources,
                    Files.isDirectory(dir.resolve(Snapshot.MIRROR)), Files.exists(dir.resolve(Snapshot.WARC))));
        }
        for (List<Hit> l : map.values()) {
            l.sort(Comparator.comparing(h -> h.entry().timestamp()));
        }
        snaps.sort(Comparator.comparing(SnapshotInfo::host).thenComparing(SnapshotInfo::name, Comparator.reverseOrder()));
        byKey = map;
        originals = orig;
        snapshots = snaps;
        signature = sig;
    }

    private long computeSignature() {
        long s = 17;
        for (Path dir : snapshotDirs(root)) {
            try {
                Path cdx = dir.resolve(Snapshot.CDX);
                s = s * 31 + dir.hashCode();
                if (Files.exists(cdx)) {
                    s = s * 31 + Files.getLastModifiedTime(cdx).toMillis() + Files.size(cdx);
                }
                Path meta = dir.resolve(Snapshot.META);
                if (Files.exists(meta)) {
                    s = s * 31 + Files.getLastModifiedTime(meta).toMillis();
                }
            } catch (IOException ignored) {
            }
        }
        return s;
    }

    public static List<Path> snapshotDirs(Path root) {
        List<Path> out = new ArrayList<>();
        if (!Files.isDirectory(root)) {
            return out;
        }
        try (Stream<Path> hosts = Files.list(root)) {
            for (Path h : hosts.filter(Files::isDirectory).toList()) {
                try (Stream<Path> snaps = Files.list(h)) {
                    for (Path s : snaps.filter(Files::isDirectory).toList()) {
                        if (Files.exists(s.resolve(Snapshot.CDX)) || Files.exists(s.resolve(Snapshot.META))) {
                            out.add(s);
                        }
                    }
                }
            }
        } catch (IOException ignored) {
        }
        return out;
    }

    public List<SnapshotInfo> snapshots() {
        refresh();
        return snapshots;
    }

    public List<Hit> captures(String url) {
        refresh();
        List<Hit> l = byKey.get(Urls.surt(url));
        return l == null ? List.of() : l;
    }

    public List<String> urlsWithPrefix(String prefix, int limit) {
        refresh();
        String key = Urls.surt(prefix.contains("://") ? prefix : "http://" + prefix);
        if (key.endsWith("/")) {
            key = key.substring(0, key.length() - 1);
        }
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, String> e : originals.tailMap(key, true).entrySet()) {
            if (!e.getKey().startsWith(key)) {
                break;
            }
            out.add(e.getValue());
            if (out.size() >= limit) {
                break;
            }
        }
        return out;
    }

    public Hit closest(String url, String timestamp, boolean rendered) {
        refresh();
        String surt = Urls.surt(url);
        Hit h = closestKey((rendered ? CdxEntry.RENDERED : "") + surt, timestamp);
        if (h != null) {
            return h;
        }
        if (rendered) {
            return null;
        }
        String noQuery = Urls.surt(Urls.withoutQuery(url));
        if (!noQuery.equals(surt)) {
            h = closestKey(noQuery, timestamp);
            if (h != null) {
                return h;
            }
        }
        String path = Urls.path(url);
        if (path.endsWith("/")) {
            h = closestKey(Urls.surt(Urls.withoutQuery(url) + "index.html"), timestamp);
        } else if (path.endsWith("/index.html")) {
            h = closestKey(Urls.surt(Urls.withoutQuery(url).replaceFirst("index\\.html$", "")), timestamp);
        } else if (Urls.extension(url).isEmpty()) {
            h = closestKey(Urls.surt(Urls.withoutQuery(url) + "/"), timestamp);
        }
        return h;
    }

    private Hit closestKey(String key, String timestamp) {
        List<Hit> l = byKey.get(key);
        if (l == null || l.isEmpty()) {
            return null;
        }
        long target = Timestamps.epoch(timestamp);
        Hit best = null;
        long bestDiff = Long.MAX_VALUE;
        for (Hit h : l) {
            long diff = Math.abs(Timestamps.epoch(h.entry().timestamp()) - target);
            int s = h.entry().statusCode();
            if (s >= 400) {
                diff += 10L * 365 * 24 * 3600;
            }
            if (diff < bestDiff || (diff == bestDiff && s >= 200 && s < 300)) {
                best = h;
                bestDiff = diff;
            }
        }
        return best;
    }
}
