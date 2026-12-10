// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.security.system;

import org.junit.Test;

import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;

public class IpAllowlistUtilsTest {

    private static final Predicate<String> TRUSTED = Set.of("10.0.0.1", "10.0.0.2")::contains;

    @Test
    public void loopbackIsAlwaysAllowed_evenWithARestrictiveList() {
        List<String> restrictive = List.of("203.0.113.0/24");
        assertThat(allowed(restrictive, List.of(), "127.0.0.1")).isTrue();
        assertThat(allowed(restrictive, List.of(), "::1")).isTrue();
    }

    @Test
    public void nullOrEmptyAllowlist_allowsAnyIp() {
        assertThat(allowed(null, List.of(), "8.8.8.8")).isTrue();
        assertThat(allowed(List.of(), List.of(), "8.8.8.8")).isTrue();
    }

    @Test
    public void matchingCidrEntry_isAllowed() {
        assertThat(allowed(List.of("203.0.113.0/24"), List.of(), "203.0.113.42")).isTrue();
    }

    @Test
    public void matchingSingleIpEntry_isAllowed() {
        assertThat(allowed(List.of("203.0.113.42"), List.of(), "203.0.113.42")).isTrue();
    }

    @Test
    public void nonMatchingEntry_isDenied() {
        assertThat(allowed(List.of("203.0.113.0/24"), List.of(), "198.51.100.7")).isFalse();
    }

    @Test
    public void matchesAnyOfMultipleEntries() {
        List<String> allowlist = List.of("198.51.100.0/24", "203.0.113.42");
        assertThat(allowed(allowlist, List.of(), "203.0.113.42")).isTrue();
        assertThat(allowed(allowlist, List.of(), "198.51.100.5")).isTrue();
        assertThat(allowed(allowlist, List.of(), "192.0.2.1")).isFalse();
    }

    @Test
    public void nullClientIp_failsClosedAgainstARestrictiveList() {
        // InetAddress.getByName(null) resolves to loopback, which would bypass the allowlist
        assertThat(allowed(List.of("203.0.113.0/24"), List.of(), null)).isFalse();
    }

    @Test
    public void provisionedEntry_isAllowed_evenWhenExcludedFromTheDbManagedList() {
        List<String> restrictive = List.of("203.0.113.0/24");
        List<String> provisioned = List.of("192.0.2.99");
        assertThat(allowed(restrictive, provisioned, "192.0.2.99")).isTrue();
    }

    @Test
    public void provisionedEntry_doesNotWidenAccessForOtherIps() {
        List<String> restrictive = List.of("203.0.113.0/24");
        List<String> provisioned = List.of("192.0.2.99");
        assertThat(allowed(restrictive, provisioned, "198.51.100.7")).isFalse();
    }

    @Test
    public void nonEmptyProvisionedList_restrictsLoginOnItsOwn_evenWithAnEmptyDbManagedList() {
        List<String> provisioned = List.of("192.0.2.99");
        assertThat(allowed(List.of(), provisioned, "192.0.2.99")).isTrue();
        assertThat(allowed(null, provisioned, "192.0.2.99")).isTrue();
        assertThat(allowed(List.of(), provisioned, "8.8.8.8")).isFalse();
        assertThat(allowed(null, provisioned, "8.8.8.8")).isFalse();
    }

    @Test
    public void bothListsEmpty_allowsAnyIp() {
        assertThat(allowed(List.of(), List.of(), "8.8.8.8")).isTrue();
        assertThat(allowed(null, null, "8.8.8.8")).isTrue();
    }

    @Test
    public void hostnameClientIp_isNeverResolved() {
        assertThat(allowed(List.of("203.0.113.0/24"), List.of(), "localhost")).isFalse();
    }

    @Test
    public void resolveClientIp_ignoresForwardedForFromUntrustedPeer() {
        RequestSource source = new RequestSource("203.0.113.9", List.of("127.0.0.1"), true);
        assertThat(IpAllowlistUtils.resolveClientIp(source, TRUSTED)).isEqualTo("203.0.113.9");
    }

    @Test
    public void resolveClientIp_followsChainWhileHopsAreTrusted() {
        RequestSource source = new RequestSource("10.0.0.1", List.of("127.0.0.1", "198.51.100.7", "10.0.0.2"), true);
        assertThat(IpAllowlistUtils.resolveClientIp(source, TRUSTED)).isEqualTo("198.51.100.7");
    }

    @Test
    public void resolveClientIp_directConnection() {
        assertThat(IpAllowlistUtils.resolveClientIp(new RequestSource("10.0.0.1", List.of(), false), TRUSTED)).isEqualTo("10.0.0.1");
    }

    @Test
    public void resolveClientIp_trustedProxyWithoutForwardedFor_isUnknown() {
        assertThat(IpAllowlistUtils.resolveClientIp(new RequestSource("10.0.0.1", List.of(), true), TRUSTED)).isNull();
    }

    @Test
    public void bothListsNonEmpty_matchesEitherOne() {
        List<String> db = List.of("203.0.113.0/24");
        List<String> provisioned = List.of("192.0.2.99");
        assertThat(allowed(db, provisioned, "203.0.113.42")).isTrue();
        assertThat(allowed(db, provisioned, "192.0.2.99")).isTrue();
        assertThat(allowed(db, provisioned, "198.51.100.7")).isFalse();
    }

    private static boolean allowed(List<String> ipAllowlist, List<String> provisioned, String clientIp) {
        return IpAllowlistUtils.isAllowed(IpAllowlist.of(ipAllowlist), IpAllowlist.of(provisioned), clientIp);
    }

}
