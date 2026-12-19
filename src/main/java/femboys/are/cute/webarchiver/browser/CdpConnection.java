package femboys.are.cute.webarchiver.browser;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.Closeable;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

public final class CdpConnection implements WebSocket.Listener, Closeable {

    public interface EventListener {
        void onEvent(String method, JsonObject params, String sessionId);
    }

    public static final class CdpException extends IOException {
        public CdpException(String msg) {
            super(msg);
        }
    }

    private final AtomicInteger ids = new AtomicInteger();
    private final Map<Integer, CompletableFuture<JsonObject>> pending = new ConcurrentHashMap<>();
    private final List<EventListener> listeners = new CopyOnWriteArrayList<>();
    private final ExecutorService events = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "cdp-events");
        t.setDaemon(true);
        return t;
    });
    private final StringBuilder buffer = new StringBuilder();
    private final Object sendLock = new Object();
    private volatile WebSocket socket;
    private volatile boolean closed;

    private CdpConnection() {
    }

    public static CdpConnection connect(String wsUrl) throws IOException {
        CdpConnection c = new CdpConnection();
        try {
            c.socket = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).connectTimeout(Duration.ofSeconds(15)).build()
                    .newWebSocketBuilder().connectTimeout(Duration.ofSeconds(15))
                    .buildAsync(URI.create(wsUrl), c).get(20, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IOException("cannot connect to browser: " + e.getMessage(), e);
        }
        return c;
    }

    public void addListener(EventListener l) {
        listeners.add(l);
    }

    public void removeListener(EventListener l) {
        listeners.remove(l);
    }

    public boolean closed() {
        return closed;
    }

    public JsonObject send(String method, JsonObject params, String sessionId, long timeoutMs) throws IOException {
        if (closed) {
            throw new CdpException("browser connection closed");
        }
        int id = ids.incrementAndGet();
        JsonObject msg = new JsonObject();
        msg.addProperty("id", id);
        msg.addProperty("method", method);
        msg.add("params", params == null ? new JsonObject() : params);
        if (sessionId != null) {
            msg.addProperty("sessionId", sessionId);
        }
        CompletableFuture<JsonObject> f = new CompletableFuture<>();
        pending.put(id, f);
        try {
            synchronized (sendLock) {
                socket.sendText(msg.toString(), true).get(30, TimeUnit.SECONDS);
            }
            return f.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            throw new CdpException(method + " timed out");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CdpException("interrupted");
        } catch (Exception e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            throw new CdpException(method + ": " + cause.getMessage());
        } finally {
            pending.remove(id);
        }
    }

    public CompletableFuture<JsonObject> sendAsync(String method, JsonObject params, String sessionId) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return send(method, params, sessionId, 60000);
            } catch (IOException e) {
                throw new RuntimeException(e.getMessage(), e);
            }
        });
    }

    @Override
    public void onOpen(WebSocket webSocket) {
        webSocket.request(1);
    }

    @Override
    public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
        buffer.append(data);
        if (last) {
            String text = buffer.toString();
            buffer.setLength(0);
            handle(text);
        }
        webSocket.request(1);
        return null;
    }

    private void handle(String text) {
        JsonObject msg;
        try {
            msg = JsonParser.parseString(text).getAsJsonObject();
        } catch (Exception e) {
            return;
        }
        if (msg.has("id")) {
            CompletableFuture<JsonObject> f = pending.get(msg.get("id").getAsInt());
            if (f == null) {
                return;
            }
            if (msg.has("error")) {
                JsonObject err = msg.getAsJsonObject("error");
                f.completeExceptionally(new CdpException(err.has("message") ? err.get("message").getAsString() : err.toString()));
            } else {
                f.complete(msg.has("result") ? msg.getAsJsonObject("result") : new JsonObject());
            }
            return;
        }
        if (msg.has("method")) {
            String method = msg.get("method").getAsString();
            JsonObject params = msg.has("params") ? msg.getAsJsonObject("params") : new JsonObject();
            String session = msg.has("sessionId") ? msg.get("sessionId").getAsString() : null;
            events.submit(() -> {
                for (EventListener l : listeners) {
                    try {
                        l.onEvent(method, params, session);
                    } catch (Exception ignored) {
                    }
                }
            });
        }
    }

    @Override
    public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
        shutdown();
        return null;
    }

    @Override
    public void onError(WebSocket webSocket, Throwable error) {
        shutdown();
    }

    private void shutdown() {
        closed = true;
        for (CompletableFuture<JsonObject> f : pending.values()) {
            f.completeExceptionally(new CdpException("browser connection closed"));
        }
        pending.clear();
    }

    @Override
    public void close() {
        if (!closed) {
            try {
                socket.sendClose(WebSocket.NORMAL_CLOSURE, "").get(3, TimeUnit.SECONDS);
            } catch (Exception ignored) {
            }
        }
        shutdown();
        events.shutdownNow();
    }
}
