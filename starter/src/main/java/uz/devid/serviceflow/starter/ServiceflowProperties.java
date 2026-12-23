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

    /** Any JSON or form field whose name contains one of these has its value replaced. */
    private List<String> maskedFields = List.of(
            "password", "passwd", "secret", "token", "authorization", "apikey", "api_key",
            "cardnumber", "card_number", "pan", "cvv", "cvc", "pin", "otp",
            "signature", "api-key", "session", "credential",
            "pincode", "otpcode", "smsotp", "cardpan", "cardno", "iban");

    /** Headers whose values are replaced. Compared case-insensitively. */
    private List<String> maskedHeaders = List.of(
            "authorization", "proxy-authorization", "cookie", "set-cookie", "x-api-key", "x-serviceflow-key",
            "x-serviceflow-read-key", "x-auth-token", "x-amz-security-token");

    /** Events waiting to be sent. When full, new events are dropped rather than slowing the app. */
    private int queueCapacity = 10_000;

    private int batchSize = 100;

    private Duration flushInterval = Duration.ofSeconds(1);

    private Duration sendTimeout = Duration.ofSeconds(2);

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
