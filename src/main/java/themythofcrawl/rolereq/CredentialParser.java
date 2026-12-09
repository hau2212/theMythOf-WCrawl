package themythofcrawl.rolereq;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import themythofcrawl.core.Json;
import themythofcrawl.core.Text;
import themythofcrawl.model.HeaderRule;
import themythofcrawl.model.RuleMode;

/**
 * V_16.15: turns whatever the tester pastes (raw HTTP request, cURL command, a Cookie header, "Bearer ...",
 * a bare JWT or a login JSON response) into role header rules. Values are kept exactly (never masked).
 */
public final class CredentialParser {
    private static final Pattern AUTH_HEADER = Pattern.compile(
            "(?i)^(authorization|cookie|proxy-authorization|api-?key|token|access-?token|"
                    + "x-[a-z0-9-]*(token|auth|key|csrf|xsrf|session|user|tenant|account|org)[a-z0-9-]*)$");
    private static final Pattern CURL_HEADER = Pattern.compile("(?:-H|--header)\\s+\\$?(['\"])(.*?)(?<!\\\\)\\1",
            Pattern.DOTALL);
    private static final Pattern CURL_COOKIE = Pattern.compile("(?:-b|--cookie)\\s+\\$?(['\"])(.*?)(?<!\\\\)\\1",
            Pattern.DOTALL);
    private static final Pattern JWT = Pattern.compile("(eyJ[A-Za-z0-9_\\-]+\\.eyJ[A-Za-z0-9_\\-]+\\.[A-Za-z0-9_\\-]*)");
    private static final String[] TOKEN_KEYS = {"access_token", "accessToken", "id_token", "idToken", "token", "jwt",
        "authToken", "auth_token"};

    /** What was found and how it was read. */
    public record Result(List<HeaderRule> rules, String kind) {
    }

    private CredentialParser() {
    }

    public static Result parse(String text, boolean splitCookies) {
        String raw = Text.nz(text).trim();
        Map<String, String> headers = new LinkedHashMap<>();
        String kind;
        if (raw.isEmpty()) {
            return new Result(List.of(), "trống");
        }
        if (raw.regionMatches(true, 0, "curl", 0, 4)) {
            kind = "cURL";
            Matcher m = CURL_HEADER.matcher(raw);
            while (m.find()) {
                putLine(headers, m.group(2));
            }
            Matcher c = CURL_COOKIE.matcher(raw);
            while (c.find()) {
                headers.merge("Cookie", c.group(2).trim(), (a, b) -> a + "; " + b);
            }
        } else if (raw.startsWith("{")) {
            kind = "JSON";
            String tok = null;
            try {
                tok = findToken(Json.parseObject(raw), 0);
            } catch (RuntimeException ignored) {
                Matcher j = JWT.matcher(raw);
                tok = j.find() ? j.group(1) : null;
            }
            if (tok != null) {
                headers.put("Authorization", "Bearer " + tok);
            }
        } else if (raw.regionMatches(true, 0, "bearer ", 0, 7)) {
            kind = "Bearer";
            headers.put("Authorization", raw.split("\\r?\\n")[0].trim());
        } else if (raw.startsWith("eyJ") && !raw.contains(":") && JWT.matcher(raw).find()) {
            kind = "JWT";
            Matcher j = JWT.matcher(raw);
            j.find();
            headers.put("Authorization", "Bearer " + j.group(1));
        } else if (raw.contains(":") && looksLikeHeaders(raw)) {
            kind = raw.matches("(?s)^[A-Z]+ \\S+ HTTP/[0-9.]+.*") ? "Request" : "Header";
            for (String line : raw.split("\\r?\\n")) {
                if (line.isBlank()) {
                    break;
                }
                putLine(headers, line);
            }
        } else if (raw.contains("=")) {
            kind = "Cookie";
            headers.put("Cookie", raw.replaceAll("\\s*\\r?\\n\\s*", "; "));
        } else {
            kind = "Token";
            headers.put("Authorization", "Bearer " + raw);
        }
        List<HeaderRule> rules = new ArrayList<>();
        for (Map.Entry<String, String> e : headers.entrySet()) {
            if ("cookie".equalsIgnoreCase(e.getKey()) && splitCookies) {
                rules.addAll(splitCookie(e.getValue()));
            } else {
                rules.add(HeaderRule.of(e.getKey(), e.getValue(), RuleMode.REPLACE.name()));
            }
        }
        return new Result(rules, kind);
    }

    /** {@code a=1; b=2} -> one COOKIE_SET rule per cookie (name = cookie key). */
    public static List<HeaderRule> splitCookie(String cookieValue) {
        List<HeaderRule> out = new ArrayList<>();
        for (String part : Text.nz(cookieValue).split(";")) {
            String p = part.trim();
            int eq = p.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            out.add(HeaderRule.of(p.substring(0, eq).trim(), p.substring(eq + 1).trim(), RuleMode.COOKIE_SET.name()));
        }
        return out;
    }

    private static boolean looksLikeHeaders(String raw) {
        for (String line : raw.split("\\r?\\n")) {
            int c = line.indexOf(':');
            if (c > 0 && line.substring(0, c).trim().matches("[A-Za-z0-9-]+")) {
                return true;
            }
        }
        return false;
    }

    private static void putLine(Map<String, String> headers, String line) {
        String l = Text.nz(line).trim();
        int c = l.indexOf(':');
        if (c <= 0) {
            return;
        }
        String name = l.substring(0, c).trim();
        String value = l.substring(c + 1).trim();
        if (!name.matches("[A-Za-z0-9-]+") || !AUTH_HEADER.matcher(name).matches() || value.isEmpty()) {
            return;
        }
        String canon = name.toLowerCase(Locale.ROOT).equals("cookie") ? "Cookie"
                : name.toLowerCase(Locale.ROOT).equals("authorization") ? "Authorization" : name;
        headers.merge(canon, value, (a, b) -> "Cookie".equals(canon) ? a + "; " + b : b);
    }

    @SuppressWarnings("unchecked")
    private static String findToken(Object node, int depth) {
        if (depth > 4 || !(node instanceof Map<?, ?> m)) {
            return null;
        }
        Map<String, Object> map = (Map<String, Object>) m;
        for (String k : TOKEN_KEYS) {
            Object v = map.get(k);
            if (v instanceof String s && !s.isBlank()) {
                return s.trim();
            }
        }
        for (Object v : map.values()) {
            String t = findToken(v, depth + 1);
            if (t != null) {
                return t;
            }
        }
        return null;
    }
}
