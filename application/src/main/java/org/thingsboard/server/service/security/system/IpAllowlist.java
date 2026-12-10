// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.security.system;

import com.google.common.net.InetAddresses;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public final class IpAllowlist {

    public static final IpAllowlist EMPTY = new IpAllowlist(List.of(), List.of());

    private final List<String> entries;
    private final List<Network> networks;

    private IpAllowlist(List<String> entries, List<Network> networks) {
        this.entries = entries;
        this.networks = networks;
    }

    // throws IllegalArgumentException naming the first invalid entry
    public static IpAllowlist of(List<String> entries) {
        if (entries == null || entries.isEmpty()) {
            return EMPTY;
        }
        List<Network> networks = new ArrayList<>(entries.size());
        for (String entry : entries) {
            networks.add(Network.parse(entry));
        }
        return new IpAllowlist(List.copyOf(entries), List.copyOf(networks));
    }

    // keeps the entries so a changed stored list is noticed, but matches nothing
    public static IpAllowlist denyAll(List<String> entries) {
        return new IpAllowlist(Collections.unmodifiableList(new ArrayList<>(entries)), List.of());
    }

    public static IpAllowlist parse(String commaSeparated) {
        return of(Arrays.stream(commaSeparated.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList());
    }

    public List<String> entries() {
        return entries;
    }

    public boolean isEmpty() {
        return entries.isEmpty();
    }

    public boolean matches(String ip) {
        if (networks.isEmpty() || !IpAllowlistUtils.isIpLiteral(ip)) {
            return false;
        }
        byte[] address = InetAddresses.forString(ip).getAddress();
        for (Network network : networks) {
            if (network.contains(address)) {
                return true;
            }
        }
        return false;
    }

    private record Network(byte[] address, int prefix) {

        static Network parse(String entry) {
            String[] parts = entry == null ? new String[0] : entry.split("/", 2);
            if (parts.length == 0 || !IpAllowlistUtils.isIpLiteral(parts[0])) {
                throw invalid(entry);
            }
            byte[] address = InetAddresses.forString(parts[0]).getAddress();
            int bits = address.length * 8;
            int prefix = bits;
            if (parts.length == 2) {
                try {
                    prefix = Integer.parseInt(parts[1]);
                } catch (NumberFormatException e) {
                    throw invalid(entry);
                }
                if (prefix < 0 || prefix > bits) {
                    throw invalid(entry);
                }
            }
            return new Network(address, prefix);
        }

        // IPv4-mapped IPv6 literals already parse to 4 bytes, so mixed families simply don't match
        boolean contains(byte[] ip) {
            if (ip.length != address.length) {
                return false;
            }
            int fullBytes = prefix / 8;
            for (int i = 0; i < fullBytes; i++) {
                if (ip[i] != address[i]) {
                    return false;
                }
            }
            int remainder = prefix % 8;
            if (remainder == 0) {
                return true;
            }
            int mask = (0xFF << (8 - remainder)) & 0xFF;
            return (ip[fullBytes] & mask) == (address[fullBytes] & mask);
        }

        private static IllegalArgumentException invalid(String entry) {
            return new IllegalArgumentException("Invalid IP address or CIDR block: " + entry);
        }
    }

}
