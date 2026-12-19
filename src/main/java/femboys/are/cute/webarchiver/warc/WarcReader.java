package femboys.are.cute.webarchiver.warc;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.GZIPInputStream;

public final class WarcReader {

    public record Record(String type, int status, String statusText, List<String[]> headers, byte[] body) {

        public String header(String name) {
            for (String[] h : headers) {
                if (h[0].equalsIgnoreCase(name)) {
                    return h[1];
                }
            }
            return null;
        }
    }

    private WarcReader() {
    }

    public static Record read(Path warc, long offset, long length) throws IOException {
        byte[] raw = new byte[(int) length];
        try (RandomAccessFile f = new RandomAccessFile(warc.toFile(), "r")) {
            f.seek(offset);
            f.readFully(raw);
        }
        byte[] data;
        try (InputStream in = new GZIPInputStream(new ByteArrayInputStream(raw), 65536)) {
            data = in.readAllBytes();
        }
        int headEnd = indexOf(data, 0);
        if (headEnd < 0) {
            throw new IOException("bad record");
        }
        String head = new String(data, 0, headEnd, StandardCharsets.UTF_8);
        String type = "";
        String contentType = "";
        long contentLength = data.length - headEnd - 4;
        for (String line : head.split("\r\n")) {
            int c = line.indexOf(':');
            if (c <= 0) {
                continue;
            }
            String n = line.substring(0, c).trim();
            String v = line.substring(c + 1).trim();
            if (n.equalsIgnoreCase("WARC-Type")) {
                type = v;
            } else if (n.equalsIgnoreCase("Content-Type")) {
                contentType = v;
            } else if (n.equalsIgnoreCase("Content-Length")) {
                try {
                    contentLength = Long.parseLong(v);
                } catch (NumberFormatException ignored) {
                }
            }
        }
        int blockStart = headEnd + 4;
        int blockLen = (int) Math.min(contentLength, data.length - blockStart);
        if (!type.equals("response")) {
            byte[] body = new byte[blockLen];
            System.arraycopy(data, blockStart, body, 0, blockLen);
            List<String[]> h = new ArrayList<>();
            h.add(new String[]{"Content-Type", contentType});
            return new Record(type, 200, "OK", h, body);
        }
        int httpEnd = indexOf(data, blockStart);
        if (httpEnd < 0 || httpEnd > blockStart + blockLen) {
            throw new IOException("bad http block");
        }
        String httpHead = new String(data, blockStart, httpEnd - blockStart, StandardCharsets.ISO_8859_1);
        String[] lines = httpHead.split("\r\n");
        int status = 200;
        String statusText = "";
        if (lines.length > 0) {
            String[] parts = lines[0].split(" ", 3);
            if (parts.length >= 2) {
                try {
                    status = Integer.parseInt(parts[1]);
                } catch (NumberFormatException ignored) {
                }
            }
            if (parts.length == 3) {
                statusText = parts[2];
            }
        }
        List<String[]> headers = new ArrayList<>();
        for (int i = 1; i < lines.length; i++) {
            int c = lines[i].indexOf(':');
            if (c > 0) {
                headers.add(new String[]{lines[i].substring(0, c).trim(), lines[i].substring(c + 1).trim()});
            }
        }
        int bodyStart = httpEnd + 4;
        int bodyLen = Math.max(0, blockStart + blockLen - bodyStart);
        byte[] body = new byte[bodyLen];
        System.arraycopy(data, bodyStart, body, 0, bodyLen);
        return new Record(type, status, statusText, headers, body);
    }

    private static int indexOf(byte[] d, int from) {
        for (int i = from; i + 3 < d.length; i++) {
            if (d[i] == '\r' && d[i + 1] == '\n' && d[i + 2] == '\r' && d[i + 3] == '\n') {
                return i;
            }
        }
        return -1;
    }
}
