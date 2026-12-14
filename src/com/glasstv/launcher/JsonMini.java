package com.glasstv.launcher;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class JsonMini {

    private JsonMini() {
    }

    public static String stringify(Object value) {
        StringBuilder builder = new StringBuilder();
        writeValue(builder, value);
        return builder.toString();
    }

    @SuppressWarnings("unchecked")
    private static void writeValue(StringBuilder builder, Object value) {
        if (value == null) {
            builder.append("null");
        } else if (value instanceof String) {
            writeString(builder, (String) value);
        } else if (value instanceof Number || value instanceof Boolean) {
            builder.append(value.toString());
        } else if (value instanceof Map) {
            builder.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet()) {
                if (!first) {
                    builder.append(',');
                }
                first = false;
                writeString(builder, String.valueOf(entry.getKey()));
                builder.append(':');
                writeValue(builder, entry.getValue());
            }
            builder.append('}');
        } else if (value instanceof List) {
            builder.append('[');
            boolean first = true;
            for (Object item : (List<Object>) value) {
                if (!first) {
                    builder.append(',');
                }
                first = false;
                writeValue(builder, item);
            }
            builder.append(']');
        } else {
            writeString(builder, value.toString());
        }
    }

    public static void writeString(StringBuilder builder, String text) {
        builder.append('"');
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            switch (ch) {
                case '"':
                    builder.append("\\\"");
                    break;
                case '\\':
                    builder.append("\\\\");
                    break;
                case '\b':
                    builder.append("\\b");
                    break;
                case '\f':
                    builder.append("\\f");
                    break;
                case '\n':
                    builder.append("\\n");
                    break;
                case '\r':
                    builder.append("\\r");
                    break;
                case '\t':
                    builder.append("\\t");
                    break;
                case '<':
                    builder.append("\\u003c");
                    break;
                case '>':
                    builder.append("\\u003e");
                    break;
                default:
                    if (ch < 0x20) {
                        builder.append(String.format("\\u%04x", (int) ch));
                    } else {
                        builder.append(ch);
                    }
            }
        }
        builder.append('"');
    }

    public static Object parse(String jsonText) {
        if (jsonText == null) {
            return null;
        }
        Parser parser = new Parser(jsonText);
        Object result = parser.parseValue();
        parser.skipWhitespace();
        if (parser.index != parser.source.length()) {
            throw new IllegalArgumentException("Unexpected trailing JSON characters at index " + parser.index);
        }
        return result;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> parseObject(String jsonText) {
        Object parsed = parse(jsonText);
        if (parsed instanceof Map) {
            return (Map<String, Object>) parsed;
        }
        return new LinkedHashMap<>();
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> asObject(Object value) {
        return value instanceof Map ? (Map<String, Object>) value : null;
    }

    @SuppressWarnings("unchecked")
    public static List<Object> asList(Object value) {
        return value instanceof List ? (List<Object>) value : null;
    }

    public static String asString(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    public static int asInt(Object value, int fallback) {
        if (value instanceof Number) {
            return ((Number) value).intValue();
        }
        if (value instanceof String) {
            try {
                return Integer.parseInt(((String) value).trim());
            } catch (NumberFormatException ignored) {
                return fallback;
            }
        }
        return fallback;
    }

    public static double asDouble(Object value, double fallback) {
        if (value instanceof Number) {
            return ((Number) value).doubleValue();
        }
        if (value instanceof String) {
            try {
                return Double.parseDouble(((String) value).trim());
            } catch (NumberFormatException ignored) {
                return fallback;
            }
        }
        return fallback;
    }

    public static boolean asBoolean(Object value, boolean fallback) {
        if (value instanceof Boolean) {
            return (Boolean) value;
        }
        if (value instanceof String) {
            return Boolean.parseBoolean(((String) value).trim());
        }
        return fallback;
    }

    private static final class Parser {
        final String source;
        int index;

        Parser(String source) {
            this.source = source;
        }

        void skipWhitespace() {
            while (index < source.length()) {
                char ch = source.charAt(index);
                if (ch == ' ' || ch == '\t' || ch == '\n' || ch == '\r') {
                    index++;
                } else {
                    break;
                }
            }
        }

        Object parseValue() {
            skipWhitespace();
            if (index >= source.length()) {
                throw new IllegalArgumentException("Unexpected end of JSON");
            }
            char ch = source.charAt(index);
            switch (ch) {
                case '{':
                    return parseObject();
                case '[':
                    return parseArray();
                case '"':
                    return parseString();
                case 't':
                    expectLiteral("true");
                    return Boolean.TRUE;
                case 'f':
                    expectLiteral("false");
                    return Boolean.FALSE;
                case 'n':
                    expectLiteral("null");
                    return null;
                default:
                    if (ch == '-' || (ch >= '0' && ch <= '9')) {
                        return parseNumber();
                    }
                    throw new IllegalArgumentException("Invalid JSON character '" + ch + "' at index " + index);
            }
        }

        Map<String, Object> parseObject() {
            index++;
            Map<String, Object> map = new LinkedHashMap<>();
            skipWhitespace();
            if (index < source.length() && source.charAt(index) == '}') {
                index++;
                return map;
            }
            while (true) {
                skipWhitespace();
                if (index >= source.length() || source.charAt(index) != '"') {
                    throw new IllegalArgumentException("Expected string key at index " + index);
                }
                String key = parseString();
                skipWhitespace();
                if (index >= source.length() || source.charAt(index) != ':') {
                    throw new IllegalArgumentException("Expected ':' at index " + index);
                }
                index++;
                Object value = parseValue();
                map.put(key, value);
                skipWhitespace();
                if (index >= source.length()) {
                    throw new IllegalArgumentException("Unterminated JSON object");
                }
                char delimiter = source.charAt(index++);
                if (delimiter == '}') {
                    return map;
                }
                if (delimiter != ',') {
                    throw new IllegalArgumentException("Expected ',' or '}' at index " + (index - 1));
                }
            }
        }

        List<Object> parseArray() {
            index++;
            List<Object> list = new ArrayList<>();
            skipWhitespace();
            if (index < source.length() && source.charAt(index) == ']') {
                index++;
                return list;
            }
            while (true) {
                list.add(parseValue());
                skipWhitespace();
                if (index >= source.length()) {
                    throw new IllegalArgumentException("Unterminated JSON array");
                }
                char delimiter = source.charAt(index++);
                if (delimiter == ']') {
                    return list;
                }
                if (delimiter != ',') {
                    throw new IllegalArgumentException("Expected ',' or ']' at index " + (index - 1));
                }
            }
        }

        String parseString() {
            index++;
            StringBuilder builder = new StringBuilder();
            while (index < source.length()) {
                char ch = source.charAt(index++);
                if (ch == '"') {
                    return builder.toString();
                }
                if (ch == '\\') {
                    if (index >= source.length()) {
                        throw new IllegalArgumentException("Unterminated escape sequence");
                    }
                    char esc = source.charAt(index++);
                    switch (esc) {
                        case '"':
                        case '\\':
                        case '/':
                            builder.append(esc);
                            break;
                        case 'b':
                            builder.append('\b');
                            break;
                        case 'f':
                            builder.append('\f');
                            break;
                        case 'n':
                            builder.append('\n');
                            break;
                        case 'r':
                            builder.append('\r');
                            break;
                        case 't':
                            builder.append('\t');
                            break;
                        case 'u':
                            if (index + 4 > source.length()) {
                                throw new IllegalArgumentException("Invalid unicode escape");
                            }
                            String hex = source.substring(index, index + 4);
                            builder.append((char) Integer.parseInt(hex, 16));
                            index += 4;
                            break;
                        default:
                            throw new IllegalArgumentException("Unknown escape '\\" + esc + "'");
                    }
                } else {
                    builder.append(ch);
                }
            }
            throw new IllegalArgumentException("Unterminated JSON string");
        }

        Number parseNumber() {
            int start = index;
            if (source.charAt(index) == '-') {
                index++;
            }
            while (index < source.length() && Character.isDigit(source.charAt(index))) {
                index++;
            }
            boolean isFloat = false;
            if (index < source.length() && source.charAt(index) == '.') {
                isFloat = true;
                index++;
                while (index < source.length() && Character.isDigit(source.charAt(index))) {
                    index++;
                }
            }
            if (index < source.length() && (source.charAt(index) == 'e' || source.charAt(index) == 'E')) {
                isFloat = true;
                index++;
                if (index < source.length() && (source.charAt(index) == '+' || source.charAt(index) == '-')) {
                    index++;
                }
                while (index < source.length() && Character.isDigit(source.charAt(index))) {
                    index++;
                }
            }
            String token = source.substring(start, index);
            if (isFloat) {
                return Double.parseDouble(token);
            }
            long parsedLong = Long.parseLong(token);
            if (parsedLong >= Integer.MIN_VALUE && parsedLong <= Integer.MAX_VALUE) {
                return (int) parsedLong;
            }
            return parsedLong;
        }

        void expectLiteral(String expected) {
            if (!source.startsWith(expected, index)) {
                throw new IllegalArgumentException("Expected '" + expected + "' at index " + index);
            }
            index += expected.length();
        }
    }
}
