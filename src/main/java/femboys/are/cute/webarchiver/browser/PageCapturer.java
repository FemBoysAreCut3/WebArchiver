package femboys.are.cute.webarchiver.browser;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import femboys.are.cute.webarchiver.util.Mime;
import femboys.are.cute.webarchiver.util.Urls;
import femboys.are.cute.webarchiver.warc.Capture;
import femboys.are.cute.webarchiver.web.Challenge;
import femboys.are.cute.webarchiver.web.Scope;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

public final class PageCapturer implements CdpConnection.EventListener {

    public static final class Result {
        public String requestedUrl;
        public String finalUrl;
        public String title = "";
        public String dom;
        public String error;
        public int status;
        public boolean challenge;
        public final List<String> links = new ArrayList<>();
        public final List<Capture> captures = new ArrayList<>();
        public final Set<String> missing = new LinkedHashSet<>();
    }

    private static final String SCROLL_JS = "(async()=>{const d=m=>new Promise(r=>setTimeout(r,m));let y=0,s=0;const t=Date.now();"
            + "while(Date.now()-t<9000){const h=Math.max(document.body?document.body.scrollHeight:0,document.documentElement.scrollHeight);"
            + "y+=Math.max(300,innerHeight*0.8);scrollTo(0,y);await d(160);if(y>=h){if(++s>3)break}else s=0}scrollTo(0,0);return true})()";
    private static final String INFO_JS = "JSON.stringify({u:location.href,t:document.title,c:" + Challenge.JS + ","
            + "h:(document.doctype?new XMLSerializer().serializeToString(document.doctype)+'\\n':'')+document.documentElement.outerHTML,"
            + "l:Array.from(document.querySelectorAll('a[href],area[href],iframe[src],frame[src]')).map(e=>e.href||e.src).filter(x=>typeof x==='string')})";

    private final BrowserSession browser;
    private final Scope scope;
    private final Map<String, JsonObject> requests = new ConcurrentHashMap<>();
    private final Map<String, JsonObject> responses = new ConcurrentHashMap<>();
    private final List<CompletableFuture<Void>> bodyTasks = Collections.synchronizedList(new ArrayList<>());
    private final List<Capture> captures = Collections.synchronizedList(new ArrayList<>());
    private final Set<String> missing = Collections.synchronizedSet(new LinkedHashSet<>());
    private final AtomicInteger inflight = new AtomicInteger();
    private volatile long lastActivity = System.currentTimeMillis();
    private volatile CompletableFuture<Void> loaded = new CompletableFuture<>();
    private volatile boolean recording;

    public PageCapturer(BrowserSession browser, Scope scope) {
        this.browser = browser;
        this.scope = scope;
        browser.connection().addListener(this);
    }

    @Override
    public void onEvent(String method, JsonObject params, String sessionId) {
        if (sessionId == null || !sessionId.equals(browser.sessionId())) {
            return;
        }
        switch (method) {
            case "Page.loadEventFired" -> loaded.complete(null);
            case "Network.requestWillBeSent" -> onRequest(params);
            case "Network.responseReceived" -> {
                String id = params.get("requestId").getAsString();
                if (requests.containsKey(id)) {
                    responses.put(id, params.getAsJsonObject("response"));
                }
                lastActivity = System.currentTimeMillis();
            }
            case "Network.loadingFinished" -> onFinished(params.get("requestId").getAsString());
            case "Network.loadingFailed" -> {
                String id = params.get("requestId").getAsString();
                if (requests.remove(id) != null) {
                    responses.remove(id);
                    inflight.decrementAndGet();
                }
                lastActivity = System.currentTimeMillis();
            }
            default -> {
            }
        }
    }

