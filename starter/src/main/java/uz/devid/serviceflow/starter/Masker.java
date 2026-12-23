package uz.devid.serviceflow.starter;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Removes secrets before anything leaves the process. It fails closed: a body it cannot parse is
 * dropped, never recorded as-is. Masking is applied to the whole body first and only then cut to
 * length, so a secret can never be sliced in half and leak a prefix. No regular expressions run over
 * request data, so a hostile body cannot make masking slow.
 */
public final class Masker {

    static final String MASK = "***";

    /** Longer names are treated as secret outright. */
    private static final int MAX_NAME = 256;

    /** Headers that carry a URL, whose query and fragment may hold tokens. */
    private static final List<String> URL_HEADERS = List.of("location", "referer", "content-location");

    private final ObjectMapper mapper = new ObjectMapper();
    private final List<String> fields;
    private final List<String> headers;
    /** Each configured short entry split into words, index-aligned with {@code fields}. */
    private final List<List<String>> shortFieldWords;

    public Masker(Collection<String> fields, Collection<String> headers) {
        this.fields = lower(fields);
        this.headers = lower(headers);
        this.shortFieldWords = this.fields.stream().map(f -> f.length() > 4 ? List.<String>of() : wordsOf(f)).toList();
    }

    public Map<String, String> maskHeaders(Map<String, String> input) {
        Map<String, String> out = new LinkedHashMap<>();
        input.forEach((name, value) -> {
            String lower = name.toLowerCase(Locale.ROOT);
            if (headers.contains(lower) || isSecret(name)) out.put(name, MASK);
            else if (URL_HEADERS.contains(lower)) out.put(name, maskUrl(value));
            else out.put(name, value);
        });
        return out;
    }

    /** Masks the values of secret parameters in a query string; names are URL-decoded before matching. */
    public String maskQuery(String query) {
        if (query == null || query.isEmpty() || fields.isEmpty()) return query;
        StringBuilder out = new StringBuilder();
        for (String pair : query.split("&", -1)) {
            if (out.length() > 0) out.append('&');
            int eq = pair.indexOf('=');
            if (eq < 0) { out.append(pair); continue; }
            String name = pair.substring(0, eq);
            String decoded;
            try {
                decoded = URLDecoder.decode(name, StandardCharsets.UTF_8);
            } catch (IllegalArgumentException malformed) {
                decoded = name;
            }
            out.append(name).append('=').append(isSecret(decoded) ? MASK : pair.substring(eq + 1));
        }
        return out.toString();
    }

    /** Masks secret parameters in the query and fragment of a URL. */
    String maskUrl(String url) {
        if (url == null || fields.isEmpty()) return url;
        int hash = url.indexOf('#');
        String beforeHash = hash < 0 ? url : url.substring(0, hash);
        String fragment = hash < 0 ? null : url.substring(hash + 1);
        int q = beforeHash.indexOf('?');
        String out = q < 0 ? beforeHash : beforeHash.substring(0, q + 1) + maskQuery(beforeHash.substring(q + 1));
        return fragment == null ? out : out + "#" + maskQuery(fragment);
    }

    /** Masks secrets in a JSON or form body; anything it cannot process is replaced by a placeholder. */
    public String maskBody(String body, String contentType) {
        if (body == null || body.isEmpty() || fields.isEmpty()) return body;
        String type = contentType == null ? "" : contentType.toLowerCase(Locale.ROOT);
        String start = body.stripLeading();
        if (type.contains("json") || start.startsWith("{") || start.startsWith("[")) {
            try {
                JsonNode tree = mapper.readTree(body);
                maskTree(tree);
                return mapper.writeValueAsString(tree);
            } catch (Exception notValidJson) {
                // cut off by a size limit or malformed: no safe way to find its secrets
                return "[body omitted: not valid JSON (truncated or malformed), so it cannot be masked]";
            }
        }
        if (type.contains("x-www-form-urlencoded")) return maskQuery(body);
        // XML, plain text and anything else: there is no safe way to find the secrets in it, so none of it is kept
        return "[body omitted: " + (type.isEmpty() ? "unknown type" : type) + " cannot be masked]";
    }

    private void maskTree(JsonNode node) {
        if (node instanceof ObjectNode object) {
            List<String> names = new ArrayList<>();
            Iterator<String> it = object.fieldNames();
            while (it.hasNext()) names.add(it.next());
            for (String name : names) {
                if (isSecret(name)) object.put(name, MASK);
                else maskTree(object.get(name));
            }
        } else if (node instanceof ArrayNode array) {
            array.forEach(this::maskTree);
        }
    }

    /**
     * Long names ("password", "token") match anywhere in the field name. Short ones ("pan", "pin", "otp")
     * must be a whole word, otherwise they would hide "company", "mapping" or "span" as well.
     */
    private boolean isSecret(String name) {
        // no real field is this long; treating it as secret also keeps matching cheap for hostile input
        if (name.length() > MAX_NAME) return true;
        String lower = name.toLowerCase(Locale.ROOT);
        List<String> words = null;
        for (int i = 0; i < fields.size(); i++) {
            String field = fields.get(i);
            if (field.length() > 4) {
                if (lower.contains(field)) return true;
            } else {
                if (lower.equals(field)) return true;
                if (words == null) words = wordsOf(name);
                // the entry is split the same way as the name, so "cvv2" or "2fa" still match
                if (containsSequence(words, shortFieldWords.get(i))) return true;
            }
        }
        return false;
    }

    /**
     * "cardPAN" -> card, pan; "PANNumber" -> pan, number; "cvv2" -> cvv, 2; "x-pin" -> x, pin.
     * One pass over the characters, so the cost grows with the length and no more.
     */
    static List<String> wordsOf(String name) {
        List<String> words = new ArrayList<>();
        StringBuilder word = new StringBuilder();
        int n = name.length();
        for (int i = 0; i < n; i++) {
            char c = name.charAt(i);
            boolean upper = c >= 'A' && c <= 'Z', lowerCase = c >= 'a' && c <= 'z', digit = c >= '0' && c <= '9';
            if (!(upper || lowerCase || digit)) {          // anything else separates words
                if (word.length() > 0) { words.add(word.toString()); word.setLength(0); }
                continue;
            }
            if (word.length() > 0) {
                char prev = name.charAt(i - 1);
                boolean prevDigit = prev >= '0' && prev <= '9', prevUpper = prev >= 'A' && prev <= 'Z', prevLower = prev >= 'a' && prev <= 'z';
                boolean nextLower = i + 1 < n && name.charAt(i + 1) >= 'a' && name.charAt(i + 1) <= 'z';
                boolean boundary = digit != prevDigit                      // letter <-> digit
                        || (prevLower && upper)                            // aB
                        || (prevUpper && upper && nextLower);              // ABc: the last capital starts the next word
                if (boundary) { words.add(word.toString()); word.setLength(0); }
            }
            word.append(upper ? (char) (c + 32) : c);
        }
        if (word.length() > 0) words.add(word.toString());
        return words;
    }

    private static boolean containsSequence(List<String> words, List<String> wanted) {
        if (wanted.isEmpty() || wanted.size() > words.size()) return false;
        for (int i = 0; i + wanted.size() <= words.size(); i++) {
            if (words.subList(i, i + wanted.size()).equals(wanted)) return true;
        }
        return false;
    }

    private static List<String> lower(Collection<String> in) {
        return in.stream().map(s -> s.toLowerCase(Locale.ROOT)).toList();
    }
}
