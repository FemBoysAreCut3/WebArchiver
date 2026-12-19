package femboys.are.cute.webarchiver.warc;

import femboys.are.cute.webarchiver.util.Mime;
import femboys.are.cute.webarchiver.util.Timestamps;
import femboys.are.cute.webarchiver.util.Urls;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import java.util.zip.GZIPOutputStream;

public final class WarcWriter implements Closeable {

    private static final Set<String> DROP = Set.of("content-length", "transfer-encoding");
    private final RandomAccessFile file;
    private final String filename;

    public WarcWriter(Path path, String software, String description) throws IOException {
        boolean exists = Files.exists(path) && Files.size(path) > 0;
        this.file = new RandomAccessFile(path.toFile(), "rw");
        this.file.seek(this.file.length());
        this.filename = path.getFileName().toString();
        if (!exists) {
            String info = "software: " + software + "\r\nformat: WARC File Format 1.1\r\nconformsTo: https://iipc.github.io/warc-specifications/specifications/warc-format/warc-1.1/\r\ndescription: " + description + "\r\n";
            byte[] block = info.getBytes(StandardCharsets.UTF_8);
            String headers = "WARC/1.1\r\nWARC-Type: warcinfo\r\nWARC-Record-ID: " + id() + "\r\nWARC-Date: " + Timestamps.iso(Instant.now())
                    + "\r\nWARC-Filename: " + filename + "\r\nContent-Type: application/warc-fields\r\nContent-Length: " + block.length + "\r\n\r\n";
            write(headers, block);
        }
    }

    private static String id() {
        return "<urn:uuid:" + UUID.randomUUID() + ">";
    }

    public static String sha1Base32(byte[] data) {
        try {
            return Base32.encode(MessageDigest.getInstance("SHA-1").digest(data));
        } catch (Exception e) {
            return "-";
        }
    }

    private long[] write(String headers, byte[] block) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream(block.length / 2 + 512);
        try (GZIPOutputStream gz = new GZIPOutputStream(bos)) {
            gz.write(headers.getBytes(StandardCharsets.UTF_8));
            gz.write(block);
            gz.write("\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
        }
        byte[] out = bos.toByteArray();
        long offset = file.getFilePointer();
        file.write(out);
        return new long[]{offset, out.length};
    }

    private static String reason(int status, String text) {
        if (text != null && !text.isBlank()) {
            return text;
        }
        return switch (status) {
            case 200 -> "OK";
            case 201 -> "Created";
            case 204 -> "No Content";
            case 206 -> "Partial Content";
            case 301 -> "Moved Permanently";
            case 302 -> "Found";
            case 303 -> "See Other";
            case 304 -> "Not Modified";
            case 307 -> "Temporary Redirect";
            case 308 -> "Permanent Redirect";
            case 400 -> "Bad Request";
            case 401 -> "Unauthorized";
            case 403 -> "Forbidden";
            case 404 -> "Not Found";
            case 410 -> "Gone";
            case 429 -> "Too Many Requests";
            case 500 -> "Internal Server Error";
            case 502 -> "Bad Gateway";
            case 503 -> "Service Unavailable";
            default -> "Status";
        };
    }

    private static String clean(String s) {
        return s.replace("\r", " ").replace("\n", " ");
    }

    public synchronized CdxEntry writeResponse(Capture c) throws IOException {
        StringBuilder http = new StringBuilder();
        http.append("HTTP/1.1 ").append(c.status).append(' ').append(clean(reason(c.status, c.statusText))).append("\r\n");
        boolean hasType = false;
        for (String[] h : c.responseHeaders) {
            String n = h[0].toLowerCase();
            if (DROP.contains(n) || (c.decoded && n.equals("content-encoding")) || n.startsWith(":")) {
                continue;
            }
            if (n.equals("content-type")) {
                hasType = true;
            }
            http.append(clean(h[0])).append(": ").append(clean(h[1])).append("\r\n");
        }
        if (!hasType && c.mime != null && !c.mime.isEmpty()) {
            http.append("Content-Type: ").append(c.mime).append("\r\n");
        }
        http.append("Content-Length: ").append(c.body.length).append("\r\n\r\n");
        byte[] head = http.toString().getBytes(StandardCharsets.ISO_8859_1);
        byte[] block = new byte[head.length + c.body.length];
        System.arraycopy(head, 0, block, 0, head.length);
        System.arraycopy(c.body, 0, block, head.length, c.body.length);
        String payloadDigest = sha1Base32(c.body);
        String recordId = id();
        String date = Timestamps.iso(c.date);
        String headers = "WARC/1.1\r\nWARC-Type: response\r\nWARC-Record-ID: " + recordId + "\r\nWARC-Date: " + date
                + "\r\nWARC-Target-URI: " + c.url + "\r\nWARC-Payload-Digest: sha1:" + payloadDigest
                + "\r\nWARC-Block-Digest: sha1:" + sha1Base32(block)
                + "\r\nContent-Type: application/http;msgtype=response\r\nContent-Length: " + block.length + "\r\n\r\n";
        long[] pos = write(headers, block);
        writeRequest(c, recordId, date);
        String redirect = "-";
        if (c.redirect()) {
            String loc = Urls.resolve(c.url, c.header("location"));
            if (loc != null) {
                redirect = loc;
            }
        }
        String mime = Mime.base(c.contentType());
        return new CdxEntry(Urls.surt(c.url), Timestamps.of(c.date), c.url, mime.isEmpty() ? "unk" : mime,
                Integer.toString(c.status), payloadDigest, redirect, pos[1], pos[0], filename);
    }

