package preponderous.petcore;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A small JSON reader and writer, so the library has no dependencies. Objects read as
 * LinkedHashMap, arrays as ArrayList, numbers as Double, plus String, Boolean and null.
 */
public final class PetJson {
    /** Thrown for text that is not JSON. */
    public static final class ParseException extends RuntimeException {
        ParseException(String message) {
            super(message);
        }
    }

    private final String s;
    private int i;

    private PetJson(String s) {
        this.s = s;
    }

    public static Object parse(String text) {
        if (text == null) throw new ParseException("null text");
        PetJson p = new PetJson(text);
        Object v = p.value(0);
        p.ws();
        if (p.i != text.length()) throw new ParseException("trailing characters at " + p.i);
        return v;
    }

    private Object value(int depth) {
        if (depth > 64) throw new ParseException("too deep");
        ws();
        if (i >= s.length()) throw new ParseException("unexpected end");
        char c = s.charAt(i);
        if (c == '{') {
            i++;
            Map<String, Object> o = new LinkedHashMap<>();
            ws();
            if (i < s.length() && s.charAt(i) == '}') {
                i++;
                return o;
            }
            while (true) {
                ws();
                if (i >= s.length() || s.charAt(i) != '"') throw new ParseException("expected key at " + i);
                String k = str();
                ws();
                if (i >= s.length() || s.charAt(i) != ':') throw new ParseException("expected ':' at " + i);
                i++;
                o.put(k, value(depth + 1));
                ws();
                if (i < s.length() && s.charAt(i) == ',') {
                    i++;
                    continue;
                }
                if (i < s.length() && s.charAt(i) == '}') {
                    i++;
                    return o;
                }
                throw new ParseException("expected ',' or '}' at " + i);
            }
        }
        if (c == '[') {
            i++;
            List<Object> a = new ArrayList<>();
            ws();
            if (i < s.length() && s.charAt(i) == ']') {
                i++;
                return a;
            }
            while (true) {
                a.add(value(depth + 1));
                ws();
                if (i < s.length() && s.charAt(i) == ',') {
                    i++;
                    continue;
                }
                if (i < s.length() && s.charAt(i) == ']') {
                    i++;
                    return a;
                }
                throw new ParseException("expected ',' or ']' at " + i);
            }
        }
        if (c == '"') return str();
        if (s.startsWith("true", i)) {
            i += 4;
            return Boolean.TRUE;
        }
        if (s.startsWith("false", i)) {
            i += 5;
            return Boolean.FALSE;
        }
        if (s.startsWith("null", i)) {
            i += 4;
            return null;
        }
        int start = i;
        while (i < s.length() && "+-0123456789.eE".indexOf(s.charAt(i)) >= 0) i++;
        if (start == i) throw new ParseException("unexpected '" + c + "' at " + i);
        try {
            return Double.parseDouble(s.substring(start, i));
        } catch (NumberFormatException e) {
            throw new ParseException("bad number at " + start);
        }
    }

    private void ws() {
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c != ' ' && c != '\t' && c != '\n' && c != '\r') break;
            i++;
        }
    }

    private String str() {
        i++;
        StringBuilder sb = new StringBuilder();
        while (true) {
            if (i >= s.length()) throw new ParseException("unterminated string");
            char c = s.charAt(i++);
            if (c == '"') return sb.toString();
            if (c != '\\') {
                sb.append(c);
                continue;
            }
            if (i >= s.length()) throw new ParseException("bad escape");
            char e = s.charAt(i++);
            switch (e) {
                case '"': sb.append('"'); break;
                case '\\': sb.append('\\'); break;
                case '/': sb.append('/'); break;
                case 'b': sb.append('\b'); break;
                case 'f': sb.append('\f'); break;
                case 'n': sb.append('\n'); break;
                case 'r': sb.append('\r'); break;
                case 't': sb.append('\t'); break;
                case 'u':
                    if (i + 4 > s.length()) throw new ParseException("bad \\u escape");
                    try {
                        sb.append((char) Integer.parseInt(s.substring(i, i + 4), 16));
                    } catch (NumberFormatException ex) {
                        throw new ParseException("bad \\u escape");
                    }
                    i += 4;
                    break;
                default:
                    throw new ParseException("bad escape \\" + e);
            }
        }
    }

    // ------------------------------------------------------------------ writing

    public static String write(Object v) {
        StringBuilder sb = new StringBuilder();
        write(sb, v);
        return sb.toString();
    }

    @SuppressWarnings("unchecked")
    private static void write(StringBuilder sb, Object v) {
        if (v == null) {
            sb.append("null");
        } else if (v instanceof String) {
            quote(sb, (String) v);
        } else if (v instanceof Boolean) {
            sb.append(((Boolean) v) ? "true" : "false");
        } else if (v instanceof Integer || v instanceof Long) {
            sb.append(v);
        } else if (v instanceof Number) {
            sb.append(number(((Number) v).doubleValue()));
        } else if (v instanceof Map) {
            sb.append('{');
            boolean first = true;
            for (Map.Entry<String, Object> e : ((Map<String, Object>) v).entrySet()) {
                if (!first) sb.append(',');
                first = false;
                quote(sb, e.getKey());
                sb.append(':');
                write(sb, e.getValue());
            }
            sb.append('}');
        } else if (v instanceof Iterable) {
            sb.append('[');
            boolean first = true;
            for (Object x : (Iterable<Object>) v) {
                if (!first) sb.append(',');
                first = false;
                write(sb, x);
            }
            sb.append(']');
        } else {
            throw new IllegalArgumentException("cannot write " + v.getClass());
        }
    }

    /** Finite numbers; whole ones without a fraction; NaN and infinities as 0. */
    public static String number(double d) {
        if (Double.isNaN(d) || Double.isInfinite(d)) return "0";
        if (d == Math.floor(d) && Math.abs(d) < 1e15) return Long.toString((long) d);
        return Double.toString(d);
    }

    public static void quote(StringBuilder sb, String s) {
        sb.append('"');
        for (int k = 0; k < s.length(); k++) {
            char c = s.charAt(k);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
            }
        }
        sb.append('"');
    }

    // ------------------------------------------------------------------ reading helpers

    static Object get(Map<String, Object> o, String key) {
        return o == null ? null : o.get(key);
    }

    /** A number rounded half-to-even to an int, or the fallback for anything else. */
    static int integer(Map<String, Object> o, String key, int fallback) {
        Object v = get(o, key);
        if (!(v instanceof Double)) return fallback;
        double d = (Double) v;
        if (Double.isNaN(d) || Double.isInfinite(d)) return fallback;
        double r = Math.rint(d);
        if (r > Integer.MAX_VALUE) return Integer.MAX_VALUE;
        if (r < Integer.MIN_VALUE) return Integer.MIN_VALUE;
        return (int) r;
    }

    static double num(Map<String, Object> o, String key, double fallback) {
        Object v = get(o, key);
        return v instanceof Double ? (Double) v : fallback;
    }

    static String str(Map<String, Object> o, String key) {
        Object v = get(o, key);
        return v instanceof String ? (String) v : "";
    }

    static boolean bool(Map<String, Object> o, String key) {
        Object v = get(o, key);
        return v instanceof Boolean && (Boolean) v;
    }
}