    private void onRequest(JsonObject params) {
        if (!recording) {
            return;
        }
        String id = params.get("requestId").getAsString();
        JsonObject req = params.getAsJsonObject("request");
        String url = req.get("url").getAsString();
        lastActivity = System.currentTimeMillis();
        if (params.has("redirectResponse")) {
            JsonObject prev = requests.get(id);
            if (prev != null) {
                Capture c = toCapture(prev, params.getAsJsonObject("redirectResponse"), new byte[0]);
                if (c != null) {
                    captures.add(c);
                }
            }
            if (!Urls.isHttp(url)) {
                if (requests.remove(id) != null) {
                    inflight.decrementAndGet();
                }
                return;
            }
            JsonObject r = req.deepCopy();
            r.addProperty("_type", params.has("type") ? params.get("type").getAsString() : "");
            requests.put(id, r);
            return;
        }
        if (!Urls.isHttp(url)) {
            return;
        }
        JsonObject r = req.deepCopy();
        r.addProperty("_type", params.has("type") ? params.get("type").getAsString() : "");
        if (requests.put(id, r) == null) {
            inflight.incrementAndGet();
        }
    }

    private void onFinished(String id) {
        JsonObject req = requests.remove(id);
        JsonObject resp = responses.remove(id);
        lastActivity = System.currentTimeMillis();
        if (req == null) {
            return;
        }
        inflight.decrementAndGet();
        if (resp == null) {
            return;
        }
        String url = req.get("url").getAsString();
        if (scope.excluded(url)) {
            return;
        }
        int status = resp.has("status") ? resp.get("status").getAsInt() : 0;
        String mime = resp.has("mimeType") ? resp.get("mimeType").getAsString() : "";
        if (status == 206 || (Mime.isMedia(mime, url) && status != 200)) {
            missing.add(Urls.stripFragment(url));
            return;
        }
        if (status == 204 || status == 304) {
            Capture c = toCapture(req, resp, new byte[0]);
            if (c != null) {
                captures.add(c);
            }
            return;
        }
        JsonObject p = new JsonObject();
        p.addProperty("requestId", id);
        CompletableFuture<Void> task = browser.connection().sendAsync("Network.getResponseBody", p, browser.sessionId())
                .thenAccept(body -> {
                    byte[] data;
                    String b = body.has("body") ? body.get("body").getAsString() : "";
                    boolean b64 = body.has("base64Encoded") && body.get("base64Encoded").getAsBoolean();
                    data = b64 ? Base64.getDecoder().decode(b) : b.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                    Capture c = toCapture(req, resp, data);
                    if (c != null) {
                        captures.add(c);
                    }
                })
                .exceptionally(ex -> {
                    missing.add(Urls.stripFragment(url));
                    return null;
                });
        bodyTasks.add(task);
    }

    private Capture toCapture(JsonObject req, JsonObject resp, byte[] body) {
        String url = req.get("url").getAsString();
        if (!Urls.isHttp(url)) {
            return null;
        }
        Capture c = new Capture();
        c.url = Urls.stripFragment(url);
        c.method = req.has("method") ? req.get("method").getAsString() : "GET";
        if (!c.method.equals("GET")) {
            return null;
        }
        c.status = resp.has("status") ? resp.get("status").getAsInt() : 200;
        c.statusText = resp.has("statusText") ? resp.get("statusText").getAsString() : "";
        c.mime = resp.has("mimeType") ? resp.get("mimeType").getAsString() : "";
        c.date = Instant.now();
        c.decoded = true;
        c.body = body;
        if (req.has("headers")) {
            for (Map.Entry<String, JsonElement> e : req.getAsJsonObject("headers").entrySet()) {
                c.requestHeaders.add(new String[]{e.getKey(), e.getValue().getAsString()});
            }
        }
        if (resp.has("headers")) {
            for (Map.Entry<String, JsonElement> e : resp.getAsJsonObject("headers").entrySet()) {
                for (String v : e.getValue().getAsString().split("\n")) {
                    c.responseHeaders.add(new String[]{e.getKey(), v});
                }
            }
        }
        return c;
    }

    private void reset() {
        requests.clear();
        responses.clear();
        bodyTasks.clear();
        captures.clear();
        missing.clear();
        inflight.set(0);
        lastActivity = System.currentTimeMillis();
        loaded = new CompletableFuture<>();
    }

