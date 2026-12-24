// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.security.system;

import jakarta.servlet.http.HttpServletRequestWrapper;
import org.junit.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

public class RequestSourceTest {

    @Test
    public void xForwardedFor_hopsAreSplitAndTrimmed() {
        MockHttpServletRequest request = request("10.0.0.1");
        request.addHeader("X-Forwarded-For", "198.51.100.7, 10.0.0.2");
        request.addHeader("X-Forwarded-For", "10.0.0.3");
        assertThat(RequestSource.of(request)).isEqualTo(new RequestSource("10.0.0.1", List.of("198.51.100.7", "10.0.0.2", "10.0.0.3"), true));
    }

    @Test
    public void rfc7239Forwarded_forValuesAreUsedWithoutXForwardedFor() {
        MockHttpServletRequest request = request("10.0.0.1");
        request.addHeader("Forwarded", "for=198.51.100.7;proto=https, For=\"[2001:db8::1]:4711\", for=203.0.113.9:8080");
        assertThat(RequestSource.of(request).forwardedFor()).containsExactly("198.51.100.7", "2001:db8::1", "203.0.113.9");
    }

    @Test
    public void forwardedWithoutForValue_isForwardedWithAnEmptyChain() {
        MockHttpServletRequest request = request("10.0.0.1");
        request.addHeader("Forwarded", "proto=https");
        assertThat(RequestSource.of(request)).isEqualTo(new RequestSource("10.0.0.1", List.of(), true));
    }

    @Test
    public void bothHeaders_giveNoClientIp() {
        MockHttpServletRequest request = request("127.0.0.1");
        request.addHeader("X-Forwarded-For", "198.51.100.42");
        request.addHeader("Forwarded", "for=203.0.113.9");
        RequestSource source = RequestSource.of(request);
        assertThat(source).isEqualTo(new RequestSource("127.0.0.1", List.of(), true));
        assertThat(IpAllowlistUtils.resolveClientIp(source, IpAllowlistUtils::isLoopback)).isNull();
    }

    @Test
    public void xForwardedFor_bareIpv6IsKept_andV4PortIsStripped() {
        MockHttpServletRequest request = request("10.0.0.1");
        request.addHeader("X-Forwarded-For", "2001:db8::1, 198.51.100.7:8080, [2001:db8::2]:443");
        assertThat(RequestSource.of(request).forwardedFor()).containsExactly("2001:db8::1", "198.51.100.7", "2001:db8::2");
    }

    @Test
    public void forwarded_emptyAndObfuscatedForValues() {
        MockHttpServletRequest request = request("127.0.0.1");
        request.addHeader("Forwarded", "for=, for=unknown, for=_hidden, for=\"198.51.100.7");
        RequestSource source = RequestSource.of(request);
        assertThat(source.forwardedFor()).containsExactly("unknown", "_hidden", "\"198.51.100.7");
        // none of them is an IP literal, so a restrictive allowlist rejects whichever one is resolved
        assertThat(IpAllowlist.of(List.of("198.51.100.0/24")).matches(IpAllowlistUtils.resolveClientIp(source, IpAllowlistUtils::isLoopback))).isFalse();
    }

    @Test
    public void forwarded_separatorsInsideQuotesDoNotSplit() {
        MockHttpServletRequest request = request("127.0.0.1");
        request.addHeader("Forwarded", "for=\"_a,b;c\";proto=https, for=\"[2001:db8::1]:4711\"");
        assertThat(RequestSource.of(request).forwardedFor()).containsExactly("_a,b;c", "2001:db8::1");
    }

    @Test
    public void sourceIsParsedOncePerRequest() {
        MockHttpServletRequest request = request("10.0.0.1");
        request.addHeader("X-Forwarded-For", "198.51.100.7");
        RequestSource first = RequestSource.of(request);
        request.removeHeader("X-Forwarded-For");
        assertThat(RequestSource.of(request)).isSameAs(first);
    }

    @Test
    public void directConnection_isNotForwarded() {
        assertThat(RequestSource.of(request("203.0.113.9"))).isEqualTo(new RequestSource("203.0.113.9", List.of(), false));
    }

    @Test
    public void wrappedRequest_readsTheContainerAddress() {
        MockHttpServletRequest request = request("10.0.0.1");
        HttpServletRequestWrapper rewritten = new HttpServletRequestWrapper(request) {
            @Override
            public String getRemoteAddr() {
                return "198.51.100.7";
            }
        };
        assertThat(RequestSource.of(rewritten).peerAddress()).isEqualTo("10.0.0.1");
    }

    private static MockHttpServletRequest request(String remoteAddr) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr(remoteAddr);
        return request;
    }

}
