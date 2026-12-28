package moe.vitamin.minecraft.mcp.server;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.List;
import moe.vitamin.minecraft.mcp.contract.client.ClientHello;
import moe.vitamin.minecraft.mcp.contract.client.ClientPhase;

final class ClientPairing {

    static final String UUID = "uuid";
    static final String UUID_AND_ADDRESS = "uuid_and_address";
    static final String LAST_PAIR = "last_pair";
    static final String ADDRESS = "address";
    static final String EXPLICIT = "explicit";

    private static final int DEFAULT_PORT = 25565;

    private ClientPairing() {
    }

    record Candidate(String session, Object identity, String host, int port, boolean samePlayer) {
    }

    record Remembered(Object identity, String connected) {
    }

    record Decision(String session, String pairedBy, List<String> ambiguous, Remembered remember) {

        static Decision none(List<String> ambiguous) {
            return new Decision(null, null, ambiguous, null);
        }
    }

    static Decision decide(ClientHello hello, List<Candidate> candidates, Remembered remembered) {
        ClientHello.Server server = hello.server();
        String connected = server == null || !server.allowed() ? null : server.connected();
        List<Candidate> players = candidates.stream().filter(Candidate::samePlayer).toList();
        if (hello.in(ClientPhase.PLAY)
                || hello.in(ClientPhase.CONFIGURATION) && !players.isEmpty()) {
            if (players.size() == 1) {
                return paired(players.get(0), UUID, connected);
            }
            List<Candidate> narrowed = at(players, connected);
            if (narrowed.size() == 1) {
                return paired(narrowed.get(0), UUID_AND_ADDRESS, connected);
            }
            return Decision.none(names(narrowed.isEmpty() ? players : narrowed));
        }
        if (connected == null) {
            return Decision.none(List.of());
        }
        if (remembered != null && sameAddress(remembered.connected(), connected)) {
            for (Candidate candidate : candidates) {
                if (candidate.identity() == remembered.identity()) {
                    return paired(candidate, LAST_PAIR, connected);
                }
            }
        }
        List<Candidate> matching = at(candidates, connected);
        if (matching.size() == 1) {
            return new Decision(matching.get(0).session(), ADDRESS, List.of(), null);
        }
        return Decision.none(names(matching));
    }

    private static Decision paired(Candidate candidate, String by, String connected) {
        return new Decision(candidate.session(), by, List.of(),
                connected == null ? null : new Remembered(candidate.identity(), connected));
    }

    private static List<String> names(List<Candidate> candidates) {
        return candidates.stream().map(Candidate::session).toList();
    }

    static List<Candidate> at(List<Candidate> candidates, String connected) {
        return candidates.stream()
                .filter(candidate -> sameAddress(
                        join(candidate.host(), candidate.port()), connected))
                .toList();
    }

    private static String join(String host, int port) {
        return (host.indexOf(':') >= 0 && !host.startsWith("[") ? "[" + host + "]" : host)
                + ":" + port;
    }

    static boolean sameAddress(String left, String right) {
        if (left == null || right == null || port(left) != port(right)) {
            return false;
        }
        List<InetAddress> first = resolve(host(left));
        return resolve(host(right)).stream().anyMatch(address -> first.stream().anyMatch(
                other -> address.equals(other)
                        || address.isLoopbackAddress() && other.isLoopbackAddress()));
    }

    static Integer otherPort(String host, int port, String connected) {
        int there = port(connected);
        return there != port && sameAddress(join(host, there), connected) ? there : null;
    }

    private static int portSeparator(String address) {
        int colon = address.lastIndexOf(':');
        boolean bracketed = address.indexOf(']') >= 0;
        if (bracketed) {
            return colon > address.indexOf(']') ? colon : -1;
        }
        return colon == address.indexOf(':') ? colon : -1;
    }

    private static int port(String address) {
        int colon = portSeparator(address);
        if (colon < 0) {
            return DEFAULT_PORT;
        }
        try {
            return Integer.parseInt(address.substring(colon + 1));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static String host(String address) {
        int colon = portSeparator(address);
        String host = colon < 0 ? address : address.substring(0, colon);
        host = host.substring(host.indexOf('/') + 1);
        return host.startsWith("[") && host.endsWith("]")
                ? host.substring(1, host.length() - 1)
                : host;
    }

    private static List<InetAddress> resolve(String host) {
        if (host.isBlank()) {
            return List.of();
        }
        try {
            return Arrays.asList(InetAddress.getAllByName(host));
        } catch (UnknownHostException e) {
            return List.of();
        }
    }
}
