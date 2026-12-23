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
    void jsonThatCannotBeParsedIsOmittedNotGuessedAt() {
        String out = masker.maskBody("{\"password\":\"s3cret\",\"note\":\"long text that never ends", "application/json");
        assertThat(out).doesNotContain("s3cret").contains("omitted");
    }

    @Test
    void hostileInputIsMaskedInLinearTime() {
        String hostile = "token".repeat(200_000);            // 1 MB with no '=' or '&'
        long start = System.nanoTime();
        masker.maskBody(hostile, "application/x-www-form-urlencoded");
        masker.maskQuery(hostile);
        masker.maskBody("{\"" + hostile, "application/json");
        assertThat((System.nanoTime() - start) / 1_000_000).as("ms").isLessThan(2_000);
    }

    @Test
    void compoundAndAcronymNamesAreRecognised() {
        Masker m = new Masker(List.of("pan", "pin", "otp", "cvv", "pincode", "smsotp"), List.of());
        String out = m.maskBody("{\"cvv2\":\"123\",\"PANNumber\":\"4111\",\"cardPAN\":\"4222\",\"pinCode\":\"9999\",\"smsOtp\":\"555\",\"x-pin\":\"7777\",\"company\":\"Acme\"}", "application/json");
        assertThat(out).doesNotContain("123\"").doesNotContain("4111").doesNotContain("4222").doesNotContain("9999")
                .doesNotContain("555").doesNotContain("7777").contains("Acme");
    }

    @Test
    void urlHeadersHaveTheirQueryAndFragmentMasked() {
        Map<String, String> out = masker.maskHeaders(Map.of(
                "Location", "https://idp.example/cb?code=1&access_token=abc#id_token=xyz&state=ok",
                "Referer", "https://app.example/page?password=pw&tab=2"));
        assertThat(out.get("Location")).doesNotContain("abc").doesNotContain("xyz").contains("code=1").contains("state=ok");
        assertThat(out.get("Referer")).doesNotContain("pw").contains("tab=2");
    }

    @Test
    void masksHeadersCaseInsensitively() {
        assertThat(masker.maskHeaders(Map.of("Authorization", "Bearer x", "Accept", "json")))
                .containsEntry("Authorization", "***").containsEntry("Accept", "json");
    }

    @Test
    void bodiesItCannotMaskAreOmittedRatherThanRecorded() {
        assertThat(masker.maskBody("<login><password>s3cret</password></login>", "application/xml"))
                .doesNotContain("s3cret").contains("omitted");
        assertThat(masker.maskBody("password=s3cret", "text/plain")).doesNotContain("s3cret").contains("omitted");
        assertThat(masker.maskBody("anything", null)).doesNotContain("anything");
    }

    @Test
    void headerNamesFollowTheSameRuleAsFields() {
        assertThat(masker.maskHeaders(Map.of("X-Auth-Token", "t", "X-Amz-Security-Token", "t", "Accept", "json")))
                .containsEntry("X-Auth-Token", "***").containsEntry("X-Amz-Security-Token", "***").containsEntry("Accept", "json");
    }

    @Test
    void shortNamesMatchWholeWordsOnly() {
        Masker m = new Masker(List.of("pan", "pin", "otp"), List.of());
        String out = m.maskBody("{\"pan\":\"4111\",\"cardPin\":\"1234\",\"company\":\"Acme\",\"span\":\"x\",\"mapping\":\"y\"}", "application/json");
        assertThat(out).doesNotContain("4111").doesNotContain("1234").contains("Acme").contains("\"span\":\"x\"").contains("\"mapping\":\"y\"");
    }

    @Test
    void masksSecretQueryParametersEvenWhenTheNameIsPercentEncoded() {
        assertThat(masker.maskQuery("page=2&access_token=abc&pass%77ord=x&q=ok"))
                .isEqualTo("page=2&access_token=***&pass%77ord=***&q=ok");
    }

    @Test
    void aVeryLongNameIsNeitherSlowNorLeftUnmasked() {
        String name = "A".repeat(500_000);
        long start = System.nanoTime();
        String out = masker.maskBody("{\"" + name + "\":\"v\"}", "application/json");
        String query = masker.maskQuery(name + "=x");
        assertThat((System.nanoTime() - start) / 1_000_000).as("ms").isLessThan(2_000);
        assertThat(out).doesNotContain("\"v\"");
        assertThat(query).isEqualTo(name + "=***");
    }

    @Test
    void entriesWithDigitsMatchThemselvesAndTheirCompounds() {
        Masker m = new Masker(List.of("cvv2", "2fa"), List.of());
        String out = m.maskBody("{\"cvv2\":\"111\",\"cardCvv2\":\"222\",\"2fa\":\"333\",\"user2fa\":\"444\",\"cvv\":\"555\",\"two\":\"keep\"}", "application/json");
        assertThat(out).doesNotContain("111").doesNotContain("222").doesNotContain("333").doesNotContain("444")
                .contains("555").contains("keep");   // plain "cvv" was not configured here
    }

    @Test
    void wordSplittingIsOnePass() {
        assertThat(Masker.wordsOf("PANNumber")).containsExactly("pan", "number");
        assertThat(Masker.wordsOf("cardPAN")).containsExactly("card", "pan");
        assertThat(Masker.wordsOf("cvv2")).containsExactly("cvv", "2");
        assertThat(Masker.wordsOf("x-pin_code")).containsExactly("x", "pin", "code");
        assertThat(Masker.wordsOf("HTTPServer2Go")).containsExactly("http", "server", "2", "go");
    }
}
