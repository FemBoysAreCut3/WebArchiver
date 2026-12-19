package femboys.are.cute.webarchiver.warc;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

public final class Capture {

    public String url;
    public String method = "GET";
    public int status;
    public String statusText = "";
    public final List<String[]> requestHeaders = new ArrayList<>();
    public final List<String[]> responseHeaders = new ArrayList<>();
    public byte[] body = new byte[0];
    public String mime = "";
    public Instant date = Instant.now();
    public boolean decoded = true;

    public String header(String name) {
        for (String[] h : responseHeaders) {
            if (h[0].equalsIgnoreCase(name)) {
                return h[1];
            }
        }
        return null;
    }

    public String contentType() {
        String ct = header("content-type");
        return ct != null ? ct : mime;
    }

    public boolean redirect() {
        return status >= 300 && status < 400 && header("location") != null;
    }
}
