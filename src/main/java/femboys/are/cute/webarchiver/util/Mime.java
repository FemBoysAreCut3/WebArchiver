package femboys.are.cute.webarchiver.util;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class Mime {

    public static final Set<String> ASSET_EXTENSIONS = Set.of(
            "js", "mjs", "cjs", "css", "png", "jpg", "jpeg", "gif", "webp", "avif", "svg", "ico", "bmp", "apng", "jxl",
            "woff", "woff2", "ttf", "otf", "eot", "mp4", "webm", "mov", "m4v", "ogv", "mp3", "ogg", "oga", "wav", "m4a",
            "flac", "aac", "opus", "json", "webmanifest", "wasm", "pdf", "txt", "xml", "vtt", "srt", "gltf", "glb", "zip"
    );

    private static final Map<String, String> EXT = Map.ofEntries(
            Map.entry("text/html", "html"), Map.entry("application/xhtml+xml", "html"), Map.entry("text/css", "css"),
            Map.entry("text/javascript", "js"), Map.entry("application/javascript", "js"), Map.entry("application/x-javascript", "js"),
            Map.entry("application/json", "json"), Map.entry("application/manifest+json", "webmanifest"),
            Map.entry("application/ld+json", "json"), Map.entry("image/png", "png"), Map.entry("image/jpeg", "jpg"),
            Map.entry("image/gif", "gif"), Map.entry("image/webp", "webp"), Map.entry("image/avif", "avif"),
            Map.entry("image/svg+xml", "svg"), Map.entry("image/x-icon", "ico"), Map.entry("image/vnd.microsoft.icon", "ico"),
            Map.entry("image/bmp", "bmp"), Map.entry("font/woff", "woff"), Map.entry("font/woff2", "woff2"),
            Map.entry("application/font-woff", "woff"), Map.entry("application/font-woff2", "woff2"), Map.entry("font/ttf", "ttf"),
            Map.entry("font/otf", "otf"), Map.entry("application/vnd.ms-fontobject", "eot"), Map.entry("video/mp4", "mp4"),
            Map.entry("video/webm", "webm"), Map.entry("audio/mpeg", "mp3"), Map.entry("audio/ogg", "ogg"),
            Map.entry("audio/wav", "wav"), Map.entry("audio/mp4", "m4a"), Map.entry("application/wasm", "wasm"),
            Map.entry("application/pdf", "pdf"), Map.entry("text/plain", "txt"), Map.entry("application/xml", "xml"),
            Map.entry("text/xml", "xml"), Map.entry("text/vtt", "vtt"), Map.entry("application/rss+xml", "xml"),
            Map.entry("application/atom+xml", "xml")
    );

    private Mime() {
    }

    public static String base(String contentType) {
        if (contentType == null) {
            return "";
        }
        int i = contentType.indexOf(';');
        return (i >= 0 ? contentType.substring(0, i) : contentType).trim().toLowerCase(Locale.ROOT);
    }

    public static String extensionFor(String mime) {
        return EXT.get(base(mime));
    }

    public static boolean isHtml(String mime) {
        String b = base(mime);
        return b.equals("text/html") || b.equals("application/xhtml+xml");
    }

    public static boolean isCss(String mime, String url) {
        return base(mime).equals("text/css") || (base(mime).isEmpty() && Urls.extension(url).equals("css"));
    }

    public static boolean isScript(String mime, String url) {
        String b = base(mime);
        return b.contains("javascript") || b.equals("text/ecmascript") || Urls.extension(url).equals("js") || Urls.extension(url).equals("mjs");
    }

    public static boolean isTextual(String mime, String url) {
        String b = base(mime);
        return isHtml(b) || isCss(b, url) || isScript(b, url) || b.contains("json") || b.startsWith("text/") || b.contains("xml");
    }

    public static boolean isMedia(String mime, String url) {
        String b = base(mime);
        if (b.startsWith("video/") || b.startsWith("audio/")) {
            return true;
        }
        String e = Urls.extension(url);
        return Set.of("mp4", "webm", "mov", "m4v", "ogv", "mp3", "ogg", "oga", "wav", "m4a", "flac", "aac", "opus").contains(e);
    }

    public static Charset charset(String contentType) {
        if (contentType != null) {
            for (String part : contentType.split(";")) {
                String p = part.trim();
                if (p.toLowerCase(Locale.ROOT).startsWith("charset=")) {
                    String cs = p.substring(8).replace("\"", "").replace("'", "").trim();
                    try {
                        return Charset.forName(cs);
                    } catch (Exception ignored) {
                        return StandardCharsets.UTF_8;
                    }
                }
            }
        }
        return null;
    }

    public static String guess(String url) {
        String e = Urls.extension(url);
        for (Map.Entry<String, String> en : EXT.entrySet()) {
            if (en.getValue().equals(e)) {
                return en.getKey();
            }
        }
        if (e.equals("htm")) {
            return "text/html";
        }
        if (e.equals("jpeg")) {
            return "image/jpeg";
        }
        if (e.equals("mjs")) {
            return "text/javascript";
        }
        return "application/octet-stream";
    }
}