    private void waitIdle(long idleMs, long maxMs, BooleanSupplier cancelled) {
        long start = System.currentTimeMillis();
        while (System.currentTimeMillis() - start < maxMs && !cancelled.getAsBoolean()) {
            long quiet = System.currentTimeMillis() - lastActivity;
            if ((inflight.get() <= 0 && quiet >= idleMs) || quiet >= Math.max(4000, idleMs * 3)) {
                return;
            }
            sleep(100);
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public Result capture(String url, long extraWaitMs, boolean scroll, BooleanSupplier cancelled) throws IOException {
        reset();
        recording = true;
        Result r = new Result();
        r.requestedUrl = url;
        try {
            JsonObject nav = new JsonObject();
            nav.addProperty("url", url);
            JsonObject res = browser.call("Page.navigate", nav, 60000);
            if (res.has("errorText") && !res.get("errorText").getAsString().isEmpty()) {
                r.error = res.get("errorText").getAsString();
                if (!r.error.contains("ERR_ABORTED")) {
                    recording = false;
                    return r;
                }
            }
            try {
                loaded.get(45, TimeUnit.SECONDS);
            } catch (Exception ignored) {
            }
            waitIdle(1500, 30000, cancelled);
            if (scroll && !cancelled.getAsBoolean()) {
                evaluate(SCROLL_JS, true, 20000);
                waitIdle(1000, 15000, cancelled);
            }
            if (extraWaitMs > 0) {
                sleep(extraWaitMs);
                waitIdle(800, 10000, cancelled);
            }
            fillInfo(r);
        } finally {
            recording = false;
        }
        List<CompletableFuture<Void>> tasks;
        synchronized (bodyTasks) {
            tasks = new ArrayList<>(bodyTasks);
        }
        try {
            CompletableFuture.allOf(tasks.toArray(new CompletableFuture[0])).get(90, TimeUnit.SECONDS);
        } catch (Exception ignored) {
        }
        synchronized (captures) {
            r.captures.addAll(captures);
        }
        synchronized (missing) {
            r.missing.addAll(missing);
        }
        String target = Urls.normalize(r.finalUrl != null ? r.finalUrl : url);
        for (Capture c : r.captures) {
            if (target != null && target.equals(Urls.normalize(c.url)) && Mime.isHtml(c.mime)) {
                r.status = c.status;
            }
        }
        if (r.status == 0) {
            for (Capture c : r.captures) {
                if (Mime.isHtml(c.mime)) {
                    r.status = c.status;
                    break;
                }
            }
        }
        return r;
    }

    public boolean challengeVisible() {
        try {
            JsonElement v = evaluate(Challenge.JS, false, 10000);
            return v != null && v.isJsonPrimitive() && v.getAsBoolean();
        } catch (Exception e) {
            return false;
        }
    }

    private void fillInfo(Result r) throws IOException {
        JsonElement v = evaluate(INFO_JS, false, 30000);
        if (v == null || !v.isJsonPrimitive()) {
            return;
        }
        JsonObject info = JsonParser.parseString(v.getAsString()).getAsJsonObject();
        r.finalUrl = info.get("u").getAsString();
        r.title = info.get("t").getAsString();
        r.challenge = info.get("c").getAsBoolean();
        r.dom = info.get("h").getAsString();
        JsonArray links = info.getAsJsonArray("l");
        for (JsonElement e : links) {
            String l = Urls.stripFragment(e.getAsString());
            if (Urls.isHttp(l)) {
                r.links.add(l);
            }
        }
    }

    private JsonElement evaluate(String expression, boolean awaitPromise, long timeoutMs) throws IOException {
        JsonObject p = new JsonObject();
        p.addProperty("expression", expression);
        p.addProperty("returnByValue", true);
        p.addProperty("awaitPromise", awaitPromise);
        JsonObject res = browser.call("Runtime.evaluate", p, timeoutMs);
        if (res.has("exceptionDetails")) {
            return null;
        }
        JsonObject result = res.getAsJsonObject("result");
        return result != null && result.has("value") ? result.get("value") : null;
    }

    public List<String[]> cookies() {
        List<String[]> out = new ArrayList<>();
        try {
            JsonObject res = browser.browserCall("Storage.getCookies", null);
            for (JsonElement e : res.getAsJsonArray("cookies")) {
                JsonObject c = e.getAsJsonObject();
                out.add(new String[]{c.get("name").getAsString(), c.get("value").getAsString(), c.get("domain").getAsString(),
                        c.get("path").getAsString(), Boolean.toString(c.get("secure").getAsBoolean())});
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    public void detach() {
        browser.connection().removeListener(this);
    }
}