    private void writeRequest(Capture c, String concurrentTo, String date) throws IOException {
        java.net.URI u = Urls.uri(c.url);
        if (u == null) {
            return;
        }
        String target = (u.getRawPath() == null || u.getRawPath().isEmpty() ? "/" : u.getRawPath()) + (u.getRawQuery() == null ? "" : "?" + u.getRawQuery());
        StringBuilder req = new StringBuilder();
        req.append(c.method).append(' ').append(target).append(" HTTP/1.1\r\n");
        boolean host = false;
        for (String[] h : c.requestHeaders) {
            if (h[0].startsWith(":")) {
                continue;
            }
            if (h[0].equalsIgnoreCase("host")) {
                host = true;
            }
            req.append(clean(h[0])).append(": ").append(clean(h[1])).append("\r\n");
        }
        if (!host) {
            req.append("Host: ").append(u.getRawAuthority()).append("\r\n");
        }
        req.append("\r\n");
        byte[] block = req.toString().getBytes(StandardCharsets.ISO_8859_1);
        String headers = "WARC/1.1\r\nWARC-Type: request\r\nWARC-Record-ID: " + id() + "\r\nWARC-Date: " + date
                + "\r\nWARC-Target-URI: " + c.url + "\r\nWARC-Concurrent-To: " + concurrentTo
                + "\r\nContent-Type: application/http;msgtype=request\r\nContent-Length: " + block.length + "\r\n\r\n";
        write(headers, block);
    }

    public synchronized CdxEntry writeRendered(String url, byte[] html, Instant when) throws IOException {
        String digest = sha1Base32(html);
        String headers = "WARC/1.1\r\nWARC-Type: resource\r\nWARC-Record-ID: " + id() + "\r\nWARC-Date: " + Timestamps.iso(when)
                + "\r\nWARC-Target-URI: " + CdxEntry.RENDERED + url + "\r\nWARC-Refers-To-Target-URI: " + url
                + "\r\nWARC-Payload-Digest: sha1:" + digest + "\r\nWARC-Block-Digest: sha1:" + digest
                + "\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: " + html.length + "\r\n\r\n";
        long[] pos = write(headers, html);
        return new CdxEntry(CdxEntry.RENDERED + Urls.surt(url), Timestamps.of(when), url, "text/html", "200", digest, "-", pos[1], pos[0], filename);
    }

    public synchronized void writeMetadata(String url, Instant when, String fields) throws IOException {
        byte[] block = fields.getBytes(StandardCharsets.UTF_8);
        String headers = "WARC/1.1\r\nWARC-Type: metadata\r\nWARC-Record-ID: " + id() + "\r\nWARC-Date: " + Timestamps.iso(when)
                + "\r\nWARC-Target-URI: " + url + "\r\nContent-Type: application/warc-fields\r\nContent-Length: " + block.length + "\r\n\r\n";
        write(headers, block);
    }

    @Override
    public synchronized void close() throws IOException {
        file.close();
    }

    static final class Base32 {
        private static final char[] A = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567".toCharArray();

        static String encode(byte[] data) {
            StringBuilder sb = new StringBuilder((data.length * 8 + 4) / 5);
            int buffer = 0;
            int bits = 0;
            for (byte b : data) {
                buffer = (buffer << 8) | (b & 0xff);
                bits += 8;
                while (bits >= 5) {
                    sb.append(A[(buffer >> (bits - 5)) & 31]);
                    bits -= 5;
                }
            }
            if (bits > 0) {
                sb.append(A[(buffer << (5 - bits)) & 31]);
            }
            return sb.toString();
        }
    }
}
