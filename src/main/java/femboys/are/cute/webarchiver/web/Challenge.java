package femboys.are.cute.webarchiver.web;

import femboys.are.cute.webarchiver.util.Mime;
import femboys.are.cute.webarchiver.warc.Capture;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Pattern;

public final class Challenge {

    public static final Pattern TITLE = Pattern.compile("just a moment|attention required|checking your browser|verify you are human|ddos-guard|please wait while we verify|security check|access denied|one more step", Pattern.CASE_INSENSITIVE);
    public static final String JS = "(function(){return !!document.querySelector('#challenge-form,#challenge-running,#cf-challenge-running,#challenge-stage,#challenge-error-text,#cf-wrapper #cf-error-details,#sucuri_cloudproxy_js,#ddg-captcha,#px-captcha')||/just a moment|attention required|checking your browser|verify you are human|ddos-guard|please wait while we verify|one more step/i.test(document.title)})()";

    private Challenge() {
    }

    public static boolean detect(Capture c) {
        if (c == null) {
            return false;
        }
        String mitigated = c.header("cf-mitigated");
        if (mitigated != null && mitigated.toLowerCase(Locale.ROOT).contains("challenge")) {
            return true;
        }
        if (!Mime.isHtml(c.contentType()) || c.body.length > 600_000) {
            return c.status == 429 && c.header("server") != null && c.header("server").toLowerCase(Locale.ROOT).contains("cloudflare");
        }
        String text = new String(c.body, StandardCharsets.UTF_8);
        String lower = text.toLowerCase(Locale.ROOT);
        if (lower.contains("/cdn-cgi/challenge-platform/") && (lower.contains("challenge-form") || lower.contains("cf-chl") || lower.contains("just a moment"))) {
            return true;
        }
        if (lower.contains("sucuri_cloudproxy_js") || lower.contains("ddos-guard.net/") || lower.contains("captcha-delivery.com") || lower.contains("px-captcha")) {
            return true;
        }
        if (c.status == 403 || c.status == 503 || c.status == 429) {
            Document d = Jsoup.parse(text);
            String title = d.title();
            if (TITLE.matcher(title).find()) {
                return true;
            }
            Element body = d.body();
            return body != null && body.text().length() < 300 && lower.contains("cloudflare");
        }
        return false;
    }

    public static boolean needsJavascript(String html) {
        Document d = Jsoup.parse(html);
        Element body = d.body();
        if (body == null) {
            return true;
        }
        int scripts = d.select("script[src], script[type=module]").size();
        for (String sel : new String[]{"#root", "#app", "#__next", "#__nuxt", "#svelte", "[data-reactroot]", "#q-app", "app-root"}) {
            Element e = body.selectFirst(sel);
            if (e != null && e.children().isEmpty() && e.text().isBlank()) {
                return true;
            }
        }
        Element copy = body.clone();
        copy.select("script, style, noscript, template, svg").remove();
        int text = copy.text().trim().length();
        int media = copy.select("img, video, picture, iframe, canvas").size();
        return scripts > 0 && text < 200 && media < 2;
    }
}
