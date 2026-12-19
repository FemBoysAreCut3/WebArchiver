package femboys.are.cute.webarchiver.web;

import femboys.are.cute.webarchiver.util.Urls;
import org.jsoup.nodes.DataNode;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class Rewriter {

    public interface Mapper {
        String map(String absoluteUrl, boolean page);
    }

    static final Pattern CSS_URL = Pattern.compile("url\\(\\s*(?:\"([^\"]*)\"|'([^']*)'|([^)'\"\\s]*))\\s*\\)", Pattern.CASE_INSENSITIVE);
    static final Pattern CSS_IMPORT = Pattern.compile("@import\\s+(\"([^\"]*)\"|'([^']*)')", Pattern.CASE_INSENSITIVE);
    static final String[] URL_ATTRS = {"src", "data-src", "data-original", "data-lazy-src", "data-lazy", "data-bg",
            "data-background", "data-background-image", "data-image", "data-poster", "poster", "background", "data-href"};
    static final String[] SRCSET_ATTRS = {"srcset", "data-srcset", "data-lazy-srcset"};
    static final String[] META_URL = {"og:image", "og:image:url", "og:image:secure_url", "og:video", "og:audio",
            "twitter:image", "twitter:image:src", "msapplication-tileimage", "thumbnail", "image"};

    private Rewriter() {
    }

    public static String effectiveBase(Document doc, String pageUrl) {
        Element base = doc.selectFirst("base[href]");
        if (base != null) {
            String b = Urls.resolve(pageUrl, base.attr("href"));
            if (b != null) {
                return b;
            }
        }
        return pageUrl;
    }

    private static String mapRef(String base, String ref, Mapper m, boolean page) {
        if (ref == null || Urls.isSkippable(ref)) {
            return null;
        }
        String abs = Urls.resolve(base, ref);
        if (abs == null) {
            return null;
        }
        String frag = Urls.fragment(abs);
        String mapped = m.map(Urls.stripFragment(abs), page);
        if (mapped == null) {
            return null;
        }
        return mapped + frag;
    }

    public static void rewriteHtml(Document doc, String pageUrl, Mapper m, boolean stripScripts) {
        String base = effectiveBase(doc, pageUrl);
        doc.select("base").remove();
        doc.select("meta[http-equiv]").forEach(e -> {
            String he = e.attr("http-equiv").toLowerCase(Locale.ROOT);
            if (he.equals("content-security-policy") || he.equals("content-security-policy-report-only")) {
                e.remove();
            } else if (he.equals("refresh")) {
                String content = e.attr("content");
                Matcher mm = Pattern.compile("(?i)^(\\s*\\d+\\s*[;,]\\s*url\\s*=\\s*)(['\"]?)(.*?)\\2\\s*$").matcher(content);
                if (mm.find()) {
                    String r = mapRef(base, mm.group(3), m, true);
                    if (r != null) {
                        e.attr("content", mm.group(1) + r);
                    }
                }
            }
        });
        if (stripScripts) {
            doc.select("script").remove();
            doc.select("link[rel~=(?i)(preload|modulepreload)][as=script]").remove();
            doc.select("link[rel~=(?i)modulepreload]").remove();
            for (Element el : doc.getAllElements()) {
                el.attributes().asList().stream().filter(a -> a.getKey().toLowerCase(Locale.ROOT).startsWith("on")).toList()
                        .forEach(a -> el.removeAttr(a.getKey()));
            }
        }
        for (Element el : doc.select("[integrity]")) {
            el.removeAttr("integrity");
        }
        for (Element el : doc.select("link[crossorigin],script[crossorigin],img[crossorigin],video[crossorigin],audio[crossorigin]")) {
            el.removeAttr("crossorigin");
        }
        for (Element el : doc.select("a[href], area[href]")) {
            String r = mapRef(base, el.attr("href"), m, true);
            if (r != null) {
                el.attr("href", r);
            }
        }
        for (Element el : doc.select("iframe[src], frame[src]")) {
            String r = mapRef(base, el.attr("src"), m, true);
            if (r != null) {
                el.attr("src", r);
            }
        }
        for (Element el : doc.select("form[action]")) {
            String r = mapRef(base, el.attr("action"), m, true);
            if (r != null) {
                el.attr("action", r);
            }
        }
        for (Element el : doc.select("link[href]")) {
            String r = mapRef(base, el.attr("href"), m, false);
            if (r != null) {
                el.attr("href", r);
            }
        }
        for (String attr : URL_ATTRS) {
            for (Element el : doc.select("[" + attr + "]")) {
                if (attr.equals("src") && (el.tagName().equals("iframe") || el.tagName().equals("frame"))) {
                    continue;
                }
                String v = el.attr(attr);
                if (!attr.equals("src") && !attr.equals("poster") && !attr.equals("background") && !looksLikeUrl(v)) {
                    continue;
                }
                String r = mapRef(base, v, m, false);
                if (r != null) {
                    el.attr(attr, r);
                }
            }
        }
        for (String attr : SRCSET_ATTRS) {
            for (Element el : doc.select("[" + attr + "]")) {
                el.attr(attr, rewriteSrcset(el.attr(attr), base, m));
            }
        }
        for (Element el : doc.select("object[data]")) {
            String r = mapRef(base, el.attr("data"), m, false);
            if (r != null) {
                el.attr("data", r);
            }
        }
        for (Element el : doc.select("image, use, feImage")) {
            for (String a : new String[]{"href", "xlink:href"}) {
                if (el.hasAttr(a) && !el.attr(a).startsWith("#")) {
                    String r = mapRef(base, el.attr(a), m, false);
                    if (r != null) {
                        el.attr(a, r);
                    }
                }
            }
        }
        for (Element el : doc.select("meta[content]")) {
            String key = (el.attr("property") + el.attr("name") + el.attr("itemprop")).toLowerCase(Locale.ROOT);
            for (String k : META_URL) {
                if (key.equals(k)) {
                    String r = mapRef(base, el.attr("content"), m, false);
                    if (r != null) {
                        el.attr("content", r);
                    }
                    break;
                }
            }
        }
        for (Element el : doc.select("[style]")) {
            el.attr("style", rewriteCss(el.attr("style"), base, m));
        }
        for (Element el : doc.select("style")) {
            for (Node n : el.childNodes()) {
                if (n instanceof DataNode dn) {
                    dn.setWholeData(rewriteCss(dn.getWholeData(), base, m));
                }
            }
        }
    }

    static boolean looksLikeUrl(String v) {
        if (v == null) {
            return false;
        }
        String s = v.trim();
        if (s.isEmpty() || s.contains(" ") || s.startsWith("{") || s.startsWith("[")) {
            return false;
        }
        return s.startsWith("/") || s.startsWith("http") || s.startsWith("./") || s.startsWith("../") || s.matches("^[\\w\\-./%]+\\.[a-zA-Z0-9]{2,5}(\\?.*)?$");
    }

    public static String rewriteSrcset(String value, String base, Mapper m) {
        StringBuilder out = new StringBuilder();
        int i = 0;
        int n = value.length();
        while (i < n) {
            while (i < n && (Character.isWhitespace(value.charAt(i)) || value.charAt(i) == ',')) {
                i++;
            }
            if (i >= n) {
                break;
            }
            int start = i;
            while (i < n && !Character.isWhitespace(value.charAt(i))) {
                i++;
            }
            String url = value.substring(start, i);
            boolean endComma = false;
            while (url.endsWith(",")) {
                url = url.substring(0, url.length() - 1);
                endComma = true;
            }
            String descriptor = "";
            if (!endComma) {
                int ds = i;
                int depth = 0;
                while (i < n) {
                    char c = value.charAt(i);
                    if (c == '(') {
                        depth++;
                    } else if (c == ')') {
                        depth--;
                    } else if (c == ',' && depth <= 0) {
                        break;
                    }
                    i++;
                }
                descriptor = value.substring(ds, i).trim();
            }
            String r = mapRef(base, url, m, false);
            if (out.length() > 0) {
                out.append(", ");
            }
            out.append(r != null ? r : url);
            if (!descriptor.isEmpty()) {
                out.append(' ').append(descriptor);
            }
        }
        return out.toString();
    }

    public static String rewriteCss(String css, String base, Mapper m) {
        Matcher mu = CSS_URL.matcher(css);
        StringBuilder sb = new StringBuilder();
        while (mu.find()) {
            String ref = mu.group(1) != null ? mu.group(1) : mu.group(2) != null ? mu.group(2) : mu.group(3);
            String r = mapRef(base, ref, m, false);
            mu.appendReplacement(sb, Matcher.quoteReplacement(r == null ? mu.group() : "url(\"" + r.replace("\"", "%22") + "\")"));
        }
        mu.appendTail(sb);
        Matcher mi = CSS_IMPORT.matcher(sb.toString());
        StringBuilder sb2 = new StringBuilder();
        while (mi.find()) {
            String ref = mi.group(2) != null ? mi.group(2) : mi.group(3);
            String r = mapRef(base, ref, m, false);
            mi.appendReplacement(sb2, Matcher.quoteReplacement(r == null ? mi.group() : "@import \"" + r.replace("\"", "%22") + "\""));
        }
        mi.appendTail(sb2);
        return sb2.toString();
    }
}
