package uz.devid.serviceflow.starter;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.SequenceInputStream;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpRequest;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.util.AntPathMatcher;

/**
 * The outgoing half: stamps every call made through RestTemplate or RestClient with the current
 * trace and records it. It reads the response body to show it, then hands the application an
 * identical, re-readable response, so what the caller sees is unchanged.
 */
public class ServiceflowClientInterceptor implements ClientHttpRequestInterceptor {

    private final ServiceflowProperties props;
    private final String service;
    private final FlowSender sender;
    private final Masker masker;
    private final AntPathMatcher matcher = new AntPathMatcher();
    private final PeerNamer peers;

    public ServiceflowClientInterceptor(ServiceflowProperties props, String service, FlowSender sender, Masker masker) {
        this.props = props;
        this.peers = new PeerNamer(props.getPeerNames(), props.getPeerPathDepth());
        this.service = service;
        this.sender = sender;
        this.masker = masker;
    }

    @Override
    public ClientHttpResponse intercept(HttpRequest request, byte[] body, ClientHttpRequestExecution execution)
            throws IOException {
        TraceContext parent = TraceContext.current().orElse(null);
        TraceContext span = TraceContext.child();
        request.getHeaders().set(TraceContext.TRACEPARENT, span.toTraceparent());
        request.getHeaders().set(TraceContext.SERVICE_HEADER, service);

        long started = System.currentTimeMillis();
        long startedNanos = System.nanoTime();
        ClientHttpResponse response = null;
        Throwable failure = null;
        try {
            response = execution.execute(request, body);
            return response = replayable(response);
        } catch (IOException | RuntimeException e) {
            failure = e;
            throw e;
        } finally {
            try {
                record(request, body, response, parent, span, started, (System.nanoTime() - startedNanos) / 1_000_000, failure);
            } catch (RuntimeException ignored) {
                // observing must never break calling
            }
        }
    }

    private void record(HttpRequest request, byte[] body, ClientHttpResponse response, TraceContext parent,
            TraceContext span, long started, long durationMs, Throwable failure) throws IOException {
        double rate = props.getSampleRate();
        if (rate < 1.0 && ThreadLocalRandom.current().nextDouble() >= rate) return;

        URI uri = request.getURI();
        if (props.getExcludePaths().stream().anyMatch(pattern -> matcher.match(pattern, uri.getPath()))) return;
        Integer status = null;
        Map<String, String> responseHeaders = new LinkedHashMap<>();
        String responseBody = null;
        if (response != null) {
            HttpStatusCode code = response.getStatusCode();
            status = code.value();
            response.getHeaders().forEach((name, values) -> responseHeaders.put(name, String.join(",", values)));
            if (response instanceof Replayable replay) {
                responseBody = replay.bytes() == null
                        ? "[body omitted, larger than " + BodySupport.HARD_LIMIT_BYTES + " bytes]"
                        : BodySupport.render(replay.bytes(), response.getHeaders().getFirst(HttpHeaders.CONTENT_TYPE), props, masker);
            }
        }
        Map<String, String> requestHeaders = new LinkedHashMap<>();
        request.getHeaders().forEach((name, values) -> requestHeaders.put(name, String.join(",", values)));

        sender.offer(new FlowEvent(
                UUID.randomUUID().toString(),
                span.traceId(),
                span.spanId(),
                parent != null ? parent.spanId() : null,
                service,
                FlowEvent.Direction.OUTBOUND,
                peers.name(uri),
                request.getMethod().name(),
                uri.getPath(),
                masker.maskQuery(uri.getRawQuery()),
                status,
                started,
                durationMs,
                masker.maskHeaders(requestHeaders),
                masker.maskHeaders(responseHeaders),
                BodySupport.render(body, request.getHeaders().getFirst(HttpHeaders.CONTENT_TYPE), props, masker),
                responseBody,
                BodySupport.describe(failure, props)));
    }

    /**
     * Buffers up to the size limit of a recordable response so it can be both shown and still consumed.
     * Reads at most limit+1 bytes: a bigger (or endless, chunked) body is not held in memory; what was read is
     * put back in front of the unread rest, and the body is recorded as omitted.
     */
    private ClientHttpResponse replayable(ClientHttpResponse response) throws IOException {
        if (!props.isCaptureBodies()) return response;
        String type = response.getHeaders().getFirst(HttpHeaders.CONTENT_TYPE);
        if (type == null || !BodySupport.recordable(type)) return response;
        InputStream body = response.getBody();
        byte[] head = body.readNBytes(BodySupport.HARD_LIMIT_BYTES + 1);
        if (head.length <= BodySupport.HARD_LIMIT_BYTES) return new Replayable(response, head, null);
        return new Replayable(response, head, body);
    }

    private static final class Replayable implements ClientHttpResponse {
        private final ClientHttpResponse delegate;
        private final byte[] bytes;
        private final InputStream rest;   // non-null when the body was too big to keep

        Replayable(ClientHttpResponse delegate, byte[] bytes, InputStream rest) {
            this.delegate = delegate;
            this.bytes = bytes;
            this.rest = rest;
        }

        /** The body for the event, or null when it was too big to record. */
        byte[] bytes() { return rest == null ? bytes : null; }

        long size() { return rest == null ? bytes.length : -1; }

        @Override public HttpStatusCode getStatusCode() throws IOException { return delegate.getStatusCode(); }
        @Override public String getStatusText() throws IOException { return delegate.getStatusText(); }
        @Override public HttpHeaders getHeaders() { return delegate.getHeaders(); }
        @Override public InputStream getBody() {
            ByteArrayInputStream head = new ByteArrayInputStream(bytes);
            return rest == null ? head : new SequenceInputStream(head, rest);
        }
        @Override public void close() { delegate.close(); }
    }
}
