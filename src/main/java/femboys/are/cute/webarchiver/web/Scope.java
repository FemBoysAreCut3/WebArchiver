package femboys.are.cute.webarchiver.web;

import femboys.are.cute.webarchiver.util.Urls;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

public final class Scope {

    public static final List<String> DEFAULT_EXCLUDES = List.of(
            "google-analytics\\.com", "googletagmanager\\.com", "doubleclick\\.net", "googlesyndication\\.com",
            "googleadservices\\.com", "adservice\\.google\\.", "google\\.com/recaptcha", "gstatic\\.com/recaptcha",
            "connect\\.facebook\\.net", "facebook\\.com/tr", "hotjar\\.(com|io)", "clarity\\.ms",
            "challenges\\.cloudflare\\.com", "/cdn-cgi/challenge-platform/", "/cdn-cgi/rum", "cloudflareinsights\\.com",
            "plausible\\.io/api", "sentry\\.io", "sentry-cdn\\.com", "segment\\.(io|com)", "mixpanel\\.com",
            "amplitude\\.com", "fullstory\\.com", "newrelic\\.com", "nr-data\\.net", "scorecardresearch\\.com",
            "quantserve\\.com", "criteo\\.(com|net)", "taboola\\.com", "outbrain\\.com", "^https?://schema\\.org",
            "^https?://www\\.w3\\.org", "^https?://purl\\.org", "^https?://ogp\\.me"
    );

    private final String rootHost;
    private final String pathPrefix;
    private final boolean subdomains;
    private final List<Pattern> includes = new ArrayList<>();
    private final List<Pattern> excludes = new ArrayList<>();

    public Scope(String startUrl, boolean subdomains, boolean stayUnderPath, List<String> include, List<String> exclude) {
        this.rootHost = Urls.stripWww(Urls.host(startUrl));
        this.subdomains = subdomains;
        if (stayUnderPath) {
            String p = Urls.path(startUrl);
            int slash = p.lastIndexOf('/');
            this.pathPrefix = slash >= 0 ? p.substring(0, slash + 1) : "/";
        } else {
            this.pathPrefix = "/";
        }
        for (String s : include) {
            if (!s.isBlank()) {
                includes.add(Pattern.compile(s.trim(), Pattern.CASE_INSENSITIVE));
            }
        }
        for (String s : exclude) {
            if (!s.isBlank()) {
                excludes.add(Pattern.compile(s.trim(), Pattern.CASE_INSENSITIVE));
            }
        }
    }

    public boolean excluded(String url) {
        for (Pattern p : excludes) {
            if (p.matcher(url).find()) {
                return true;
            }
        }
        return false;
    }

    public boolean onSite(String url) {
        String h = Urls.stripWww(Urls.host(url));
        if (h.equals(rootHost)) {
            return true;
        }
        return subdomains && h.endsWith("." + rootHost);
    }

    public boolean allowPage(String url) {
        if (!Urls.isHttp(url) || excluded(url) || !onSite(url)) {
            return false;
        }
        if (!Urls.path(url).startsWith(pathPrefix)) {
            return false;
        }
        String ext = Urls.extension(url);
        if (!ext.isEmpty() && femboys.are.cute.webarchiver.util.Mime.ASSET_EXTENSIONS.contains(ext) && !ext.equals("xml") && !ext.equals("txt")) {
            return false;
        }
        if (includes.isEmpty()) {
            return true;
        }
        for (Pattern p : includes) {
            if (p.matcher(url).find()) {
                return true;
            }
        }
        return false;
    }

    public boolean allowAsset(String url) {
        return Urls.isHttp(url) && !excluded(url);
    }
}
