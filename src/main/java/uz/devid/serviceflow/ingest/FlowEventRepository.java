package uz.devid.serviceflow.ingest;

import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface FlowEventRepository extends JpaRepository<FlowEventRecord, String> {

    List<FlowEventRecord> findByTraceIdOrderByStartedAtMsAsc(String traceId);

    List<FlowEventRecord> findByOrderByStartedAtMsDesc(Pageable page);

    List<FlowEventRecord> findByServiceOrderByStartedAtMsDesc(String service, Pageable page);
}
