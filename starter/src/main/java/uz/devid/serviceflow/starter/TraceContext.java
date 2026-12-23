package uz.devid.serviceflow.starter;

import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The trace and span of the exchange running on this thread, in W3C {@code traceparent} terms,
 * so the headers this starter writes are readable by any other tracing tool too.
 */
public final class TraceContext {

    public static final String TRACEPARENT = "traceparent";
    public static final String SERVICE_HEADER = "X-Serviceflow-Service";

    private static final Pattern PARENT = Pattern.compile("^00-([0-9a-f]{32})-([0-9a-f]{16})-[0-9a-f]{2}$");
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final ThreadLocal<TraceContext> CURRENT = new ThreadLocal<>();

    private final String traceId;
    private final String spanId;

    public TraceContext(String traceId, String spanId) {
        this.traceId = traceId;
        this.spanId = spanId;
    }

    public String traceId() { return traceId; }
    public String spanId() { return spanId; }

    public String toTraceparent() { return "00-" + traceId + "-" + spanId + "-01"; }

    public static Optional<TraceContext> current() { return Optional.ofNullable(CURRENT.get()); }

    public static void set(TraceContext context) { CURRENT.set(context); }

    public static void clear() { CURRENT.remove(); }

    /** A fresh span in the same trace, or a brand-new trace if none is running. */
    public static TraceContext child() {
        TraceContext parent = CURRENT.get();
        return new TraceContext(parent != null ? parent.traceId : randomHex(16), randomHex(8));
    }

    /** Parses an incoming traceparent into the caller's trace and span; empty if absent or malformed. */
    public static Optional<TraceContext> parse(String header) {
        if (header == null) return Optional.empty();
        Matcher m = PARENT.matcher(header.trim().toLowerCase());
        return m.matches() ? Optional.of(new TraceContext(m.group(1), m.group(2))) : Optional.empty();
    }

    public static String randomHex(int bytes) {
        byte[] raw = new byte[bytes];
        RANDOM.nextBytes(raw);
        return HexFormat.of().formatHex(raw);
    }
}
