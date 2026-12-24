package vn.kma.agent;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Tiện ích phân tích và tạo JSON gọn nhẹ, không phụ thuộc thư viện ngoài. Phục
 * vụ các payload JSON phẳng của Local Card Agent.
 */
public final class JsonUtil {

    private JsonUtil() {
    }

    public static String toJsonObject(Map<String, Object> fields) {
        StringBuilder sb = new StringBuilder();
        sb.append('{');
        boolean first = true;
        for (Map.Entry<String, Object> entry : fields.entrySet()) {
            if (entry.getValue() == null) {
                continue;
            }
            if (!first) {
                sb.append(',');
            }
            first = false;
            sb.append('"').append(escape(entry.getKey())).append("\":");
            Object v = entry.getValue();
            if (v instanceof String s) {
                sb.append('"').append(escape(s)).append('"');
            } else if (v instanceof Number || v instanceof Boolean) {
                sb.append(v);
            } else if (v instanceof Map<?, ?> map) {
                var nested = new LinkedHashMap<String, Object>();
                map.forEach((key, value) -> nested.put(String.valueOf(key), value));
                sb.append(toJsonObject(nested));
            } else if (v instanceof Iterable<?> values) {
                sb.append('[');
                boolean firstValue = true;
                for (Object value : values) {
                    if (!firstValue)
                        sb.append(',');
                    firstValue = false;
                    String wrapped = toJsonObject(Map.of("v", value));
                    sb.append(wrapped, 5, wrapped.length() - 1);
                }
                sb.append(']');
            } else {
                sb.append('"').append(escape(String.valueOf(v))).append('"');
            }
        }
        sb.append('}');
        return sb.toString();
    }

    /**
     * Phân tích JSON object phẳng (chỉ chứa cặp key-value kiểu chuỗi, số, boolean
     * hoặc null).
     */
    public static Map<String, String> parseFlatObject(String json) throws CardOperationException {
        if (json == null) {
            throw new CardOperationException("INVALID_JSON", 400, "Body JSON không được rỗng.");
        }
        String s = json.trim();
        if (s.length() < 2 || s.charAt(0) != '{' || s.charAt(s.length() - 1) != '}') {
            throw new CardOperationException("INVALID_JSON", 400, "Định dạng JSON không hợp lệ.");
        }

        Map<String, String> result = new LinkedHashMap<>();
        int i = 1;
        int end = s.length() - 1;
        while (i < end) {
            i = skipWhitespace(s, i, end);
            if (i >= end)
                break;

            if (s.charAt(i) != '"') {
                throw new CardOperationException("INVALID_JSON", 400, "Thiếu dấu ngoặc kép cho tên trường JSON.");
            }
            StringBuilder key = new StringBuilder();
            i = readJsonString(s, i, end, key);
            if (result.containsKey(key.toString()))
                throw invalidJson("Trường JSON bị lặp.");
            i = skipWhitespace(s, i, end);
            if (i >= end || s.charAt(i) != ':') {
                throw new CardOperationException("INVALID_JSON", 400, "Thiếu dấu ':' trong JSON.");
            }
            i = skipWhitespace(s, i + 1, end);
            if (i >= end) {
                throw new CardOperationException("INVALID_JSON", 400, "Thiếu giá trị trong JSON.");
            }

            if (s.charAt(i) == '"') {
                StringBuilder val = new StringBuilder();
                i = readJsonString(s, i, end, val);
                result.put(key.toString(), val.toString());
            } else {
                int start = i;
                while (i < end && s.charAt(i) != ',' && !Character.isWhitespace(s.charAt(i))) {
                    i++;
                }
                String token = s.substring(start, i);
                if (!token.matches("true|false|null|-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?"))
                    throw invalidJson("Giá trị JSON không hợp lệ hoặc không phải dữ liệu phẳng.");
                result.put(key.toString(), "null".equals(token) ? null : token);
            }

            i = skipWhitespace(s, i, end);
            if (i < end) {
                if (s.charAt(i) == ',') {
                    i++;
                    if (skipWhitespace(s, i, end) >= end)
                        throw invalidJson("JSON có dấu phẩy thừa.");
                } else {
                    throw new CardOperationException("INVALID_JSON", 400, "Ký tự không hợp lệ trong JSON.");
                }
            }
        }
        result.values().removeIf(java.util.Objects::isNull);
        return result;
    }

    private static CardOperationException invalidJson(String message) {
        return new CardOperationException("INVALID_JSON", 400, message);
    }

    private static int skipWhitespace(String s, int i, int end) {
        while (i < end && Character.isWhitespace(s.charAt(i))) {
            i++;
        }
        return i;
    }

    private static int readJsonString(String s, int i, int end, StringBuilder out) throws CardOperationException {
        i++; // skip opening quote
        while (i < end) {
            char c = s.charAt(i++);
            if (c == '"') {
                if (!java.nio.charset.StandardCharsets.UTF_8.newEncoder().canEncode(out))
                    throw invalidJson("Unicode JSON không hợp lệ.");
                return i;
            }
            if (c == '\\') {
                if (i >= end) {
                    throw new CardOperationException("INVALID_JSON", 400, "Chuỗi escape JSON bị cắt ngang.");
                }
                char esc = s.charAt(i++);
                switch (esc) {
                case '"' -> out.append('"');
                case '\\' -> out.append('\\');
                case '/' -> out.append('/');
                case 'b' -> out.append('\b');
                case 'f' -> out.append('\f');
                case 'n' -> out.append('\n');
                case 'r' -> out.append('\r');
                case 't' -> out.append('\t');
                case 'u' -> {
                    if (i + 4 > end) {
                        throw new CardOperationException("INVALID_JSON", 400, "Ký tự Unicode escape không hợp lệ.");
                    }
                    try {
                        out.append((char) Integer.parseInt(s.substring(i, i + 4), 16));
                    } catch (NumberFormatException e) {
                        throw invalidJson("Unicode escape không hợp lệ.");
                    }
                    i += 4;
                }
                default -> throw new CardOperationException("INVALID_JSON", 400, "Escape JSON không được hỗ trợ.");
                }
            } else {
                if (c < 0x20)
                    throw invalidJson("Chuỗi JSON có ký tự điều khiển chưa escape.");
                out.append(c);
            }
        }
        throw new CardOperationException("INVALID_JSON", 400, "Chuỗi JSON không có dấu ngoặc kép đóng.");
    }

    private static String escape(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
            case '"' -> sb.append("\\\"");
            case '\\' -> sb.append("\\\\");
            case '\b' -> sb.append("\\b");
            case '\f' -> sb.append("\\f");
            case '\n' -> sb.append("\\n");
            case '\r' -> sb.append("\\r");
            case '\t' -> sb.append("\\t");
            default -> {
                if (c < 0x20) {
                    sb.append(String.format("\\u%04x", (int) c));
                } else {
                    sb.append(c);
                }
            }
            }
        }
        return sb.toString();
    }
}
