package uz.devid.serviceflow.starter;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Removes secrets before anything leaves the process. Masking is applied to the whole body
 * first and only then is it cut to length, so a secret can never be sliced in half and leak a prefix.
 */
public final class Masker {

    static final String MASK = "***";

    private final ObjectMapper mapper = new ObjectMapper();
    private final List<String> fields;
    private final List<String> headers;
    private final Pattern jsonPair;
    private final Pattern formPair;

    public Masker(Collection<String> fields, Collection<String> headers) {
        this.fields = lower(fields);
        this.headers = lower(headers);
        String alternation = String.join("|", this.fields.stream().map(Pattern::quote).toList());
        // "...password...": "value"  and  ...password...=value
        this.jsonPair = this.fields.isEmpty() ? null
                : Pattern.compile("(\"[^\"]*(?:" + alternation + ")[^\"]*\"\\s*:\\s*)\"(?:\\\\.|[^\"\\\\])*\"", Pattern.CASE_INSENSITIVE);
        this.formPair = this.fields.isEmpty() ? null
                : Pattern.compile("([?&]?[^=&]*(?:" + alternation + ")[^=&]*=)[^&]*", Pattern.CASE_INSENSITIVE);
    }

    public Map<String, String> maskHeaders(Map<String, String> input) {
        Map<String, String> out = new LinkedHashMap<>();
        input.forEach((name, value) -> out.put(name,
                headers.contains(name.toLowerCase(Locale.ROOT)) || isSecret(name) ? MASK : value));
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
                decoded = java.net.URLDecoder.decode(name, java.nio.charset.StandardCharsets.UTF_8);
            } catch (IllegalArgumentException malformed) {
                decoded = name;
            }
            out.append(name).append('=').append(isSecret(decoded) ? MASK : pair.substring(eq + 1));
        }
        return out.toString();
    }

    /** Masks secrets in a JSON or form body; anything else is returned unchanged. */
    public String maskBody(String body, String contentType) {
        if (body == null || body.isEmpty() || fields.isEmpty()) return body;
        String type = contentType == null ? "" : contentType.toLowerCase(Locale.ROOT);
        if (type.contains("json") || body.stripLeading().startsWith("{") || body.stripLeading().startsWith("[")) {
            try {
                JsonNode tree = mapper.readTree(body);
                maskTree(tree);
                return mapper.writeValueAsString(tree);
            } catch (Exception notValidJson) {
                return jsonPair.matcher(body).replaceAll("$1\"" + MASK + "\"");
            }
        }
        if (type.contains("x-www-form-urlencoded")) {
            Matcher m = formPair.matcher(body);
            return m.replaceAll("$1" + Matcher.quoteReplacement(MASK));
        }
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
        String lower = name.toLowerCase(Locale.ROOT);
        List<String> words = null;
        for (String field : fields) {
            if (field.length() > 4) {
                if (lower.contains(field)) return true;
            } else {
                if (words == null) words = List.of(name.replaceAll("([a-z0-9])([A-Z])", "$1 $2").toLowerCase(Locale.ROOT).split("[^a-z0-9]+"));
                if (words.contains(field)) return true;
            }
        }
        return false;
    }

    private static List<String> lower(Collection<String> in) {
        return in.stream().map(s -> s.toLowerCase(Locale.ROOT)).toList();
    }
}
