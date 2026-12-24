package uz.devid.serviceflow.starter;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Everything the starter reads, under {@code serviceflow.*}. The only property a project must
 * set is {@code serviceflow.collector-url}; with it unset the starter does nothing at all.
 */
@ConfigurationProperties(prefix = "serviceflow")
public class ServiceflowProperties {

    /** Where batches of events are POSTed, e.g. http://collector:8080/api/ingest. */
    private String collectorUrl;

    /** Sent as X-Serviceflow-Key when the collector requires one. */
    private String apiKey;

    /** Name this application is known by in the flow. Defaults to spring.application.name. */
    private String serviceName;

    /** Master switch, for turning capture off without removing the collector URL. */
    private boolean enabled = true;

    /** Fraction of exchanges recorded, 0.0 to 1.0. Trace headers are propagated either way. */
    private double sampleRate = 1.0;

    /** Record request and response bodies. Headers, status and timing are always recorded. */
    private boolean captureBodies = true;

    /**
     * Include exception messages in the recorded error. Off by default: messages often carry values
     * (SQL parameters, URLs with tokens) that no masking rule can recognise. The class name is always kept.
     */
    private boolean captureErrorMessages = false;

    /** Bodies longer than this are cut (after masking). */
    private int maxBodyBytes = 8192;

    /** Ant-style paths never recorded. */
    private List<String> excludePaths = List.of("/actuator/**", "/error", "/favicon.ico", "/static/**");

    static final List<String> DEFAULT_MASKED_FIELDS = List.of(
            "password", "passwd", "secret", "token", "authorization", "apikey", "api_key",
            "cardnumber", "card_number", "pan", "cvv", "cvc", "pin", "otp",
            "signature", "api-key", "session", "credential",
            "pincode", "otpcode", "smsotp", "cardpan", "cardno", "iban");

    static final List<String> DEFAULT_MASKED_HEADERS = List.of(
            "authorization", "proxy-authorization", "cookie", "set-cookie", "x-api-key", "x-serviceflow-key",
            "x-serviceflow-read-key", "x-auth-token", "x-amz-security-token");

    /**
     * Replaces the built-in list of masked field names. To add names, use {@code additionalMaskedFields}
     * instead, which keeps the built-in ones.
     */
    private List<String> maskedFields = DEFAULT_MASKED_FIELDS;

    /** Names masked in addition to the built-in (or replaced) list. The safe way to add your own. */
    private List<String> additionalMaskedFields = List.of();

    /** Replaces the built-in list of masked headers. Compared case-insensitively. */
    private List<String> maskedHeaders = DEFAULT_MASKED_HEADERS;

    /** Headers masked in addition to the built-in (or replaced) list. */
    private List<String> additionalMaskedHeaders = List.of();

    /** Events waiting to be sent. When full, new events are dropped rather than slowing the app. */
    private int queueCapacity = 10_000;

    private int batchSize = 100;

    private Duration flushInterval = Duration.ofSeconds(1);

    private Duration sendTimeout = Duration.ofSeconds(2);

    /** Show the map inside this application instead of sending to a collector. */
    @org.springframework.boot.context.properties.NestedConfigurationProperty
    private final uz.devid.serviceflow.starter.embedded.EmbeddedProperties embedded = new uz.devid.serviceflow.starter.embedded.EmbeddedProperties();

    public uz.devid.serviceflow.starter.embedded.EmbeddedProperties getEmbedded() { return embedded; }
    /**
     * Names for called addresses, as {@code host/path-prefix=name}, for example {@code api.example.com/mw/loan=loan-service}.
     * The longest matching prefix wins. For an API gateway that fronts several services.
     */
    private List<String> peerNames = List.of();

    /**
     * Without a matching peer name, name a called address after its host plus this many path segments
     * (2 turns api.example.com/mw/loan/v1/x into api.example.com/mw/loan). 0 means the host alone.
     */
    private int peerPathDepth = 0;

