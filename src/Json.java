import java.util.*;

/** Tiny dependency-free JSON parser — just enough for Mojang / Modrinth / Fabric APIs. */
public final class Json {
    private final String s; private int i;
    private Json(String s) { this.s = s; }

    public static Object parse(String text) {
        Json p = new Json(text); p.ws();
        Object v = p.value(); p.ws();
        return v;
    }
    private void ws() { while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++; }
    private Object value() {
        if (i >= s.length()) throw new IllegalArgumentException("Unexpected end of JSON");
        char c = s.charAt(i);
        return switch (c) {
            case '{' -> object();
            case '[' -> array();
            case '"' -> string();
            case 't' -> { expect("true"); yield Boolean.TRUE; }
            case 'f' -> { expect("false"); yield Boolean.FALSE; }
            case 'n' -> { expect("null"); yield null; }
            default -> number();
        };
    }
    private void expect(String lit) {
        if (!s.startsWith(lit, i)) throw new IllegalArgumentException("Bad JSON at " + i);
        i += lit.length();
    }
    private Map<String,Object> object() {
        Map<String,Object> m = new LinkedHashMap<>(); i++; ws();
        if (peek('}')) { i++; return m; }
        while (true) {
            ws(); String k = string(); ws(); expectChar(':'); ws();
            m.put(k, value()); ws();
            if (peek(',')) { i++; continue; }
            expectChar('}'); return m;
        }
    }
    private List<Object> array() {
        List<Object> l = new ArrayList<>(); i++; ws();
        if (peek(']')) { i++; return l; }
        while (true) {
            ws(); l.add(value()); ws();
            if (peek(',')) { i++; continue; }
            expectChar(']'); return l;
        }
    }
    private boolean peek(char c) { return i < s.length() && s.charAt(i) == c; }
    private void expectChar(char c) {
        if (!peek(c)) throw new IllegalArgumentException("Expected '" + c + "' at " + i);
        i++;
    }
    private String string() {
        expectChar('"'); StringBuilder b = new StringBuilder();
        while (i < s.length()) {
            char c = s.charAt(i++);
            if (c == '"') return b.toString();
            if (c == '\\') {
                char e = s.charAt(i++);
                switch (e) {
                    case '"' -> b.append('"'); case '\\' -> b.append('\\');
                    case '/' -> b.append('/'); case 'b' -> b.append('\b');
                    case 'f' -> b.append('\f'); case 'n' -> b.append('\n');
                    case 'r' -> b.append('\r'); case 't' -> b.append('\t');
                    case 'u' -> { b.append((char) Integer.parseInt(s.substring(i, i + 4), 16)); i += 4; }
                    default -> b.append(e);
                }
            } else b.append(c);
        }
        throw new IllegalArgumentException("Unterminated string");
    }
    private Object number() {
        int st = i;
        while (i < s.length() && "-+0123456789.eE".indexOf(s.charAt(i)) >= 0) i++;
        String n = s.substring(st, i);
        try { return n.contains(".") || n.contains("e") || n.contains("E") ? (Object) Double.parseDouble(n) : (Object) Long.parseLong(n); }
        catch (NumberFormatException ex) { throw new IllegalArgumentException("Bad number: " + n); }
    }

    // ---- helpers (make the engine code readable) ----
    @SuppressWarnings("unchecked")
    public static Map<String,Object> obj(Object o) { return o instanceof Map ? (Map<String,Object>) o : Map.of(); }
    @SuppressWarnings("unchecked")
    public static List<Object> arr(Object o) { return o instanceof List ? (List<Object>) o : List.of(); }
    public static String str(Object o) { return o == null ? null : o.toString(); }
    public static Map<String,Object> get(Map<String,Object> m, String k) { return obj(m.get(k)); }
    public static String getStr(Map<String,Object> m, String k) { return str(m.get(k)); }
    public static long getLong(Map<String,Object> m, String k, long d) {
        Object v = m.get(k); return v instanceof Number n ? n.longValue() : d;
    }

    /** Minimal writer for our own settings file (strings/numbers/bools/lists/maps only). */
    public static String stringify(Object o) {
        StringBuilder b = new StringBuilder(); write(o, b); return b.toString();
    }
    private static void write(Object o, StringBuilder b) {
        if (o == null) b.append("null");
        else if (o instanceof String st) {
            b.append('"');
            for (char c : st.toCharArray()) switch (c) {
                case '"' -> b.append("\\\""); case '\\' -> b.append("\\\\");
                case '\n' -> b.append("\\n"); case '\r' -> b.append("\\r"); case '\t' -> b.append("\\t");
                default -> { if (c < 0x20) b.append(String.format("\\u%04x", (int) c)); else b.append(c); }
            }
            b.append('"');
        } else if (o instanceof Number || o instanceof Boolean) b.append(o);
        else if (o instanceof Map<?,?> m) {
            b.append('{'); boolean f = true;
            for (var e : m.entrySet()) { if (!f) b.append(','); f = false; write(e.getKey().toString(), b); b.append(':'); write(e.getValue(), b); }
            b.append('}');
        } else if (o instanceof Iterable<?> it) {
            b.append('['); boolean f = true;
            for (var v : it) { if (!f) b.append(','); f = false; write(v, b); }
            b.append(']');
        } else write(o.toString(), b);
    }
}
