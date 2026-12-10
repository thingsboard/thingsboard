// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.security.system;

import com.google.common.net.InetAddresses;
import org.springframework.security.web.util.matcher.IpAddressMatcher;

import java.util.List;
import java.util.function.Predicate;

public final class IpAllowlistUtils {

    private IpAllowlistUtils() {
    }

    // throws IllegalArgumentException naming the first invalid entry
    public static void validate(List<String> ipAllowlist) {
        for (String entry : ipAllowlist) {
            try {
                if (entry == null || !isIpLiteral(entry.split("/", 2)[0])) {
                    throw new IllegalArgumentException("not an IP address");
                }
                new IpAddressMatcher(entry);
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("Invalid IP address or CIDR block: " + entry, e);
            }
        }
    }

    public static List<IpAddressMatcher> compile(List<String> ipAllowlist) {
        return ipAllowlist == null ? List.of() : ipAllowlist.stream().map(IpAddressMatcher::new).toList();
    }

    public static boolean isIpAllowed(List<String> ipAllowlist, List<String> provisionedAllowlist, String clientIp) {
        return isAllowed(compile(ipAllowlist), compile(provisionedAllowlist), clientIp);
    }

    // a non-empty provisioned list restricts access on its own, even when the DB-managed list is empty
    public static boolean isAllowed(List<IpAddressMatcher> ipAllowlist, List<IpAddressMatcher> provisionedAllowlist, String clientIp) {
        if (ipAllowlist.isEmpty() && provisionedAllowlist.isEmpty()) {
            return true;
        }
        return isLoopback(clientIp) || matchesAny(provisionedAllowlist, clientIp) || matchesAny(ipAllowlist, clientIp);
    }

    // X-Forwarded-For is followed right to left only while each hop is trusted; null when a trusted proxy hides the client
    public static String resolveClientIp(RequestSource source, Predicate<String> isTrustedProxy) {
        String client = source.peerAddress();
        if (!isTrustedProxy.test(client)) {
            return client;
        }
        List<String> chain = source.forwardedFor();
        if (source.forwarded() && chain.isEmpty()) {
            return null;
        }
        for (int i = chain.size() - 1; i >= 0; i--) {
            client = chain.get(i);
            if (!isTrustedProxy.test(client)) {
                return client;
            }
        }
        return client;
    }

    // literal-only parsing: InetAddress.getByName would resolve a hostname through DNS
    public static boolean isIpLiteral(String value) {
        return value != null && InetAddresses.isInetAddress(value);
    }

    public static boolean isLoopback(String ip) {
        return isIpLiteral(ip) && InetAddresses.forString(ip).isLoopbackAddress();
    }

    public static boolean matchesAny(List<IpAddressMatcher> matchers, String ip) {
        return isIpLiteral(ip) && matchers.stream().anyMatch(matcher -> matcher.matches(ip));
    }

}
