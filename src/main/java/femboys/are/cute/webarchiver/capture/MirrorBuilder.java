package femboys.are.cute.webarchiver.capture;

import com.google.gson.JsonObject;
import femboys.are.cute.webarchiver.util.Mime;
import femboys.are.cute.webarchiver.util.Os;
import femboys.are.cute.webarchiver.util.PathMapper;
import femboys.are.cute.webarchiver.util.Progress;
import femboys.are.cute.webarchiver.util.Urls;
import femboys.are.cute.webarchiver.warc.CdxEntry;
import femboys.are.cute.webarchiver.warc.Snapshot;
import femboys.are.cute.webarchiver.warc.WarcReader;
import femboys.are.cute.webarchiver.web.Rewriter;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

public final class MirrorBuilder {

    private MirrorBuilder() {
    }

    public static int build(Path snapshotDir, boolean stripScripts, boolean perTimestamp, Progress p) throws IOException {
        Path mirror = snapshotDir.resolve(Snapshot.MIRROR);
        Os.deleteTree(mirror);
        Files.createDirectories(mirror);
        List<CdxEntry> all = Snapshot.readCdx(snapshotDir);
        Map<String, CdxEntry> rendered = new HashMap<>();
        List<CdxEntry> normal = new ArrayList<>();
        for (CdxEntry e : all) {
            if (e.rendered()) {
                String k = Urls.key(e.original());
                CdxEntry prev = rendered.get(k);
                if (prev == null || prev.timestamp().compareTo(e.timestamp()) < 0) {
                    rendered.put(k, e);
                }
            } else {
                normal.add(e);
            }
        }
        Map<String, List<CdxEntry>> groups = new TreeMap<>();
        if (perTimestamp) {
            for (CdxEntry e : normal) {
                groups.computeIfAbsent(e.timestamp(), k -> new ArrayList<>()).add(e);
            }
        } else {
            groups.put("", normal);
        }
        JsonObject meta = Snapshot.readMeta(snapshotDir);
        String startUrl = meta.has("url") ? meta.get("url").getAsString() : null;
        int written = 0;
        for (Map.Entry<String, List<CdxEntry>> g : groups.entrySet()) {
            Path root = g.getKey().isEmpty() ? mirror : mirror.resolve(g.getKey());
            written += buildGroup(snapshotDir, root, g.getValue(), perTimestamp ? Map.of() : rendered, stripScripts, startUrl, p);
        }
        if (perTimestamp && groups.size() > 1) {
            StringBuilder sb = new StringBuilder("<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>Snapshots</title></head><body><h1>Snapshots</h1><ul>");
            for (String ts : groups.keySet()) {
                sb.append("<li><a href=\"").append(ts).append("/index.html\">").append(femboys.are.cute.webarchiver.util.Timestamps.pretty(ts)).append("</a></li>");
            }
            sb.append("</ul></body></html>");
            Files.writeString(mirror.resolve("index.html"), sb.toString(), StandardCharsets.UTF_8);
        }
        p.log("Mirror: " + written + " files in " + mirror);
        return written;
    }

