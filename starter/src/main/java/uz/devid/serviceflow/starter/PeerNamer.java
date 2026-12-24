package uz.devid.serviceflow.starter;

import java.net.URI;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Decides what a called address is named on the map. Without help it is the host (and port): enough when every service
 * has its own address, wrong behind an API gateway where {@code api.example.com/mw/loan} and
 * {@code api.example.com/mw/account} are different services.
 *
 * <p>Two ways to split a gateway: explicit rules {@code host/path-prefix=name} (the longest matching prefix wins), and
 * {@code peer-path-depth}, which names a call after the host plus its first N path segments when no rule matches.
 */
public final class PeerNamer {

    private record Rule(String host, String prefix, String name) {}

    private final List<Rule> rules = new ArrayList<>();
    private final int depth;

    public PeerNamer(List<String> specs, int depth) {
        this.depth = Math.max(0, depth);
        for (String spec : specs == null ? List.<String>of() : specs) {
            int eq = spec.lastIndexOf('=');
            if (eq <= 0 || eq == spec.length() - 1) continue;      // not "address=name": ignored, never fatal
            String address = spec.substring(0, eq).trim();
            String name = spec.substring(eq + 1).trim();
            int slash = address.indexOf('/');
            String host = (slash < 0 ? address : address.substring(0, slash)).toLowerCase(Locale.ROOT);
            String prefix = slash < 0 ? "" : trimSlash(address.substring(slash));
            if (!host.isEmpty() && !name.isEmpty()) rules.add(new Rule(host, prefix, name));
        }
        rules.sort(Comparator.comparingInt((Rule r) -> r.prefix().length()).reversed());
    }

    public String name(URI uri) {
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        String hostPort = uri.getPort() > 0 ? host + ":" + uri.getPort() : host;
        String path = uri.getPath() == null ? "" : uri.getPath();
        for (Rule r : rules) {
            boolean sameHost = r.host().equals(host) || r.host().equals(hostPort);
            if (sameHost && (r.prefix().isEmpty() || path.equals(r.prefix()) || path.startsWith(r.prefix() + "/"))) return r.name();
        }
        if (depth > 0) {
            StringBuilder sb = new StringBuilder(hostPort);
            String[] parts = path.split("/");
            int added = 0;
            for (String part : parts) {
                if (part.isEmpty()) continue;
                sb.append('/').append(part);
                if (++added == depth) break;
            }
            return sb.toString();
        }
        return hostPort;
    }

    private static String trimSlash(String p) {
        String s = p;
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        return s;
    }
}