    public List<String> getPeerNames() { return peerNames; }
    public void setPeerNames(List<String> peerNames) { this.peerNames = peerNames; }
    public int getPeerPathDepth() { return peerPathDepth; }
    public void setPeerPathDepth(int peerPathDepth) { this.peerPathDepth = peerPathDepth; }
    public String getCollectorUrl() { return collectorUrl; }
    public void setCollectorUrl(String collectorUrl) { this.collectorUrl = collectorUrl; }
    public String getApiKey() { return apiKey; }
    public void setApiKey(String apiKey) { this.apiKey = apiKey; }
    public String getServiceName() { return serviceName; }
    public void setServiceName(String serviceName) { this.serviceName = serviceName; }
    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public double getSampleRate() { return sampleRate; }
    public void setSampleRate(double sampleRate) { this.sampleRate = sampleRate; }
    public boolean isCaptureBodies() { return captureBodies; }
    public void setCaptureBodies(boolean captureBodies) { this.captureBodies = captureBodies; }
    public boolean isCaptureErrorMessages() { return captureErrorMessages; }
    public void setCaptureErrorMessages(boolean captureErrorMessages) { this.captureErrorMessages = captureErrorMessages; }
    public int getMaxBodyBytes() { return maxBodyBytes; }
    public void setMaxBodyBytes(int maxBodyBytes) { this.maxBodyBytes = maxBodyBytes; }
    public List<String> getExcludePaths() { return excludePaths; }
    public void setExcludePaths(List<String> excludePaths) { this.excludePaths = excludePaths; }
    public List<String> getMaskedFields() { return maskedFields; }
    public void setMaskedFields(List<String> maskedFields) { this.maskedFields = maskedFields; }
    public List<String> getAdditionalMaskedFields() { return additionalMaskedFields; }
    public void setAdditionalMaskedFields(List<String> additionalMaskedFields) { this.additionalMaskedFields = additionalMaskedFields; }
    public List<String> getAdditionalMaskedHeaders() { return additionalMaskedHeaders; }
    public void setAdditionalMaskedHeaders(List<String> additionalMaskedHeaders) { this.additionalMaskedHeaders = additionalMaskedHeaders; }

    /** The field names actually masked: the configured list plus the additional names, without repeats. */
    public List<String> effectiveMaskedFields() { return union(maskedFields, additionalMaskedFields); }

    /** The headers actually masked. */
    public List<String> effectiveMaskedHeaders() { return union(maskedHeaders, additionalMaskedHeaders); }

    /** Built-in field names that are no longer masked because {@code maskedFields} was replaced without them. */
    public List<String> droppedDefaultFields() {
        List<String> effective = effectiveMaskedFields().stream().map(String::toLowerCase).toList();
        return DEFAULT_MASKED_FIELDS.stream().filter(f -> !effective.contains(f)).toList();
    }

    /** Built-in header names that are no longer masked. */
    public List<String> droppedDefaultHeaders() {
        List<String> effective = effectiveMaskedHeaders().stream().map(String::toLowerCase).toList();
        return DEFAULT_MASKED_HEADERS.stream().filter(h -> !effective.contains(h)).toList();
    }

    private static List<String> union(List<String> a, List<String> b) {
        return java.util.stream.Stream.concat(a.stream(), b.stream()).map(String::trim).filter(x -> !x.isEmpty()).distinct().toList();
    }

    public List<String> getMaskedHeaders() { return maskedHeaders; }
    public void setMaskedHeaders(List<String> maskedHeaders) { this.maskedHeaders = maskedHeaders; }
    public int getQueueCapacity() { return queueCapacity; }
    public void setQueueCapacity(int queueCapacity) { this.queueCapacity = queueCapacity; }
    public int getBatchSize() { return batchSize; }
    public void setBatchSize(int batchSize) { this.batchSize = batchSize; }
    public Duration getFlushInterval() { return flushInterval; }
    public void setFlushInterval(Duration flushInterval) { this.flushInterval = flushInterval; }
    public Duration getSendTimeout() { return sendTimeout; }
    public void setSendTimeout(Duration sendTimeout) { this.sendTimeout = sendTimeout; }
}
