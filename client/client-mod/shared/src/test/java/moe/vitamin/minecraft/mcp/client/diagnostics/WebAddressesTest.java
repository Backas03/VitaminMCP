package moe.vitamin.minecraft.mcp.client.diagnostics;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class WebAddressesTest {

    @Test
    void keepsOnlyThePartOfAPackAddressThatNamesTheFile() {
        for (String address : new String[] {"http://127.0.0.1:8080/pack.zip", "http://127.0.0.1:8080/pack.zip?token=s",
                "http://127.0.0.1:8080/pack.zip#s", "http://user:s@127.0.0.1:8080/pack.zip?a=s#s",
                "http://a@b:s@127.0.0.1:8080/pack.zip?at=x@y/z"}) {
            assertEquals("http://127.0.0.1:8080/pack.zip", WebAddresses.bare(address), address);
        }
        assertEquals("ftp://host/my pack.zip", WebAddresses.bare("ftp://user:s@host/my pack.zip?key=s s\ns"));
        assertEquals("not an address", WebAddresses.bare("not an address"));
        assertEquals("", WebAddresses.bare(""));
    }

    @Test
    void cleansEveryAddressInALine() {
        assertEquals("Server returned HTTP response code: 403 for URL: https://cdn.example/p.zip",
                WebAddresses.clean("Server returned HTTP response code: 403 for URL: "
                        + "https://cdn.example/p.zip?X-Signature=s&X-Key=s#s"));
        assertEquals("a HTTP://h/x then https://h:8443 and http://h/y.",
                WebAddresses.clean("a HTTP://u:s@h/x?s then https://s@h:8443#s and http://h/y."));
        assertEquals("http://one/ahttp://two/b", WebAddresses.clean("http://one/ahttp://user:s@two/b?s"));
        assertEquals("(\"http://h/a", WebAddresses.clean("(\"http://h/a?s='s\"s\","));
        assertEquals("mail a@b.c? yes #1", WebAddresses.clean("mail a@b.c? yes #1"));
    }

    @Test
    void cleansAVeryLongLine() {
        String path = "a".repeat(2_000_000);
        assertEquals("http://h/" + path, WebAddresses.clean("http://h/" + path + "?" + path));
        assertEquals("http://" + path, WebAddresses.clean("http://" + path));
    }
}
