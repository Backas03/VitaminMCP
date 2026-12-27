package moe.vitamin.minecraft.mcp.client.access;

import com.google.common.net.HostAndPort;
import com.google.common.net.InetAddresses;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.regex.Pattern;

public record AllowedServers(List<HostAndPort> entries) {

    public static final String DEFAULT = "localhost,127.0.0.1,[::1]";
    public static final AllowedServers NONE = new AllowedServers(List.of());

    private static final List<InetAddress> LOOPBACK =
            List.of(InetAddresses.forString("127.0.0.1"), InetAddresses.forString("::1"));
    private static final Pattern HOST_NAME = Pattern.compile("[A-Za-z0-9_]([A-Za-z0-9_.-]{0,252}[A-Za-z0-9_])?\\.?");

    public AllowedServers {
        entries = List.copyOf(entries);
    }

    public static AllowedServers parse(String list) {
        if (list.isBlank()) {
            return NONE;
        }
        List<HostAndPort> entries = new ArrayList<>();
        for (String entry : list.split(",", -1)) {
            HostAndPort server = HostAndPort.fromString(entry.strip());
            if (!InetAddresses.isInetAddress(server.getHost()) && !HOST_NAME.matcher(server.getHost()).matches()) {
                throw new IllegalArgumentException("not a host or host:port: \"" + entry.strip() + "\"");
            }
            entries.add(server);
        }
        return new AllowedServers(entries);
    }

    public static String entryFor(InetSocketAddress server) {
        return HostAndPort.fromParts(InetAddresses.toAddrString(server.getAddress()), server.getPort()).toString();
    }

    public static List<InetAddress> lookUp(String host) {
        try {
            return List.of(InetAddress.getAllByName(host));
        } catch (UnknownHostException unknown) {
            return List.of();
        }
    }

    public boolean allows(InetSocketAddress server, Function<String, List<InetAddress>> names) {
        return entries.stream()
                .filter(entry -> !entry.hasPort() || entry.getPort() == server.getPort())
                .anyMatch(entry -> addresses(entry.getHost(), names).contains(server.getAddress()));
    }

    private static List<InetAddress> addresses(String host, Function<String, List<InetAddress>> names) {
        if (host.equalsIgnoreCase("localhost")) {
            return LOOPBACK;
        }
        if (!InetAddresses.isInetAddress(host)) {
            return names.apply(host);
        }
        InetAddress address = InetAddresses.forString(host);
        return LOOPBACK.contains(address) ? LOOPBACK : List.of(address);
    }
}
