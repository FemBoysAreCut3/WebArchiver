package femboys.are.cute.webarchiver.web;

import femboys.are.cute.webarchiver.util.Mime;
import femboys.are.cute.webarchiver.util.Urls;
import femboys.are.cute.webarchiver.warc.Capture;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.HttpCookie;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPInputStream;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;

public final class HttpFetcher {

    public static final String DEFAULT_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0";
    private static final Set<String> RESTRICTED = Set.of("host", "connection", "content-length", "expect", "upgrade", "te", "http2-settings");

    private final HttpClient client;
    private final CookieManager cookies;
    private volatile String userAgent;
    private final List<String[]> extraHeaders;
    private final long maxBytes;

    public HttpFetcher(String userAgent, List<String[]> extraHeaders, long maxBytes) {
        this.cookies = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
        this.client = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(20))
                .cookieHandler(cookies)
                .proxy(ProxySelector.getDefault())
                .version(HttpClient.Version.HTTP_2)
                .build();
        this.userAgent = userAgent == null || userAgent.isBlank() ? DEFAULT_UA : userAgent;
        this.extraHeaders = extraHeaders == null ? List.of() : extraHeaders;
        this.maxBytes = maxBytes;
    }

    public String userAgent() {
        return userAgent;
    }

    public void userAgent(String ua) {
        this.userAgent = ua;
    }

    public void addCookie(String name, String value, String domain, String path, boolean secure) {
        try {
            HttpCookie c = new HttpCookie(name, value);
            String d = domain.startsWith(".") ? domain.substring(1) : domain;
            c.setDomain(domain);
            c.setPath(path == null || path.isEmpty() ? "/" : path);
            c.setSecure(secure);
            c.setVersion(0);
            cookies.getCookieStore().add(URI.create((secure ? "https://" : "http://") + d + "/"), c);
        } catch (Exception ignored) {
        }
    }

    public void loadNetscapeCookies(List<String> lines) {
        for (String line : lines) {
            String l = line.trim();
            boolean httpOnly = l.startsWith("#HttpOnly_");
            if (httpOnly) {
                l = l.substring(10);
            }
            if (l.isEmpty() || l.startsWith("#")) {
                continue;
            }
            String[] f = l.split("\t");
            if (f.length >= 7) {
                addCookie(f[5], f[6], f[0], f[2], f[3].equalsIgnoreCase("TRUE"));
            }
        }
    }

    public List<Capture> fetch(String url, String referer) throws IOException, InterruptedException {
        List<Capture> hops = new ArrayList<>();
        String current = url;
        for (int i = 0; i < 10; i++) {
            Capture c = single(current, referer, null);
            hops.add(c);
            if (!c.redirect()) {
                break;
            }
            String next = Urls.resolve(current, c.header("location"));
            if (next == null || next.equals(current)) {
                break;
            }
            referer = current;
            current = Urls.stripFragment(next);
        }
        return hops;
    }

    public Capture single(String url, String referer, Map<String, String> headers) throws IOException, InterruptedException {
        URI uri = Urls.uri(url);
        if (uri == null) {
            throw new IOException("invalid url");
        }
        HttpRequest.Builder b = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(60)).GET();
        List<String[]> sent = new ArrayList<>();
        put(b, sent, "User-Agent", userAgent);
        put(b, sent, "Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8");
        put(b, sent, "Accept-Language", "en-US,en;q=0.9");
        put(b, sent, "Accept-Encoding", "gzip, deflate");
        if (referer != null) {
            put(b, sent, "Referer", referer);
        }
        for (String[] h : extraHeaders) {
            put(b, sent, h[0], h[1]);
        }
        if (headers != null) {
            for (Map.Entry<String, String> e : headers.entrySet()) {
                put(b, sent, e.getKey(), e.getValue());
            }
        }
        HttpResponse<InputStream> resp = client.send(b.build(), HttpResponse.BodyHandlers.ofInputStream());
        Capture c = new Capture();
        c.url = url;
        c.date = Instant.now();
        c.status = resp.statusCode();
        c.requestHeaders.addAll(sent);
        resp.headers().map().forEach((k, vs) -> {
            if (!k.startsWith(":")) {
                for (String v : vs) {
                    c.responseHeaders.add(new String[]{k, v});
                }
            }
        });
        byte[] raw;
        try (InputStream in = resp.body()) {
            raw = readLimited(in);
        }
        String enc = resp.headers().firstValue("content-encoding").orElse("").toLowerCase(Locale.ROOT).trim();
        try {
            if (enc.equals("gzip") || enc.equals("x-gzip")) {
                raw = new GZIPInputStream(new ByteArrayInputStream(raw)).readAllBytes();
                c.decoded = true;
            } else if (enc.equals("deflate")) {
                raw = inflate(raw);
                c.decoded = true;
            } else {
                c.decoded = enc.isEmpty() || enc.equals("identity");
            }
        } catch (IOException e) {
            c.decoded = false;
        }
        c.body = raw;
        c.mime = Mime.base(resp.headers().firstValue("content-type").orElse(Mime.guess(url)));
        return c;
    }

    private static byte[] inflate(byte[] raw) throws IOException {
        try {
            return new InflaterInputStream(new ByteArrayInputStream(raw)).readAllBytes();
        } catch (IOException e) {
            return new InflaterInputStream(new ByteArrayInputStream(raw), new Inflater(true)).readAllBytes();
        }
    }

    private byte[] readLimited(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(16384);
        byte[] buf = new byte[65536];
        long total = 0;
        int r;
        while ((r = in.read(buf)) != -1) {
            total += r;
            if (total > maxBytes) {
                throw new IOException("too large");
            }
            out.write(buf, 0, r);
        }
        return out.toByteArray();
    }

    private static void put(HttpRequest.Builder b, List<String[]> sent, String name, String value) {
        if (RESTRICTED.contains(name.toLowerCase(Locale.ROOT))) {
            return;
        }
        try {
            b.setHeader(name, value);
            sent.removeIf(h -> h[0].equalsIgnoreCase(name));
            sent.add(new String[]{name, value});
        } catch (IllegalArgumentException ignored) {
        }
    }
}
