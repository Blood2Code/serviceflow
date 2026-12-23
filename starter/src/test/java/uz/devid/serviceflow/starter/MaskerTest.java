package uz.devid.serviceflow.starter;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class MaskerTest {

    private final Masker masker = new Masker(List.of("password", "token", "card"), List.of("authorization"));

    @Test
    void masksNestedJsonFieldsByNamePart() {
        String out = masker.maskBody("{\"user\":\"bob\",\"auth\":{\"accessToken\":\"abc\"},\"cards\":[{\"cardNumber\":\"4111\"}]}", "application/json");
        assertThat(out).contains("bob").doesNotContain("abc").doesNotContain("4111");
    }

    @Test
    void masksFormBodies() {
        String out = masker.maskBody("a=1&password=s3cret&b=2", "application/x-www-form-urlencoded");
        assertThat(out).isEqualTo("a=1&password=***&b=2");
    }

    @Test
    void stillMasksJsonThatWasCutOffMidway() {
        String out = masker.maskBody("{\"password\":\"s3cret\",\"note\":\"long text that never ends", "application/json");
        assertThat(out).doesNotContain("s3cret");
    }

    @Test
    void masksHeadersCaseInsensitively() {
        assertThat(masker.maskHeaders(Map.of("Authorization", "Bearer x", "Accept", "json")))
                .containsEntry("Authorization", "***").containsEntry("Accept", "json");
    }

    @Test
    void leavesOtherContentAlone() {
        assertThat(masker.maskBody("plain text with password inside", "text/plain")).isEqualTo("plain text with password inside");
    }

    @Test
    void masksSecretQueryParametersEvenWhenTheNameIsPercentEncoded() {
        assertThat(masker.maskQuery("page=2&access_token=abc&pass%77ord=x&q=ok"))
                .isEqualTo("page=2&access_token=***&pass%77ord=***&q=ok");
    }
}
