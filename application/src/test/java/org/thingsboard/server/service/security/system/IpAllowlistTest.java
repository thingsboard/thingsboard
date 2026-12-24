// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.security.system;

import org.junit.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class IpAllowlistTest {

    @Test
    public void emptyString_parsesToEmptyList() {
        assertThat(IpAllowlist.parse("").isEmpty()).isTrue();
    }

    @Test
    public void multipleEntries_areAllParsed() {
        assertThat(IpAllowlist.parse("172.18.0.1,8.8.8.8,203.0.113.0/24").entries())
                .containsExactly("172.18.0.1", "8.8.8.8", "203.0.113.0/24");
    }

    @Test
    public void whitespaceAndEmptySegments_areDropped() {
        assertThat(IpAllowlist.parse(" 172.18.0.1 ,, 8.8.8.8 ,").entries()).containsExactly("172.18.0.1", "8.8.8.8");
    }

    @Test
    public void wellFormedList_compiles() {
        IpAllowlist allowlist = IpAllowlist.of(List.of("203.0.113.0/24", "8.8.8.8", "::1"));
        assertThat(allowlist.matches("203.0.113.42")).isTrue();
        assertThat(allowlist.matches("8.8.4.4")).isFalse();
    }

    @Test
    public void cidrMatching_coversPartialBytesAndIpv6() {
        IpAllowlist allowlist = IpAllowlist.of(List.of("198.51.100.128/25", "2001:db8::/32", "0.0.0.0/0"));
        assertThat(IpAllowlist.of(List.of("198.51.100.128/25")).matches("198.51.100.200")).isTrue();
        assertThat(IpAllowlist.of(List.of("198.51.100.128/25")).matches("198.51.100.127")).isFalse();
        assertThat(IpAllowlist.of(List.of("2001:db8::/32")).matches("2001:db8:ffff::1")).isTrue();
        assertThat(IpAllowlist.of(List.of("2001:db8::/32")).matches("2001:db9::1")).isFalse();
        assertThat(IpAllowlist.of(List.of("198.51.100.0/24")).matches("::ffff:198.51.100.7")).isTrue();
        assertThat(allowlist.matches("203.0.113.1")).isTrue();
        assertThat(allowlist.matches("not-an-ip")).isFalse();
    }

    @Test
    public void nonNumericPrefix_throws() {
        assertThatThrownBy(() -> IpAllowlist.of(List.of("203.0.113.0/abc"))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    public void malformedEntry_throwsNamingIt() {
        assertThatThrownBy(() -> IpAllowlist.parse("172.18.0.1,not-an-ip"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not-an-ip");
    }

    @Test
    public void cidrWithOutOfRangePrefix_throws() {
        assertThatThrownBy(() -> IpAllowlist.of(List.of("203.0.113.0/33")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    public void hostnameEntry_isRejected() {
        assertThatThrownBy(() -> IpAllowlist.of(List.of("localhost")))
                .isInstanceOf(IllegalArgumentException.class);
    }

}
