package uz.devid.serviceflow.starter;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class ServiceflowPropertiesTest {

    @Test
    void additionalNamesAreMaskedAndTheBuiltInOnesAreKept() {
        ServiceflowProperties props = new ServiceflowProperties();
        props.setAdditionalMaskedFields(List.of("passport", "tin"));
        props.setAdditionalMaskedHeaders(List.of("x-user-session"));

        assertThat(props.effectiveMaskedFields()).contains("password", "token", "iban", "passport", "tin");
        assertThat(props.effectiveMaskedHeaders()).contains("authorization", "x-user-session");
        assertThat(props.droppedDefaultFields()).isEmpty();

        Masker masker = new Masker(props.effectiveMaskedFields(), props.effectiveMaskedHeaders());
        assertThat(masker.maskBody("{\"passport\":\"AB123\",\"password\":\"pw\",\"city\":\"Tashkent\"}", "application/json"))
                .doesNotContain("AB123").doesNotContain("pw").contains("Tashkent");
    }

    @Test
    void replacingTheListIsReportedAsDroppedNames() {
        ServiceflowProperties props = new ServiceflowProperties();
        props.setMaskedFields(List.of("password", "passport"));

        assertThat(props.droppedDefaultFields()).contains("token", "iban", "cvv").doesNotContain("password");
        props.setAdditionalMaskedFields(List.of("token"));
        assertThat(props.droppedDefaultFields()).doesNotContain("token");
    }

    @Test
    void repeatsAndBlanksAreIgnored() {
        ServiceflowProperties props = new ServiceflowProperties();
        props.setAdditionalMaskedFields(List.of("password", " ", " pin "));
        assertThat(props.effectiveMaskedFields()).containsOnlyOnce("password").doesNotContain(" ", "");
    }
}
