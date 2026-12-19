package femboys.are.cute.webarchiver.util;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

public final class Timestamps {

    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter PRETTY = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm:ss", Locale.ENGLISH).withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'").withZone(ZoneOffset.UTC);
    private static final String TEMPLATE = "19700101000000";

    private Timestamps() {
    }

    public static String now() {
        return TS.format(Instant.now());
    }

    public static String of(Instant instant) {
        return TS.format(instant);
    }

    public static String pad(String ts) {
        String digits = ts == null ? "" : ts.replaceAll("[^0-9]", "");
        if (digits.length() >= 14) {
            return digits.substring(0, 14);
        }
        return digits + TEMPLATE.substring(digits.length());
    }

    public static boolean valid(String ts) {
        if (ts == null || ts.isBlank()) {
            return false;
        }
        try {
            parse(ts);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public static Instant parse(String ts) {
        return LocalDateTime.parse(pad(ts), DateTimeFormatter.ofPattern("yyyyMMddHHmmss")).toInstant(ZoneOffset.UTC);
    }

    public static long epoch(String ts) {
        try {
            return parse(ts).getEpochSecond();
        } catch (Exception e) {
            return 0;
        }
    }

    public static String pretty(String ts) {
        try {
            return PRETTY.format(parse(ts)) + " UTC";
        } catch (Exception e) {
            return ts;
        }
    }

    public static String iso(Instant instant) {
        return ISO.format(instant);
    }
}
