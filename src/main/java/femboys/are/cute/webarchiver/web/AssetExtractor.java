package femboys.are.cute.webarchiver.web;

import femboys.are.cute.webarchiver.util.Mime;
import femboys.are.cute.webarchiver.util.Urls;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class AssetExtractor {

    public record Found(Set<String> assets, Set<String> pages) {
    }

    private static final Pattern ABSOLUTE = Pattern.compile("https?://[A-Za-z0-9.\\-]+(?::\\d+)?(?:/[^\\s\"'<>\\\\()\\[\\]{}`^|]*)?");
    private static final Pattern PROTOCOL_RELATIVE = Pattern.compile("[\"'(]//([A-Za-z0-9\\-]+(?:\\.[A-Za-z0-9\\-]+)+(?::\\d+)?/[^\"'\\s)<>]*)[\"')]");
    private static final Pattern ROOT_RELATIVE = Pattern.compile("[\"'(](/[^/\"'\\s<>()][^\"'\\s<>()]*?\\.([A-Za-z0-9]{2,11})(?:\\?[^\"'\\s<>()]*)?)[\"')]");

    private AssetExtractor() {
    }

    public static Found fromHtml(String html, String pageUrl) {
        Document doc = Jsoup.parse(html, pageUrl);
        return fromDocument(doc, html, pageUrl);
    }

    public static Found fromDocument(Document doc, String rawText, String pageUrl) {
        Set<String> assets = new LinkedHashSet<>();
        Set<String> pages = new LinkedHashSet<>();
        Rewriter.Mapper collector = (abs, page) -> {
            if (page) {
                pages.add(abs);
            } else {
                assets.add(abs);
            }
            return null;
        };
        Document copy = doc.clone();
        Rewriter.rewriteHtml(copy, pageUrl, collector, false);
        Set<String> nonAssetLinks = new LinkedHashSet<>();
        for (Element l : doc.select("link[href]")) {
            Set<String> rel = new java.util.HashSet<>(java.util.Arrays.asList(l.attr("rel").toLowerCase(Locale.ROOT).trim().split("\\s+")));
            boolean icon = rel.contains("icon") || rel.contains("stylesheet") || rel.contains("manifest") || rel.contains("preload")
                    || rel.contains("modulepreload") || rel.contains("apple-touch-icon") || rel.contains("mask-icon") || rel.contains("prefetch");
            if (!icon) {
                String a = Urls.resolve(Rewriter.effectiveBase(doc, pageUrl), l.attr("href"));
                if (a != null) {
                    nonAssetLinks.add(Urls.stripFragment(a));
                }
            }
        }
        assets.removeAll(nonAssetLinks);
        assets.addAll(scanText(rawText, pageUrl, Urls.origin(pageUrl)));
        return new Found(assets, pages);
    }

    public static Set<String> fromCss(String css, String cssUrl) {
        Set<String> out = new LinkedHashSet<>();
        Rewriter.rewriteCss(css, cssUrl, (abs, page) -> {
            out.add(abs);
            return null;
        });
        return out;
    }

    public static Set<String> fromScript(String js, String pageOrigin) {
        return scanText(js, pageOrigin, pageOrigin);
    }

    public static Set<String> scanText(String text, String base, String origin) {
        Set<String> out = new LinkedHashSet<>();
        if (text == null || text.isEmpty()) {
            return out;
        }
        String t = text.replace("\\/", "/").replace("\\u002F", "/").replace("\\u002f", "/")
                .replace("\\u0026", "&").replace("&amp;", "&").replace("\\u003d", "=").replace("\\u003D", "=");
        Matcher a = ABSOLUTE.matcher(t);
        while (a.find()) {
            String u = trimTail(a.group());
            if (isAssetUrl(u)) {
                String r = Urls.resolve(u, u);
                if (r != null) {
                    out.add(Urls.stripFragment(r));
                }
            }
        }
        Matcher p = PROTOCOL_RELATIVE.matcher(t);
        while (p.find()) {
            String u = "https://" + trimTail(p.group(1));
            if (isAssetUrl(u)) {
                String r = Urls.resolve(u, u);
                if (r != null) {
                    out.add(Urls.stripFragment(r));
                }
            }
        }
        if (origin != null) {
            Matcher rr = ROOT_RELATIVE.matcher(t);
            while (rr.find()) {
                String ext = rr.group(2).toLowerCase(Locale.ROOT);
                if (!Mime.ASSET_EXTENSIONS.contains(ext)) {
                    continue;
                }
                String r = Urls.resolve(origin + "/", rr.group(1));
                if (r != null) {
                    out.add(Urls.stripFragment(r));
                }
            }
        }
        return out;
    }

    private static String trimTail(String u) {
        String s = u;
        while (!s.isEmpty() && ".,;:!*'".indexOf(s.charAt(s.length() - 1)) >= 0) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    private static boolean isAssetUrl(String u) {
        return Mime.ASSET_EXTENSIONS.contains(Urls.extension(u));
    }
}
