package uz.devid.serviceflow.starter;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** Decides which bodies are worth recording and turns the bytes into masked, bounded text. */
final class BodySupport {

    /** Bodies above this are not even decoded: a 200 MB download is not a trace. */
    static final int HARD_LIMIT_BYTES = 1_048_576;

    private BodySupport() {}

    /** Text-like content only; binary downloads and streams are skipped. */
    static boolean recordable(String contentType) {
        if (contentType == null) return true;
        String type = contentType.toLowerCase(Locale.ROOT);
        if (type.contains("event-stream")) return false;
        return type.contains("json") || type.contains("xml") || type.startsWith("text/")
                || type.contains("x-www-form-urlencoded");
    }

    static String render(byte[] bytes, String contentType, ServiceflowProperties props, Masker masker) {
        if (!props.isCaptureBodies() || bytes == null || bytes.length == 0) return null;
        if (!recordable(contentType)) return "[" + (contentType == null ? "body" : contentType) + " omitted, " + bytes.length + " bytes]";
        if (bytes.length > HARD_LIMIT_BYTES) return "[body omitted, " + bytes.length + " bytes]";
        String text = new String(bytes, charset(contentType));
        String masked = masker.maskBody(text, contentType);
        int max = props.getMaxBodyBytes();
        if (masked.length() <= max) return masked;
        return masked.substring(0, max) + "…[truncated " + (masked.length() - max) + " chars]";
    }

    /** The class name, plus the message only when the operator has opted in. */
    static String describe(Throwable failure, ServiceflowProperties props) {
        if (failure == null) return null;
        // the container wraps what the application threw; the wrapper says nothing useful
        while (failure.getCause() != null && failure.getClass().getSimpleName().endsWith("ServletException")) failure = failure.getCause();
        String name = failure.getClass().getSimpleName();
        return props.isCaptureErrorMessages() && failure.getMessage() != null ? name + ": " + failure.getMessage() : name;
    }

    /** A caller-supplied service name is only trusted if it looks like one; otherwise it is ignored. */
    static String cleanServiceName(String value) {
        return value != null && value.matches("[A-Za-z0-9._:-]{1,64}") ? value : null;
    }

    private static Charset charset(String contentType) {
        if (contentType != null) {
            int at = contentType.toLowerCase(Locale.ROOT).indexOf("charset=");
            if (at >= 0) {
                try {
                    return Charset.forName(contentType.substring(at + 8).replace("\"", "").split(";")[0].trim());
                } catch (RuntimeException ignored) {
                    // fall through to UTF-8
                }
            }
        }
        return StandardCharsets.UTF_8;
    }
}
