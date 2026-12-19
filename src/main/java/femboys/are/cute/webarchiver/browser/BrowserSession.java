package femboys.are.cute.webarchiver.browser;

import com.google.gson.JsonObject;

import java.io.Closeable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

public final class BrowserSession implements Closeable {

    private final Process process;
    private final CdpConnection cdp;
    private final boolean headless;
    private final String userAgent;
    private final String sessionId;

    private BrowserSession(Process process, CdpConnection cdp, boolean headless, String userAgent, String sessionId) {
        this.process = process;
        this.cdp = cdp;
        this.headless = headless;
        this.userAgent = userAgent;
        this.sessionId = sessionId;
    }

    public static BrowserSession launch(Path executable, boolean headless, Path profile) throws IOException {
        Files.createDirectories(profile);
        Path portFile = profile.resolve("DevToolsActivePort");
        Files.deleteIfExists(portFile);
        List<String> cmd = new ArrayList<>();
        cmd.add(executable.toString());
        cmd.add("--remote-debugging-port=0");
        cmd.add("--remote-allow-origins=*");
        cmd.add("--user-data-dir=" + profile.toAbsolutePath());
        cmd.add("--no-first-run");
        cmd.add("--no-default-browser-check");
        cmd.add("--disable-default-apps");
        cmd.add("--disable-sync");
        cmd.add("--disable-features=Translate,MediaRouter,OptimizationHints");
        cmd.add("--autoplay-policy=no-user-gesture-required");
        cmd.add("--mute-audio");
        cmd.add("--password-store=basic");
        cmd.add("--window-size=1366,900");
        if (headless) {
            cmd.add("--headless=new");
            cmd.add("--hide-scrollbars");
        }
        if ("root".equals(System.getProperty("user.name"))) {
            cmd.add("--no-sandbox");
        }
        cmd.add("about:blank");
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectOutput(ProcessBuilder.Redirect.DISCARD);
        pb.redirectError(ProcessBuilder.Redirect.DISCARD);
        Process p = pb.start();
        long deadline = System.currentTimeMillis() + 30000;
        String wsUrl = null;
        while (System.currentTimeMillis() < deadline) {
            if (!p.isAlive()) {
                throw new IOException("browser exited on start (exit " + p.exitValue() + ")");
            }
            if (Files.exists(portFile)) {
                List<String> lines = Files.readAllLines(portFile, StandardCharsets.UTF_8);
                if (lines.size() >= 2 && !lines.get(0).isBlank()) {
                    wsUrl = "ws://127.0.0.1:" + lines.get(0).trim() + lines.get(1).trim();
                    break;
                }
            }
            try {
                Thread.sleep(150);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        if (wsUrl == null) {
            p.destroyForcibly();
            throw new IOException("browser did not open a debugging port");
        }
        CdpConnection cdp;
        try {
            cdp = CdpConnection.connect(wsUrl);
        } catch (IOException e) {
            p.destroyForcibly();
            throw e;
        }
        try {
            JsonObject version = cdp.send("Browser.getVersion", null, null, 15000);
            String ua = version.has("userAgent") ? version.get("userAgent").getAsString() : "";
            ua = ua.replace("HeadlessChrome", "Chrome");
            JsonObject create = new JsonObject();
            create.addProperty("url", "about:blank");
            String targetId = cdp.send("Target.createTarget", create, null, 15000).get("targetId").getAsString();
            JsonObject attach = new JsonObject();
            attach.addProperty("targetId", targetId);
            attach.addProperty("flatten", true);
            String sessionId = cdp.send("Target.attachToTarget", attach, null, 15000).get("sessionId").getAsString();
            BrowserSession s = new BrowserSession(p, cdp, headless, ua, sessionId);
            s.call("Page.enable", null);
            JsonObject net = new JsonObject();
            net.addProperty("maxTotalBufferSize", 512 * 1024 * 1024);
            net.addProperty("maxResourceBufferSize", 128 * 1024 * 1024);
            s.call("Network.enable", net);
            JsonObject cache = new JsonObject();
            cache.addProperty("cacheDisabled", true);
            s.call("Network.setCacheDisabled", cache);
            if (!ua.isEmpty()) {
                JsonObject o = new JsonObject();
                o.addProperty("userAgent", ua);
                o.addProperty("acceptLanguage", "en-US,en");
                s.call("Network.setUserAgentOverride", o);
            }
            return s;
        } catch (IOException e) {
            cdp.close();
            p.destroyForcibly();
            throw e;
        }
    }

    public JsonObject call(String method, JsonObject params) throws IOException {
        return cdp.send(method, params, sessionId, 60000);
    }

    public JsonObject call(String method, JsonObject params, long timeoutMs) throws IOException {
        return cdp.send(method, params, sessionId, timeoutMs);
    }

    public JsonObject browserCall(String method, JsonObject params) throws IOException {
        return cdp.send(method, params, null, 30000);
    }

    public CdpConnection connection() {
        return cdp;
    }

    public String sessionId() {
        return sessionId;
    }

    public boolean headless() {
        return headless;
    }

    public String userAgent() {
        return userAgent;
    }

    public boolean alive() {
        return process.isAlive() && !cdp.closed();
    }

    @Override
    public void close() {
        try {
            cdp.send("Browser.close", null, null, 5000);
        } catch (Exception ignored) {
        }
        cdp.close();
        try {
            if (!process.waitFor(5, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                process.waitFor(5, TimeUnit.SECONDS);
            }
        } catch (InterruptedException e) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
        }
    }
}
