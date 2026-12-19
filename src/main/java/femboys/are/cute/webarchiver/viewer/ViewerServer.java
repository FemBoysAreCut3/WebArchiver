package femboys.are.cute.webarchiver.viewer;

import com.google.gson.Gson;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import femboys.are.cute.webarchiver.util.Mime;
import femboys.are.cute.webarchiver.util.Timestamps;
import femboys.are.cute.webarchiver.util.Urls;
import femboys.are.cute.webarchiver.warc.WarcReader;
import femboys.are.cute.webarchiver.web.Rewriter;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class ViewerServer {

    private static final Pattern WEB = Pattern.compile("^/web/(\\d{1,14}|\\*)([a-z]{2}_)?/(.*)$");
    private static final Gson GSON = new Gson();
    private static final String CSS = "body{margin:0;font:15px/1.5 system-ui,-apple-system,Segoe UI,Roboto,sans-serif;background:#0f1115;color:#e6e6e6}"
            + "a{color:#8ab4ff;text-decoration:none}a:hover{text-decoration:underline}header{padding:18px 28px;background:#161922;border-bottom:1px solid #262b36;display:flex;gap:18px;align-items:center;flex-wrap:wrap}"
            + "header h1{font-size:19px;margin:0}header h1 a{color:#fff}form{display:flex;gap:8px;flex:1;min-width:260px}input{flex:1;background:#0f1115;border:1px solid #2f3542;color:#fff;border-radius:8px;padding:8px 12px;font-size:14px}"
            + "button{background:#3b6cf6;color:#fff;border:0;border-radius:8px;padding:8px 16px;cursor:pointer;font-size:14px}main{padding:24px 28px;max-width:1200px}"
            + "h2{font-size:17px;margin:26px 0 10px;color:#fff}table{width:100%;border-collapse:collapse}td,th{padding:8px 10px;border-bottom:1px solid #222733;text-align:left;font-size:14px;vertical-align:top}"
            + "th{color:#9aa3b2;font-weight:500}.tag{display:inline-block;padding:1px 8px;border-radius:99px;font-size:12px;background:#24304a;color:#9cc0ff}.tag.w{background:#3a2a19;color:#ffbe7a}"
            + ".muted{color:#8a93a3}.year{margin-top:18px}.caps{display:flex;flex-wrap:wrap;gap:6px}.caps a{background:#1b2030;border:1px solid #2a3142;padding:4px 10px;border-radius:6px;font-size:13px}"
            + ".url{word-break:break-all}";

    private final ArchiveIndex index;
    private final HttpServer server;
    private final int port;

    public ViewerServer(Path root, int port) throws IOException {
        this.index = new ArchiveIndex(root);
        this.server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        this.server.setExecutor(Executors.newFixedThreadPool(12, r -> {
            Thread t = new Thread(r, "viewer");
            t.setDaemon(true);
            return t;
        }));
        this.server.createContext("/", this::handle);
        this.port = server.getAddress().getPort();
    }

    public void start() {
        server.start();
    }

    public void stop() {
        server.stop(0);
    }

    public int port() {
        return port;
    }

    public String base() {
        return "http://127.0.0.1:" + port + "/";
    }

    public static String replayUrl(int port, String ts, String url) {
        return "http://127.0.0.1:" + port + "/web/" + ts + "/" + url;
    }

    private void handle(HttpExchange ex) throws IOException {
        try {
            String rawPath = ex.getRequestURI().getRawPath();
            String rawQuery = ex.getRequestURI().getRawQuery();
            if (rawPath.equals("/")) {
                html(ex, 200, indexPage());
                return;
            }
            if (rawPath.equals("/_wa/search")) {
                String q = param(rawQuery, "url");
                if (q == null || q.isBlank()) {
                    redirect(ex, "/");
                    return;
                }
                redirect(ex, "/web/*/" + q.trim());
                return;
            }
            if (rawPath.startsWith("/_wa/files/")) {
                serveFile(ex, rawPath.substring("/_wa/files/".length()));
                return;
            }
            if (rawPath.startsWith("/web/")) {
                String full = rawPath + (rawQuery == null ? "" : "?" + rawQuery);
                Matcher m = WEB.matcher(full);
                if (m.matches()) {
                    String url = fixUrl(m.group(3));
                    if (m.group(1).equals("*")) {
                        html(ex, 200, calendarPage(url));
                    } else {
                        replay(ex, m.group(1), m.group(2) == null ? "" : m.group(2), url);
                    }
                    return;
                }
            }
            String referer = ex.getRequestHeaders().getFirst("Referer");
            if (referer != null) {
                Matcher rm = Pattern.compile("^https?://[^/]+/web/(\\d{1,14})[a-z_]*/(.*)$").matcher(referer);
                if (rm.matches()) {
                    String base = fixUrl(rm.group(2));
                    String abs = Urls.resolve(base, rawPath + (rawQuery == null ? "" : "?" + rawQuery));
                    if (abs != null) {
                        redirect(ex, "/web/" + rm.group(1) + "/" + abs);
                        return;
                    }
                }
            }
            html(ex, 404, page("Not found", "<p>Nothing here.</p>"));
        } catch (Exception e) {
            try {
                html(ex, 500, page("Error", "<p>" + esc(String.valueOf(e.getMessage())) + "</p>"));
            } catch (Exception ignored) {
            }
        } finally {
            ex.close();
        }
    }

    private static String fixUrl(String u) {
        String s = u;
        if (s.matches("^https?:/[^/].*")) {
            s = s.replaceFirst(":/", "://");
        }
        if (!s.matches("^[a-zA-Z][a-zA-Z0-9+.-]*://.*")) {
            s = "http://" + s;
        }
        return s;
    }

    private static String param(String rawQuery, String name) {
        if (rawQuery == null) {
            return null;
        }
        for (String kv : rawQuery.split("&")) {
            int i = kv.indexOf('=');
            String k = i >= 0 ? kv.substring(0, i) : kv;
            if (k.equals(name)) {
                return URLDecoder.decode(i >= 0 ? kv.substring(i + 1) : "", StandardCharsets.UTF_8);
            }
        }
        return null;
    }

    private void replay(HttpExchange ex, String ts, String mod, String url) throws IOException {
        boolean rendered = mod.equals("dm_");
        boolean raw = mod.equals("id_");
        ArchiveIndex.Hit hit = index.closest(url, ts, rendered);
        if (hit == null && rendered) {
            hit = index.closest(url, ts, false);
            rendered = false;
        }
        if (hit == null) {
            html(ex, 404, page("Not archived", "<p class=\"url\">" + esc(url) + " is not in the archive.</p><p><a href=\"/web/*/"
                    + escAttr(url) + "\">Search captures</a> &middot; <a href=\"" + escAttr(url) + "\" target=\"_blank\" rel=\"noopener\">Open live</a></p>"));
            return;
        }
        String hitTs = hit.entry().timestamp();
        if (!hitTs.equals(Timestamps.pad(ts))) {
            redirect(ex, "/web/" + hitTs + mod + "/" + hit.entry().original());
            return;
        }
        WarcReader.Record rec = WarcReader.read(hit.warc(), hit.entry().offset(), hit.entry().length());
        int status = rec.status();
        if (status >= 300 && status < 400 && !raw) {
            String loc = rec.header("location");
            String abs = loc == null ? null : Urls.resolve(hit.entry().original(), loc);
            if (abs != null) {
                redirect(ex, "/web/" + hitTs + "/" + abs);
                return;
            }
        }
        String ct = rec.header("content-type");
        if (ct == null || ct.isBlank()) {
            ct = hit.entry().mime().equals("unk") ? Mime.guess(url) : hit.entry().mime();
        }
        String mime = Mime.base(ct);
        String original = hit.entry().original();
        byte[] body = rec.body();
        ex.getResponseHeaders().set("X-Archive-Timestamp", hitTs);
        ex.getResponseHeaders().set("Cache-Control", "no-cache");
        if (raw) {
            send(ex, status, ct, body);
            return;
        }
        Rewriter.Mapper mapper = (abs, isPage) -> "/web/" + hitTs + "/" + abs;
        if (Mime.isHtml(mime)) {
            Charset cs = Mime.charset(ct);
            Document doc = Jsoup.parse(new ByteArrayInputStream(body), cs == null ? null : cs.name(), original);
            Rewriter.rewriteHtml(doc, original, mapper, false);
            Element head = doc.head();
            head.prependElement("script").appendChild(new org.jsoup.nodes.DataNode(shim(hitTs, original)));
            boolean hasRendered = index.closest(original, hitTs, true) != null;
            doc.body().appendElement("script").appendChild(new org.jsoup.nodes.DataNode(banner(hitTs, original, rendered, hasRendered)));
            doc.charset(StandardCharsets.UTF_8);
            send(ex, status, "text/html; charset=utf-8", doc.outerHtml().getBytes(StandardCharsets.UTF_8));
            return;
        }
        if (Mime.isCss(mime, original)) {
            Charset cs = Mime.charset(ct);
            String css = new String(body, cs == null ? StandardCharsets.UTF_8 : cs);
            send(ex, status, "text/css; charset=utf-8", Rewriter.rewriteCss(css, original, mapper).getBytes(StandardCharsets.UTF_8));
            return;
        }
        String range = ex.getRequestHeaders().getFirst("Range");
        if (range != null && status == 200 && range.startsWith("bytes=")) {
            Matcher rm = Pattern.compile("bytes=(\\d*)-(\\d*)").matcher(range.trim());
            if (rm.matches() && body.length > 0) {
                long start = rm.group(1).isEmpty() ? Math.max(0, body.length - Long.parseLong(rm.group(2))) : Long.parseLong(rm.group(1));
                long end = rm.group(1).isEmpty() || rm.group(2).isEmpty() ? body.length - 1 : Math.min(body.length - 1, Long.parseLong(rm.group(2)));
                if (start <= end && start < body.length) {
                    byte[] part = new byte[(int) (end - start + 1)];
                    System.arraycopy(body, (int) start, part, 0, part.length);
                    ex.getResponseHeaders().set("Content-Range", "bytes " + start + "-" + end + "/" + body.length);
                    ex.getResponseHeaders().set("Accept-Ranges", "bytes");
                    send(ex, 206, ct, part);
                    return;
                }
            }
        }
        ex.getResponseHeaders().set("Accept-Ranges", "bytes");
        send(ex, status, ct, body);
    }

    private static String shim(String ts, String base) {
        return "(function(){var T=" + GSON.toJson(ts) + ",B=" + GSON.toJson(base) + ",P=location.origin+'/web/'+T+'/';"
                + "function rw(u){if(u==null)return u;if(typeof u!=='string'){try{u=String(u)}catch(e){return u}}"
                + "if(/^(data:|blob:|javascript:|about:|mailto:|tel:|#)/i.test(u))return u;"
                + "if(u.indexOf(location.origin+'/web/')===0||u.indexOf('/web/')===0||u.indexOf('/_wa/')===0)return u;"
                + "try{var a=new URL(u,B);if(a.protocol!=='http:'&&a.protocol!=='https:')return u;return P+a.href}catch(e){return u}}"
                + "window.__waRewrite=rw;"
                + "var of=window.fetch;if(of){window.fetch=function(i,o){try{if(typeof Request!=='undefined'&&i instanceof Request){i=new Request(rw(i.url),i)}else{i=rw(i)}}catch(e){}return of.call(this,i,o)}}"
                + "var ox=XMLHttpRequest.prototype.open;XMLHttpRequest.prototype.open=function(){var a=Array.prototype.slice.call(arguments);a[1]=rw(a[1]);return ox.apply(this,a)};"
                + "function hook(C,p){if(!C)return;var d=Object.getOwnPropertyDescriptor(C.prototype,p);if(!d||!d.set)return;"
                + "Object.defineProperty(C.prototype,p,{configurable:true,enumerable:d.enumerable,get:d.get,set:function(v){d.set.call(this,rw(v))}})}"
                + "hook(window.HTMLImageElement,'src');hook(window.HTMLScriptElement,'src');hook(window.HTMLLinkElement,'href');"
                + "hook(window.HTMLMediaElement,'src');hook(window.HTMLSourceElement,'src');hook(window.HTMLIFrameElement,'src');"
                + "hook(window.HTMLEmbedElement,'src');hook(window.HTMLTrackElement,'src');hook(window.HTMLAnchorElement,'href');"
                + "var sa=Element.prototype.setAttribute;Element.prototype.setAttribute=function(n,v){var l=String(n).toLowerCase();"
                + "if(l==='src'||l==='href'||l==='poster'||l==='data'||l==='action'||l==='xlink:href')v=rw(v);return sa.call(this,n,v)};"
                + "var ow=window.open;window.open=function(){var a=Array.prototype.slice.call(arguments);if(a[0])a[0]=rw(a[0]);return ow.apply(this,a)};"
                + "['pushState','replaceState'].forEach(function(m){var o=history[m];history[m]=function(s,t,u){if(u!=null){try{u=rw(u)}catch(e){}}return o.call(this,s,t,u)}});"
                + "if(window.Worker){var W=window.Worker;window.Worker=function(u,o){return new W(rw(u),o)};window.Worker.prototype=W.prototype}"
                + "if(navigator.sendBeacon){navigator.sendBeacon=function(){return true}}"
                + "if(navigator.serviceWorker){try{navigator.serviceWorker.register=function(){return Promise.reject(new Error('disabled'))}}catch(e){}}"
                + "})();";
    }

    private static String banner(String ts, String url, boolean rendered, boolean hasRendered) {
        String alt = "";
        if (hasRendered) {
            alt = rendered ? "<a href=\"/web/" + ts + "/" + escAttr(url) + "\">Original</a>"
                    : "<a href=\"/web/" + ts + "dm_/" + escAttr(url) + "\">Rendered</a>";
        }
        String html = "<style>:host{all:initial}.b{position:fixed;left:12px;bottom:12px;z-index:2147483647;display:flex;align-items:center;gap:10px;"
                + "background:rgba(17,20,28,.94);color:#e8e8e8;font:12px/1.4 system-ui,-apple-system,Segoe UI,Roboto,sans-serif;padding:7px 12px;"
                + "border-radius:999px;box-shadow:0 4px 18px rgba(0,0,0,.35);border:1px solid #2c3242;max-width:calc(100vw - 24px)}"
                + ".b a{color:#8ab4ff;text-decoration:none}.b a:hover{text-decoration:underline}.l{font-weight:600;color:#fff!important}"
                + ".u{max-width:340px;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;color:#aab2c0}.x{background:none;border:0;color:#aab2c0;cursor:pointer;font-size:15px;padding:0 2px}</style>"
                + "<div class=\"b\"><a class=\"l\" href=\"/\">WebArchiver</a><span>" + esc(Timestamps.pretty(ts)) + "</span>"
                + "<span class=\"u\" title=\"" + escAttr(url) + "\">" + esc(url) + "</span>"
                + "<a href=\"/web/*/" + escAttr(url) + "\">Captures</a>" + alt
                + "<a href=\"" + escAttr(url) + "\" target=\"_blank\" rel=\"noopener\">Live</a><button class=\"x\" title=\"Hide\">&times;</button></div>";
        return "(function(){if(window.top!==window)return;function go(){if(document.getElementById('__wa_banner'))return;var h=document.createElement('div');h.id='__wa_banner';"
                + "var s=h.attachShadow({mode:'closed'});s.innerHTML=" + GSON.toJson(html) + ";s.querySelector('.x').onclick=function(){h.remove()};"
                + "document.documentElement.appendChild(h)}if(document.readyState==='loading')document.addEventListener('DOMContentLoaded',go);else go()})();";
    }

    private String indexPage() {
        List<ArchiveIndex.SnapshotInfo> snaps = index.snapshots();
        StringBuilder sb = new StringBuilder();
        if (snaps.isEmpty()) {
            sb.append("<p class=\"muted\">The archive in ").append(esc(index.root().toAbsolutePath().toString())).append(" is empty.</p>");
        }
        Map<String, List<ArchiveIndex.SnapshotInfo>> byHost = new LinkedHashMap<>();
        for (ArchiveIndex.SnapshotInfo s : snaps) {
            byHost.computeIfAbsent(s.host(), k -> new ArrayList<>()).add(s);
        }
        for (Map.Entry<String, List<ArchiveIndex.SnapshotInfo>> e : byHost.entrySet()) {
            sb.append("<h2>").append(esc(e.getKey())).append("</h2><table><tr><th>Snapshot</th><th>Source</th><th>Start page</th><th>Resources</th><th></th></tr>");
            for (ArchiveIndex.SnapshotInfo s : e.getValue()) {
                String ts = Timestamps.valid(s.timestamp()) ? s.timestamp() : s.name();
                String url = s.url().isEmpty() ? "http://" + s.host() + "/" : s.url();
                sb.append("<tr><td><a href=\"/web/").append(escAttr(Timestamps.pad(ts))).append("/").append(escAttr(url)).append("\">")
                        .append(esc(Timestamps.pretty(ts))).append("</a></td><td>")
                        .append(s.source().equals("wayback") ? "<span class=\"tag w\">Wayback Machine</span>" : "<span class=\"tag\">Live capture</span>")
                        .append("</td><td class=\"url\">").append(esc(url)).append("</td><td>").append(s.resources()).append("</td><td>");
                sb.append("<a href=\"/web/*/").append(escAttr(Urls.hostWithPort(url).replace('_', ':'))).append("/*\">All URLs</a>");
                if (s.hasMirror()) {
                    String rel = index.root().relativize(s.dir().resolve("mirror").resolve("index.html")).toString().replace('\\', '/');
                    sb.append(" &middot; <a href=\"/_wa/files/").append(escAttr(rel)).append("\">Offline mirror</a>");
                }
                sb.append("</td></tr>");
            }
            sb.append("</table>");
        }
        return page("Archive", sb.toString());
    }

    private String calendarPage(String url) {
        StringBuilder sb = new StringBuilder();
        String display = url.replaceFirst("^http://", "");
        if (url.endsWith("*")) {
            String prefix = url.substring(0, url.length() - 1);
            List<String> urls = index.urlsWithPrefix(prefix, 5000);
            sb.append("<h2>").append(urls.size()).append(urls.size() >= 5000 ? "+" : "").append(" URLs under ").append(esc(prefix.replaceFirst("^http://", ""))).append("</h2><table>");
            for (String u : urls) {
                sb.append("<tr><td class=\"url\"><a href=\"/web/*/").append(escAttr(u)).append("\">").append(esc(u)).append("</a></td></tr>");
            }
            sb.append("</table>");
            return page("URLs", sb.toString());
        }
        List<ArchiveIndex.Hit> hits = index.captures(url);
        if (hits.isEmpty()) {
            List<String> urls = index.urlsWithPrefix(url, 200);
            sb.append("<p>No captures of <span class=\"url\">").append(esc(display)).append("</span>.</p>");
            if (!urls.isEmpty()) {
                sb.append("<h2>Similar URLs</h2><table>");
                for (String u : urls) {
                    sb.append("<tr><td class=\"url\"><a href=\"/web/*/").append(escAttr(u)).append("\">").append(esc(u)).append("</a></td></tr>");
                }
                sb.append("</table>");
            }
            return page("Captures", sb.toString());
        }
        sb.append("<h2 class=\"url\">").append(hits.size()).append(" captures of ").append(esc(display)).append("</h2>");
        String year = null;
        List<ArchiveIndex.Hit> sorted = new ArrayList<>(hits);
        sorted.sort((a, b) -> b.entry().timestamp().compareTo(a.entry().timestamp()));
        for (ArchiveIndex.Hit h : sorted) {
            String y = h.entry().timestamp().substring(0, 4);
            if (!y.equals(year)) {
                if (year != null) {
                    sb.append("</div>");
                }
                sb.append("<div class=\"year\"><h2>").append(y).append("</h2></div><div class=\"caps\">");
                year = y;
            }
            sb.append("<a href=\"/web/").append(h.entry().timestamp()).append("/").append(escAttr(h.entry().original())).append("\" title=\"")
                    .append(escAttr(h.entry().status() + " " + h.entry().mime())).append("\">").append(esc(Timestamps.pretty(h.entry().timestamp())))
                    .append(h.entry().statusCode() == 200 ? "" : " &middot; " + esc(h.entry().status())).append("</a>");
        }
        if (year != null) {
            sb.append("</div>");
        }
        return page("Captures", sb.toString());
    }

    private void serveFile(HttpExchange ex, String rel) throws IOException {
        String decoded = URLDecoder.decode(rel.replace("+", "%2B"), StandardCharsets.UTF_8);
        Path root = index.root().toAbsolutePath().normalize();
        Path p = root.resolve(decoded).normalize();
        if (!p.startsWith(root) || !Files.isRegularFile(p)) {
            if (p.startsWith(root) && Files.isDirectory(p) && Files.isRegularFile(p.resolve("index.html"))) {
                p = p.resolve("index.html");
            } else {
                html(ex, 404, page("Not found", "<p>File not found.</p>"));
                return;
            }
        }
        String name = p.getFileName().toString();
        String ct = Mime.guess("http://x/" + name);
        if (ct.startsWith("text/") || ct.contains("javascript") || ct.contains("json")) {
            ct += "; charset=utf-8";
        }
        send(ex, 200, ct, Files.readAllBytes(p));
    }

    private static String page(String title, String content) {
        return "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><title>"
                + esc(title) + " - WebArchiver</title><style>" + CSS + "</style></head><body><header><h1><a href=\"/\">WebArchiver</a></h1>"
                + "<form action=\"/_wa/search\"><input name=\"url\" placeholder=\"Search a URL, e.g. example.com/page or example.com/*\"><button>Search</button></form></header><main>"
                + content + "</main></body></html>";
    }

    static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    static String escAttr(String s) {
        return esc(s).replace("\"", "&quot;").replace("'", "&#39;");
    }

    private static void redirect(HttpExchange ex, String location) throws IOException {
        ex.getResponseHeaders().set("Location", location);
        ex.sendResponseHeaders(302, -1);
    }

    private static void html(HttpExchange ex, int status, String html) throws IOException {
        send(ex, status, "text/html; charset=utf-8", html.getBytes(StandardCharsets.UTF_8));
    }

    private static void send(HttpExchange ex, int status, String type, byte[] body) throws IOException {
        ex.getResponseHeaders().set("Content-Type", type);
        boolean noBody = ex.getRequestMethod().equalsIgnoreCase("HEAD") || status == 204 || status == 304;
        ex.sendResponseHeaders(status, noBody ? -1 : (body.length == 0 ? -1 : body.length));
        if (!noBody && body.length > 0) {
            try (OutputStream os = ex.getResponseBody()) {
                os.write(body);
            }
        }
    }
}
