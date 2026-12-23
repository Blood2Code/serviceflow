package uz.devid.serviceflow.starter;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

/** Adding the dependency without configuring it must change nothing. */
@SpringBootTest(classes = TestApp.class)
class OffByDefaultTest {

    @Autowired ApplicationContext context;

    @Test
    void nothingIsRegisteredWithoutACollectorUrl() {
        assertThat(context.getBeansOfType(FlowSender.class)).isEmpty();
        assertThat(context.getBeansOfType(ServiceflowProperties.class)).isEmpty();
    }
}
