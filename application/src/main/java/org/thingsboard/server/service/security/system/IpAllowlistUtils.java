// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.security.system;

import com.google.common.net.InetAddresses;

import java.util.List;
import java.util.function.Predicate;

public final class IpAllowlistUtils {

    private IpAllowlistUtils() {
    }

    // a non-empty provisioned list restricts access on its own, even when the DB-managed list is empty
    public static boolean isAllowed(IpAllowlist ipAllowlist, IpAllowlist provisioned, String clientIp) {
        if (ipAllowlist.isEmpty() && provisioned.isEmpty()) {
            return true;
        }
        return isLoopback(clientIp) || provisioned.matches(clientIp) || ipAllowlist.matches(clientIp);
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

}
