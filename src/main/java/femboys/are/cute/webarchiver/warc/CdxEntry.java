package femboys.are.cute.webarchiver.warc;

public record CdxEntry(String urlkey, String timestamp, String original, String mime, String status, String digest,
                       String redirect, long length, long offset, String filename) {

    public static final String HEADER = " CDX N b a m s k r V g";
    public static final String RENDERED = "urn:rendered:";

    public String toLine() {
        return String.join(" ", urlkey, timestamp, original, dash(mime), dash(status), dash(digest), dash(redirect),
                Long.toString(length), Long.toString(offset), filename);
    }

    private static String dash(String s) {
        return s == null || s.isBlank() ? "-" : s.replace(' ', '+');
    }

    public static CdxEntry parse(String line) {
        if (line == null || line.isBlank() || line.startsWith(" CDX")) {
            return null;
        }
        String[] f = line.trim().split(" ");
        if (f.length < 10) {
            return null;
        }
        try {
            return new CdxEntry(f[0], f[1], f[2], f[3], f[4], f[5], f[6], Long.parseLong(f[7]), Long.parseLong(f[8]), f[9]);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public boolean rendered() {
        return urlkey.startsWith(RENDERED);
    }

    public int statusCode() {
        try {
            return Integer.parseInt(status);
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
