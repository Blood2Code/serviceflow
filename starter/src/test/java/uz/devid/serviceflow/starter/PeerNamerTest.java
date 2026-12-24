package uz.devid.serviceflow.starter;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.util.List;
import org.junit.jupiter.api.Test;

class PeerNamerTest {

    private static String name(PeerNamer namer, String url) {
        return namer.name(URI.create(url));
    }

    @Test
    void withoutHelpACallIsNamedAfterItsHostAndPort() {
        PeerNamer namer = new PeerNamer(List.of(), 0);
        assertThat(name(namer, "https://api.example.com/gw/orders/v1/x")).isEqualTo("api.example.com");
        assertThat(name(namer, "http://10.0.0.5:8000/a")).isEqualTo("10.0.0.5:8000");
    }

    @Test
    void aGatewayIsSplitIntoServicesByPathPrefix() {
        PeerNamer namer = new PeerNamer(List.of("api.example.com/gw/orders=orders", "api.example.com/gw/billing=billing", "api.example.com=gateway"), 0);
        assertThat(name(namer, "https://api.example.com/gw/orders/v1/items?a=1")).isEqualTo("orders");
        assertThat(name(namer, "https://api.example.com/gw/billing/v2/invoices/1")).isEqualTo("billing");
        assertThat(name(namer, "https://api.example.com/other")).isEqualTo("gateway");
        assertThat(name(namer, "https://API.EXAMPLE.COM/gw/orders")).as("host is case-insensitive").isEqualTo("orders");
        assertThat(name(namer, "https://api.example.com/gw/ordersx/y")).as("a prefix is whole segments only").isEqualTo("gateway");
        assertThat(name(namer, "https://other.example.org/gw/orders")).isEqualTo("other.example.org");
    }

    @Test
    void theLongestPrefixWins() {
        PeerNamer namer = new PeerNamer(List.of("gw/api=api", "gw/api/orders=orders"), 0);
        assertThat(name(namer, "http://gw/api/orders/x")).isEqualTo("orders");
        assertThat(name(namer, "http://gw/api/users/x")).isEqualTo("api");
    }

    @Test
    void pathDepthNamesServicesWithoutAnyRules() {
        PeerNamer namer = new PeerNamer(List.of(), 2);
        assertThat(name(namer, "https://api.example.com/gw/orders/v1/items")).isEqualTo("api.example.com/gw/orders");
        assertThat(name(namer, "https://api.example.com/gw/catalog/v1/items/list")).isEqualTo("api.example.com/gw/catalog");
        assertThat(name(namer, "https://api.example.com/health")).isEqualTo("api.example.com/health");
        assertThat(name(namer, "https://api.example.com")).isEqualTo("api.example.com");
    }

    @Test
    void aRuleBeatsPathDepthAndBadRulesAreIgnored() {
        PeerNamer namer = new PeerNamer(List.of("api.example.com/gw/orders=orders", "nonsense", "=x", "a/b="), 2);
        assertThat(name(namer, "https://api.example.com/gw/orders/x")).isEqualTo("orders");
        assertThat(name(namer, "https://api.example.com/gw/users/x")).isEqualTo("api.example.com/gw/users");
    }
}
