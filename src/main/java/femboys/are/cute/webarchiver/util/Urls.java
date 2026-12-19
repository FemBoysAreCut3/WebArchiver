package femboys.are.cute.webarchiver.util;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

public final class Urls {

    private static final String ALLOWED = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~:/?#[]@!$&'()*+,;=";

    private Urls() {
    }

    public static String encodeUnsafe(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 16);
        byte[] bytes = s.getBytes(StandardCharsets.UTF_8);
        for (int i = 0; i < bytes.length; i++) {
            int b = bytes[i] & 0xff;
            char c = (char) b;
            if (b == '%') {
                if (i + 2 < bytes.length && isHex(bytes[i + 1]) && isHex(bytes[i + 2])) {
                    sb.append('%');
                } else {
                    sb.append("%25");
                }
            } else if (b < 128 && ALLOWED.indexOf(c) >= 0) {
                sb.append(c);
            } else {
                sb.append('%').append(String.format("%02X", b));
            }
        }
        return sb.toString();
    }

    private static boolean isHex(byte b) {
        return (b >= '0' && b <= '9') || (b >= 'a' && b <= 'f') || (b >= 'A' && b <= 'F');
    }

    public static URI uri(String url) {
        if (url == null) {
            return null;
        }
        String s = url.trim();
        int hash = s.indexOf('#');
        if (hash >= 0) {
            s = s.substring(0, hash);
        }
        try {
            return new URI(encodeUnsafe(s));
        } catch (Exception e) {
            return null;
        }
    }

    public static boolean isHttp(String url) {
        if (url == null) {
            return false;
        }
        String l = url.trim().toLowerCase(Locale.ROOT);
        return l.startsWith("http://") || l.startsWith("https://");
    }

    public static boolean isSkippable(String ref) {
        if (ref == null) {
            return true;
        }
        String l = ref.trim().toLowerCase(Locale.ROOT);
        return l.isEmpty() || l.startsWith("#") || l.startsWith("data:") || l.startsWith("javascript:")
                || l.startsWith("mailto:") || l.startsWith("tel:") || l.startsWith("blob:") || l.startsWith("about:")
                || l.startsWith("sms:") || l.startsWith("intent:") || l.startsWith("file:");
    }

    public static String resolve(String base, String ref) {
        if (isSkippable(ref)) {
            return null;
        }
        try {
            String r = ref.trim().replace("\\", "/").replaceAll("[\\t\\n\\r]", "");
            String frag = "";
            int hash = r.indexOf('#');
            if (hash >= 0) {
                frag = r.substring(hash);
                r = r.substring(0, hash);
            }
            URI b = uri(base);
            if (b == null) {
                return null;
            }
            if (b.getRawPath() == null || b.getRawPath().isEmpty()) {
                b = new URI(b.getScheme() + "://" + b.getRawAuthority() + "/" + (b.getRawQuery() == null ? "" : "?" + b.getRawQuery()));
            }
            URI result;
            if (r.isEmpty()) {
                result = b;
            } else if (r.startsWith("?")) {
                result = new URI(b.getScheme() + "://" + b.getRawAuthority() + b.getRawPath() + encodeUnsafe(r));
            } else {
                result = b.resolve(new URI(encodeUnsafe(r)));
            }
            String scheme = result.getScheme();
            if (scheme == null) {
                return null;
            }
            String ls = scheme.toLowerCase(Locale.ROOT);
            if (!ls.equals("http") && !ls.equals("https")) {
                return null;
            }
            if (result.getRawAuthority() == null) {
                return null;
            }
            String path = result.getRawPath();
            if (path == null || path.isEmpty()) {
                path = "/";
            }
            path = removeDots(path);
            String out = ls + "://" + result.getRawAuthority() + path + (result.getRawQuery() == null ? "" : "?" + result.getRawQuery());
            return out + frag;
        } catch (Exception e) {
            return null;
        }
    }

    private static String removeDots(String path) {
        if (!path.contains("/.")) {
            return path;
        }
        List<String> out = new ArrayList<>();
        String[] parts = path.split("/", -1);
        for (int i = 0; i < parts.length; i++) {
            String p = parts[i];
            if (p.equals(".")) {
                if (i == parts.length - 1) {
                    out.add("");
                }
                continue;
            }
            if (p.equals("..")) {
                if (out.size() > 1) {
                    out.remove(out.size() - 1);
                }
                if (i == parts.length - 1) {
                    out.add("");
                }
                continue;
            }
            out.add(p);
        }
        String r = String.join("/", out);
        return r.startsWith("/") ? r : "/" + r;
    }

    public static String stripFragment(String url) {
        if (url == null) {
            return null;
        }
        int i = url.indexOf('#');
        return i >= 0 ? url.substring(0, i) : url;
    }

    public static String fragment(String url) {
        if (url == null) {
            return "";
        }
        int i = url.indexOf('#');
        return i >= 0 ? url.substring(i) : "";
    }

    public static String normalize(String url) {
        if (url == null) {
            return null;
        }
        String r = resolve(url, url);
        if (r == null) {
            return null;
        }
        r = stripFragment(r);
        URI u = uri(r);
        if (u == null) {
            return r;
        }
        String scheme = u.getScheme().toLowerCase(Locale.ROOT);
        String host = u.getHost() == null ? u.getRawAuthority().toLowerCase(Locale.ROOT) : u.getHost().toLowerCase(Locale.ROOT);
        int port = u.getPort();
        String auth = host;
        if (port > 0 && !((scheme.equals("http") && port == 80) || (scheme.equals("https") && port == 443))) {
            auth = host + ":" + port;
        }
        String path = u.getRawPath() == null || u.getRawPath().isEmpty() ? "/" : u.getRawPath();
        return scheme + "://" + auth + path + (u.getRawQuery() == null ? "" : "?" + u.getRawQuery());
    }

    public static String key(String url) {
        String n = normalize(url);
        if (n == null) {
            return null;
        }
        int i = n.indexOf("://");
        return n.substring(i + 3);
    }

    public static String host(String url) {
        URI u = uri(url);
        if (u == null || u.getHost() == null) {
            return "";
        }
        return u.getHost().toLowerCase(Locale.ROOT);
    }

    public static String hostWithPort(String url) {
        URI u = uri(url);
        if (u == null || u.getHost() == null) {
            return "";
        }
        String h = u.getHost().toLowerCase(Locale.ROOT);
        int port = u.getPort();
        String scheme = u.getScheme() == null ? "" : u.getScheme().toLowerCase(Locale.ROOT);
        if (port > 0 && !((scheme.equals("http") && port == 80) || (scheme.equals("https") && port == 443))) {
            return h + "_" + port;
        }
        return h;
    }

    public static String origin(String url) {
        URI u = uri(url);
        if (u == null) {
            return null;
        }
        return u.getScheme().toLowerCase(Locale.ROOT) + "://" + u.getRawAuthority().toLowerCase(Locale.ROOT);
    }

    public static String path(String url) {
        URI u = uri(url);
        if (u == null || u.getRawPath() == null || u.getRawPath().isEmpty()) {
            return "/";
        }
        return u.getRawPath();
    }

    public static String extension(String url) {
        String p = path(url);
        int slash = p.lastIndexOf('/');
        String last = p.substring(slash + 1);
        int dot = last.lastIndexOf('.');
        if (dot <= 0 || dot == last.length() - 1) {
            return "";
        }
        return last.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    public static String stripWww(String host) {
        return host.replaceFirst("^www\\d*\\.", "");
    }

    public static String surt(String url) {
        String n = normalize(url);
        if (n == null) {
            return url;
        }
        URI u = uri(n);
        if (u == null || u.getHost() == null) {
            return n.toLowerCase(Locale.ROOT);
        }
        String host = stripWww(u.getHost().toLowerCase(Locale.ROOT));
        List<String> parts = new ArrayList<>(Arrays.asList(host.split("\\.")));
        java.util.Collections.reverse(parts);
        String sb = String.join(",", parts);
        int port = u.getPort();
        String scheme = u.getScheme().toLowerCase(Locale.ROOT);
        if (port > 0 && !((scheme.equals("http") && port == 80) || (scheme.equals("https") && port == 443))) {
            sb += ":" + port;
        }
        String path = u.getRawPath() == null || u.getRawPath().isEmpty() ? "/" : u.getRawPath();
        String q = u.getRawQuery();
        String result = sb + ")" + path.toLowerCase(Locale.ROOT);
        if (q != null && !q.isEmpty()) {
            String[] qs = q.toLowerCase(Locale.ROOT).split("&");
            Arrays.sort(qs);
            result += "?" + String.join("&", qs);
        }
        return result;
    }

    public static String withoutQuery(String url) {
        int i = url.indexOf('?');
        return i >= 0 ? url.substring(0, i) : url;
    }
}
