package uz.devid.serviceflow.ingest;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** One side of one HTTP exchange, as reported by a service running the starter. */
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Entity
@Table(name = "flow_events", indexes = {
        @Index(name = "ix_flow_events_trace", columnList = "traceId"),
        @Index(name = "ix_flow_events_started", columnList = "startedAtMs")})
public class FlowEventRecord {

    @Id
    private String eventId;

    private String traceId;
    private String spanId;
    private String parentSpanId;
    private String service;
    private String direction;
    private String peer;
    private String method;

    @Column(length = 2048)
    private String path;

    @Column(length = 2048)
    private String query;

    private Integer status;
    private long startedAtMs;
    private long durationMs;

    @Column(columnDefinition = "TEXT")
    private String requestHeaders;

    @Column(columnDefinition = "TEXT")
    private String responseHeaders;

    @Column(columnDefinition = "TEXT")
    private String requestBody;

    @Column(columnDefinition = "TEXT")
    private String responseBody;

    @Column(length = 1024)
    private String error;
}