    private static int buildGroup(Path snapshotDir, Path root, List<CdxEntry> entries, Map<String, CdxEntry> rendered,
                                  boolean stripScripts, String startUrl, Progress p) throws IOException {
        Map<String, CdxEntry> best = new LinkedHashMap<>();
        for (CdxEntry e : entries) {
            int s = e.statusCode();
            if (s >= 400 || s == 204 || s == 304 || s == 0) {
                continue;
            }
            String k = Urls.key(e.original());
            if (k == null) {
                continue;
            }
            CdxEntry prev = best.get(k);
            if (prev == null || rank(e) > rank(prev) || (rank(e) == rank(prev) && e.timestamp().compareTo(prev.timestamp()) > 0)) {
                best.put(k, e);
            }
        }
        Map<String, Path> files = new HashMap<>();
        for (Map.Entry<String, CdxEntry> en : best.entrySet()) {
            CdxEntry e = en.getValue();
            String mime = e.statusCode() >= 300 && e.statusCode() < 400 ? "text/html" : e.mime();
            if (rendered.containsKey(en.getKey())) {
                mime = "text/html";
            }
            files.put(en.getKey(), PathMapper.map(root, e.original(), mime.equals("unk") ? Mime.guess(e.original()) : mime));
        }
        int count = 0;
        String firstHtml = null;
        for (Map.Entry<String, CdxEntry> en : best.entrySet()) {
            if (p.cancelled()) {
                break;
            }
            CdxEntry e = en.getValue();
            Path target = files.get(en.getKey());
            try {
                Files.createDirectories(target.getParent());
                if (e.statusCode() >= 300 && e.statusCode() < 400) {
                    String loc = e.redirect();
                    String href = loc == null || loc.equals("-") ? "#" : link(files, target, loc);
                    String esc = href.replace("&", "&amp;").replace("\"", "&quot;");
                    Files.writeString(target, "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><meta http-equiv=\"refresh\" content=\"0; url=" + esc
                            + "\"></head><body><a href=\"" + esc + "\">Redirect</a></body></html>", StandardCharsets.UTF_8);
                    count++;
                    continue;
                }
                CdxEntry r = rendered.get(en.getKey());
                WarcReader.Record rec;
                boolean useRendered = r != null;
                if (useRendered) {
                    rec = WarcReader.read(snapshotDir.resolve(r.filename()), r.offset(), r.length());
                } else {
                    rec = WarcReader.read(snapshotDir.resolve(e.filename()), e.offset(), e.length());
                }
                String ct = useRendered ? "text/html; charset=utf-8" : rec.header("content-type");
                String mime = useRendered ? "text/html" : (e.mime().equals("unk") ? Mime.guess(e.original()) : e.mime());
                Rewriter.Mapper m = (abs, page) -> {
                    String k = Urls.key(abs);
                    Path t = k == null ? null : files.get(k);
                    if (t == null && abs.startsWith("http://")) {
                        t = files.get(Urls.key("https://" + abs.substring(7)));
                    }
                    return t == null ? null : PathMapper.relative(target, t);
                };
                if (Mime.isHtml(mime)) {
                    Charset cs = Mime.charset(ct);
                    Document doc = Jsoup.parse(new ByteArrayInputStream(rec.body()), cs == null ? null : cs.name(), e.original());
                    Rewriter.rewriteHtml(doc, e.original(), m, stripScripts);
                    doc.charset(StandardCharsets.UTF_8);
                    Files.writeString(target, doc.outerHtml(), StandardCharsets.UTF_8);
                    if (firstHtml == null) {
                        firstHtml = en.getKey();
                    }
                } else if (Mime.isCss(mime, e.original())) {
                    Charset cs = Mime.charset(ct);
                    String css = new String(rec.body(), cs == null ? StandardCharsets.UTF_8 : cs);
                    Files.writeString(target, Rewriter.rewriteCss(css, e.original(), m), StandardCharsets.UTF_8);
                } else {
                    Files.write(target, rec.body());
                }
                count++;
            } catch (Exception ex) {
                p.log("mirror skip " + e.original() + ": " + ex.getMessage());
            }
        }
        String startKey = startUrl == null ? null : Urls.key(startUrl);
        Path start = startKey != null && files.containsKey(startKey) ? files.get(startKey) : firstHtml != null ? files.get(firstHtml) : null;
        Path index = root.resolve("index.html");
        if (start != null && !start.equals(index)) {
            String rel = PathMapper.relative(index, start);
            Files.writeString(index, "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><meta http-equiv=\"refresh\" content=\"0; url=" + rel
                    + "\"><title>Offline copy</title></head><body><a href=\"" + rel + "\">Open offline copy</a></body></html>", StandardCharsets.UTF_8);
        }
        return count;
    }

    private static int rank(CdxEntry e) {
        int s = e.statusCode();
        return s >= 200 && s < 300 ? 2 : 1;
    }

    private static String link(Map<String, Path> files, Path from, String abs) {
        String k = Urls.key(abs);
        Path t = k == null ? null : files.get(k);
        return t == null ? abs : PathMapper.relative(from, t) + Urls.fragment(abs);
    }
}
