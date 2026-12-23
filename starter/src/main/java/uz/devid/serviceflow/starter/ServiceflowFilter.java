package uz.devid.serviceflow.starter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.MDC;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingRequestWrapper;
import org.springframework.web.util.ContentCachingResponseWrapper;

/**
 * Records every request this application serves and makes its trace visible to outgoing calls.
 *
 * <p>Runs first in the chain so the timing includes filters such as security, and so the trace
 * is already set when a controller makes its own downstream request. Everything it does after
 * the application has answered is wrapped so a failure here can never change the response.
 */
public class ServiceflowFilter extends OncePerRequestFilter {

    private final ServiceflowProperties props;
    private final String service;
    private final FlowSender sender;
    private final Masker masker;
    private final AntPathMatcher matcher = new AntPathMatcher();

    public ServiceflowFilter(ServiceflowProperties props, String service, FlowSender sender, Masker masker) {
        this.props = props;
        this.service = service;
        this.sender = sender;
        this.masker = masker;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return props.getExcludePaths().stream().anyMatch(pattern -> matcher.match(pattern, path));
    }

    @Override
    protected boolean shouldNotFilterAsyncDispatch() {
        return false;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        TraceContext incoming = TraceContext.parse(request.getHeader(TraceContext.TRACEPARENT)).orElse(null);
        TraceContext own = new TraceContext(
                incoming != null ? incoming.traceId() : TraceContext.randomHex(16), TraceContext.randomHex(8));
        TraceContext.set(own);
        MDC.put("traceId", own.traceId());

        ContentCachingRequestWrapper wrappedRequest = new ContentCachingRequestWrapper(request, props.getMaxBodyBytes() * 4);
        ContentCachingResponseWrapper wrappedResponse = new ContentCachingResponseWrapper(response);
        long started = System.currentTimeMillis();
        long startedNanos = System.nanoTime();
        Throwable failure = null;
        try {
            chain.doFilter(wrappedRequest, wrappedResponse);
        } catch (IOException | ServletException | RuntimeException e) {
            failure = e;
            throw e;
        } finally {
            try {
                record(wrappedRequest, wrappedResponse, incoming, own, started,
                        (System.nanoTime() - startedNanos) / 1_000_000, failure);
            } catch (RuntimeException ignored) {
                // observing must never break serving
            }
            wrappedResponse.copyBodyToResponse();
            TraceContext.clear();
            MDC.remove("traceId");
        }
    }

    private void record(ContentCachingRequestWrapper request, ContentCachingResponseWrapper response,
            TraceContext incoming, TraceContext own, long started, long durationMs, Throwable failure) {
        double rate = props.getSampleRate();
        if (rate < 1.0 && ThreadLocalRandom.current().nextDouble() >= rate) return;

        Map<String, String> requestHeaders = new LinkedHashMap<>();
        for (String name : Collections.list(request.getHeaderNames())) requestHeaders.put(name, request.getHeader(name));
        Map<String, String> responseHeaders = new LinkedHashMap<>();
        for (String name : response.getHeaderNames()) responseHeaders.put(name, response.getHeader(name));

        sender.offer(new FlowEvent(
                UUID.randomUUID().toString(),
                own.traceId(),
                own.spanId(),
                incoming != null ? incoming.spanId() : null,
                service,
                FlowEvent.Direction.INBOUND,
                request.getHeader(TraceContext.SERVICE_HEADER),
                request.getMethod(),
                request.getRequestURI(),
                masker.maskQuery(request.getQueryString()),
                // an exception that escaped the application is turned into a 500 by the container only after we return
                failure != null && response.getStatus() < 400 ? 500 : response.getStatus(),
                started,
                durationMs,
                masker.maskHeaders(requestHeaders),
                masker.maskHeaders(responseHeaders),
                BodySupport.render(request.getContentAsByteArray(), request.getContentType(), props, masker),
                BodySupport.render(response.getContentAsByteArray(), response.getContentType(), props, masker),
                failure == null ? null : failure.getClass().getSimpleName() + ": " + failure.getMessage()));
    }
}
