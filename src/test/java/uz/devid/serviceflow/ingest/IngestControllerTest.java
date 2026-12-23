package uz.devid.serviceflow.ingest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

class IngestControllerTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private FlowEventRepository repository;
    private IngestController controller;

    @BeforeEach
    void setUp() {
        repository = mock(FlowEventRepository.class);
        controller = new IngestController(repository, mapper, new FlowMetrics(), mock(LiveFeed.class));
        ReflectionTestUtils.setField(controller, "ingestKey", "k");
        ReflectionTestUtils.setField(controller, "readKey", "r");
        ReflectionTestUtils.setField(controller, "openIngest", false);
    }

    private ObjectNode event(String id, String direction) {
        ObjectNode e = mapper.createObjectNode();
        e.put("eventId", id).put("direction", direction).put("service", "svc").put("method", "GET")
                .put("path", "/x").put("startedAtMs", 1).put("durationMs", 2);
        return e;
    }

    @SuppressWarnings("unchecked")
    private List<FlowEventRecord> saved() {
        ArgumentCaptor<List<FlowEventRecord>> captor = ArgumentCaptor.forClass(List.class);
        verify(repository).saveAll(captor.capture());
        return captor.getValue();
    }

    @Test
    void oversizedAndNulContainingFieldsAreCutAndCleaned() {
        ObjectNode e = event("a", "INBOUND");
        e.put("peer", "p".repeat(5_000)).put("service", "s\u0000vc").put("requestBody", "b".repeat(200_000));
        ArrayNode events = mapper.createArrayNode().add(e);
        controller.ingest("k", mapper.createObjectNode().set("events", events));

        FlowEventRecord r = saved().get(0);
        assertThat(r.getPeer()).hasSize(255);
        assertThat(r.getService()).isEqualTo("svc");
        assertThat(r.getRequestBody()).hasSize(65_536);
    }

    @Test
    void aMalformedEventIsSkippedAndTheRestOfTheBatchIsKept() {
        ArrayNode events = mapper.createArrayNode().add(event("good", "INBOUND")).add(event("bad", "SIDEWAYS"))
                .add(mapper.createObjectNode().put("direction", "INBOUND"));
        controller.ingest("k", mapper.createObjectNode().set("events", events));

        assertThat(saved()).extracting(FlowEventRecord::getEventId).containsExactly("good");
    }

    @Test
    void anOversizedBatchIsRejectedAndNothingIsStored() {
        ArrayNode events = mapper.createArrayNode();
        for (int i = 0; i < 1_001; i++) events.add(event("e" + i, "INBOUND"));
        var response = controller.ingest("k", mapper.createObjectNode().set("events", events));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.PAYLOAD_TOO_LARGE);
        org.mockito.Mockito.verifyNoInteractions(repository);
    }

    @Test
    void aWrongOrMissingKeyStoresNothing() {
        var response = controller.ingest("nope", mapper.createObjectNode().set("events", mapper.createArrayNode().add(event("a", "INBOUND"))));
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        org.mockito.Mockito.verifyNoInteractions(repository);
    }
}
