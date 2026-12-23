package uz.devid.serviceflow.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class FlowMetricsTest {

    @Test
    void inboundWithACallerBecomesAServerAndAnEdgeSeries() {
        FlowMetrics metrics = new FlowMetrics();
        metrics.record("orders", "OUTBOUND", "localhost:8082", "GET", 200, 45);   // orders has reported, so it is a known service
        metrics.record("inventory", "INBOUND", "orders", "GET", 200, 40);
        metrics.record("inventory", "INBOUND", "orders", "GET", 500, 90);
        metrics.record("inventory", "INBOUND", null, "GET", 200, 10);

        String text = metrics.scrape();
        assertThat(text)
                .contains("serviceflow_server_requests_seconds_count{method=\"GET\",service=\"inventory\",status=\"2xx\"} 2")
                .contains("serviceflow_server_requests_seconds_count{method=\"GET\",service=\"inventory\",status=\"5xx\"} 1")
                .contains("serviceflow_edge_requests_seconds_count{source=\"orders\",status=\"2xx\",target=\"inventory\"} 1")
                .contains("serviceflow_edge_requests_seconds_count{source=\"orders\",status=\"5xx\",target=\"inventory\"} 1")
                .contains("serviceflow_ingested_events_total 4.0")
                .contains("serviceflow_server_requests_seconds_bucket");
    }

    @Test
    void outboundIsAClientSeriesByDestinationAndAFailedCallIsAnErrorClass() {
        FlowMetrics metrics = new FlowMetrics();
        metrics.record("orders", "OUTBOUND", "localhost:8082", "POST", null, 1200);

        assertThat(metrics.scrape())
                .contains("serviceflow_client_requests_seconds_count{method=\"POST\",peer=\"localhost:8082\",service=\"orders\",status=\"error\"} 1");
    }

    @Test
    void pathsNeverBecomeLabels() {
        FlowMetrics metrics = new FlowMetrics();
        metrics.record("orders", "INBOUND", null, "GET", 200, 5);
        assertThat(metrics.scrape()).doesNotContain("path=");
    }

    @Test
    void forgedCallerNamesAreLumpedTogetherAndCannotCrowdOutRealOnes() {
        FlowMetrics metrics = new FlowMetrics();
        for (int i = 0; i < 500; i++) metrics.record("svc", "INBOUND", "forged-" + i, "GET", 200, 1);
        metrics.record("good", "INBOUND", null, "GET", 200, 1);      // "good" reports itself afterwards...
        metrics.record("svc", "INBOUND", "good", "GET", 200, 1);     // ...and is still a source in its own right

        String text = metrics.scrape();
        assertThat(text.lines().filter(l -> l.startsWith("serviceflow_edge_requests_seconds_count")).count()).isEqualTo(2);
        assertThat(text).contains("source=\"other\"").contains("source=\"good\"").doesNotContain("forged-");
    }

    @Test
    void forgedHostsAndMethodsAreBoundedToo() {
        FlowMetrics metrics = new FlowMetrics();
        for (int i = 0; i < 500; i++) metrics.record("svc", "OUTBOUND", "host-" + i + ":80", "GET", 200, 1);
        metrics.record("svc", "OUTBOUND", "bad host with spaces", "FROB", 200, 1);

        String text = metrics.scrape();
        long hosts = text.lines().filter(l -> l.startsWith("serviceflow_client_requests_seconds_count")).count();
        assertThat(hosts).isLessThanOrEqualTo(202);   // 200 distinct + "other" (GET) + "other" (OTHER method)
        assertThat(text).contains("peer=\"other\"").contains("method=\"OTHER\"").doesNotContain("bad host");
    }
}
