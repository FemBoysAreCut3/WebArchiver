package femboys.are.cute.webarchiver.web;

import femboys.are.cute.webarchiver.util.Urls;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

public final class Robots {

    private record Rule(boolean allow, String raw, Pattern pattern) {
    }

    private final List<Rule> rules = new ArrayList<>();

    public static Robots parse(String text, String agent) {
        Robots r = new Robots();
        if (text == null) {
            return r;
        }
        List<Rule> specific = new ArrayList<>();
        List<Rule> generic = new ArrayList<>();
        List<String> currentAgents = new ArrayList<>();
        boolean lastWasAgent = false;
        String a = agent.toLowerCase(Locale.ROOT);
        for (String line : text.split("\\r?\\n")) {
            String l = line.replaceAll("#.*$", "").trim();
            int c = l.indexOf(':');
            if (c <= 0) {
                continue;
            }
            String key = l.substring(0, c).trim().toLowerCase(Locale.ROOT);
            String val = l.substring(c + 1).trim();
            if (key.equals("user-agent")) {
                if (!lastWasAgent) {
                    currentAgents.clear();
                }
                currentAgents.add(val.toLowerCase(Locale.ROOT));
                lastWasAgent = true;
                continue;
            }
            lastWasAgent = false;
            if (!key.equals("allow") && !key.equals("disallow")) {
                continue;
            }
            if (key.equals("disallow") && val.isEmpty()) {
                continue;
            }
            Rule rule = new Rule(key.equals("allow"), val, compile(val));
            for (String ag : currentAgents) {
                if (ag.equals("*")) {
                    generic.add(rule);
                } else if (a.contains(ag)) {
                    specific.add(rule);
                }
            }
        }
        r.rules.addAll(specific.isEmpty() ? generic : specific);
        return r;
    }

    private static Pattern compile(String p) {
        StringBuilder sb = new StringBuilder("^");
        for (char ch : p.toCharArray()) {
            if (ch == '*') {
                sb.append(".*");
            } else if (ch == '$') {
                sb.append("$");
            } else {
                sb.append(Pattern.quote(String.valueOf(ch)));
            }
        }
        return Pattern.compile(sb.toString());
    }

    public boolean allowed(String url) {
        java.net.URI u = Urls.uri(url);
        String path = u == null ? "/" : (u.getRawPath() == null || u.getRawPath().isEmpty() ? "/" : u.getRawPath()) + (u.getRawQuery() == null ? "" : "?" + u.getRawQuery());
        Rule best = null;
        for (Rule r : rules) {
            if (r.pattern.matcher(path).find()) {
                if (best == null || r.raw.length() > best.raw.length() || (r.raw.length() == best.raw.length() && r.allow)) {
                    best = r;
                }
            }
        }
        return best == null || best.allow;
    }
}
