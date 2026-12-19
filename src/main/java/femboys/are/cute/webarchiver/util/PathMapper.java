package femboys.are.cute.webarchiver.util;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public final class PathMapper {

    private static final Set<String> RESERVED = Set.of("con", "prn", "aux", "nul", "com1", "com2", "com3", "com4", "com5",
            "com6", "com7", "com8", "com9", "lpt1", "lpt2", "lpt3", "lpt4", "lpt5", "lpt6", "lpt7", "lpt8", "lpt9");

    private PathMapper() {
    }

    public static String hash(String s, int len) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-1").digest(s.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(d).substring(0, len);
        } catch (Exception e) {
            return Integer.toHexString(s.hashCode());
        }
    }

    public static String sanitize(String segment) {
        String s;
        try {
            s = URLDecoder.decode(segment.replace("+", "%2B"), StandardCharsets.UTF_8);
        } catch (Exception e) {
            s = segment;
        }
        s = s.replaceAll("[<>:\"/\\\\|?*\\x00-\\x1f]", "_");
        s = s.replaceAll("[. ]+$", "");
        if (s.isEmpty() || s.equals(".") || s.equals("..")) {
            s = "_";
        }
        String lower = s.toLowerCase(Locale.ROOT);
        int dot = lower.indexOf('.');
        String stem = dot >= 0 ? lower.substring(0, dot) : lower;
        if (RESERVED.contains(stem)) {
            s = "_" + s;
        }
        if (s.length() > 120) {
            int d = s.lastIndexOf('.');
            String ext = d > 0 && s.length() - d <= 10 ? s.substring(d) : "";
            s = s.substring(0, 100) + "_" + hash(s, 8) + ext;
        }
        return s;
    }

    public static Path map(Path root, String url, String mime) {
        String host = Urls.hostWithPort(url);
        String path = Urls.path(url);
        String query = null;
        java.net.URI u = Urls.uri(url);
        if (u != null) {
            query = u.getRawQuery();
        }
        String[] raw = path.split("/", -1);
        List<String> segs = new ArrayList<>();
        for (int i = 1; i < raw.length; i++) {
            segs.add(raw[i]);
        }
        if (segs.isEmpty()) {
            segs.add("");
        }
        String last = segs.remove(segs.size() - 1);
        List<String> clean = new ArrayList<>();
        clean.add(sanitize(host.isEmpty() ? "unknown" : host));
        for (String s : segs) {
            if (!s.isEmpty()) {
                clean.add(sanitize(s));
            }
        }
        boolean html = Mime.isHtml(mime);
        String file;
        if (last.isEmpty()) {
            file = "index." + (html || mime == null || mime.isEmpty() ? "html" : orDefault(Mime.extensionFor(mime), "html"));
        } else {
            String name = sanitize(last);
            int dot = name.lastIndexOf('.');
            String ext = dot > 0 ? name.substring(dot + 1).toLowerCase(Locale.ROOT) : "";
            if (html) {
                if (ext.equals("html") || ext.equals("htm")) {
                    file = name;
                } else if (ext.isEmpty()) {
                    clean.add(name);
                    file = "index.html";
                } else {
                    file = name + ".html";
                }
            } else if (ext.isEmpty()) {
                String guessed = Mime.extensionFor(mime);
                file = guessed == null ? name : name + "." + guessed;
            } else {
                file = name;
            }
        }
        if (query != null && !query.isEmpty()) {
            int dot = file.lastIndexOf('.');
            String q = "_q" + hash(query, 8);
            file = dot > 0 ? file.substring(0, dot) + q + file.substring(dot) : file + q;
        }
        Path p = root;
        for (String c : clean) {
            p = p.resolve(c);
        }
        return p.resolve(file);
    }

    private static String orDefault(String s, String d) {
        return s == null ? d : s;
    }

    public static String relative(Path fromFile, Path target) {
        Path rel = fromFile.getParent().relativize(target);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < rel.getNameCount(); i++) {
            if (i > 0) {
                sb.append('/');
            }
            sb.append(encodeSegment(rel.getName(i).toString()));
        }
        String r = sb.toString();
        return r.isEmpty() ? target.getFileName().toString() : r;
    }

    private static String encodeSegment(String s) {
        StringBuilder sb = new StringBuilder();
        for (byte b : s.getBytes(StandardCharsets.UTF_8)) {
            int c = b & 0xff;
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || "-._~!$&'()*+,;=@".indexOf(c) >= 0) {
                sb.append((char) c);
            } else {
                sb.append('%').append(String.format("%02X", c));
            }
        }
        return sb.toString();
    }
}
