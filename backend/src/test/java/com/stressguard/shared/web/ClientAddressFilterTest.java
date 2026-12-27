package com.stressguard.shared.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.servlet.http.HttpServletRequest;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** The client address behind a proxy: believed only as far as the operator said, never further. */
class ClientAddressFilterTest {

    private static String seenBy(int hops, String header) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("10.0.0.1");   // the proxy
        if (header != null) {
            request.addHeader("X-Forwarded-For", header);
        }
        AtomicReference<String> seen = new AtomicReference<>();
        new ClientAddressFilter(hops).doFilter(request, new MockHttpServletResponse(), new MockFilterChain() {
            @Override
            public void doFilter(jakarta.servlet.ServletRequest req, jakarta.servlet.ServletResponse res) {
                seen.set(((HttpServletRequest) req).getRemoteAddr());
            }
        });
        return seen.get();
    }

    @Test
    void withNoTrustedProxyTheHeaderIsNeverRead() throws Exception {
        assertThat(seenBy(0, "203.0.113.7")).isEqualTo("10.0.0.1");
        assertThat(seenBy(0, "1.1.1.1, 203.0.113.7")).isEqualTo("10.0.0.1");
    }

    @Test
    void withOneProxyTheLastEntryIsTheClientAndEverythingLeftOfItIsIgnored() throws Exception {
        assertThat(seenBy(1, "203.0.113.7")).isEqualTo("203.0.113.7");
        // a caller who writes his own header cannot choose his address: the proxy appended the real one at the end
        assertThat(seenBy(1, "6.6.6.6, 203.0.113.7")).isEqualTo("203.0.113.7");
        assertThat(seenBy(1, "6.6.6.6,  7.7.7.7 ,203.0.113.7")).isEqualTo("203.0.113.7");
    }

    @Test
    void withTwoProxiesTheSecondEntryFromTheRightIsTheClient() throws Exception {
        assertThat(seenBy(2, "6.6.6.6, 203.0.113.7, 172.16.0.9")).isEqualTo("203.0.113.7");
    }

    @Test
    void ipv6AddressesAreAccepted() throws Exception {
        assertThat(seenBy(1, "2001:db8::17")).isEqualTo("2001:db8::17");
    }

    @Test
    void aMissingShortOrOddHeaderFallsBackToTheAddressTheServerSees() throws Exception {
        assertThat(seenBy(1, null)).as("no header").isEqualTo("10.0.0.1");
        assertThat(seenBy(2, "203.0.113.7")).as("fewer entries than proxies").isEqualTo("10.0.0.1");
        assertThat(seenBy(1, "not-an-address")).as("text that is not an address").isEqualTo("10.0.0.1");
        assertThat(seenBy(1, "203.0.113.7; DROP TABLE users")).as("text with other characters").isEqualTo("10.0.0.1");
        assertThat(seenBy(1, "1".repeat(60))).as("too long for the audit column").isEqualTo("10.0.0.1");
        assertThat(seenBy(1, "")).as("empty").isEqualTo("10.0.0.1");
    }

    @Test
    void aNegativeNumberOfProxiesIsRefused() {
        assertThatThrownBy(() -> new ClientAddressFilter(-1)).isInstanceOf(IllegalArgumentException.class);
    }
}
