// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.security.system;

import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletRequestWrapper;
import jakarta.servlet.http.HttpServletRequest;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;

// read from the container request: Spring's forwarded-header filter rewrites getRemoteAddr() from client-supplied headers
public record RequestSource(String peerAddress, List<String> forwardedFor, boolean forwarded) implements Serializable {

    // request attribute holding the parsed source; WebSocket sessions keep it under the same name
    public static final String ATTRIBUTE = RequestSource.class.getName();

    // parsed once per request; every authentication step of the request sees the same source
    public static RequestSource of(HttpServletRequest request) {
        if (request.getAttribute(ATTRIBUTE) instanceof RequestSource cached) {
            return cached;
        }
        RequestSource source = parse(unwrap(request));
        request.setAttribute(ATTRIBUTE, source);
        return source;
    }

    // forwarded, but with no usable client address: resolves to no client IP behind a trusted proxy
    public static RequestSource unknownClient(String peerAddress) {
        return new RequestSource(peerAddress, List.of(), true);
    }

    private static RequestSource parse(HttpServletRequest raw) {
        List<String> xForwardedFor = headers(raw, "X-Forwarded-For");
        List<String> forwarded = headers(raw, "Forwarded");
        // which of the two the proxy wrote is unknown, and the other may be client-supplied
        if (!xForwardedFor.isEmpty() && !forwarded.isEmpty()) {
            return unknownClient(raw.getRemoteAddr());
        }
        if (!xForwardedFor.isEmpty()) {
            return new RequestSource(raw.getRemoteAddr(), parseXForwardedFor(xForwardedFor), true);
        }
        if (!forwarded.isEmpty()) {
            return new RequestSource(raw.getRemoteAddr(), parseForwarded(forwarded), true);
        }
        return new RequestSource(raw.getRemoteAddr(), List.of(), false);
    }

    private static List<String> parseXForwardedFor(List<String> headers) {
        List<String> hops = new ArrayList<>();
        for (String header : headers) {
            for (String hop : header.split(",")) {
                addHop(hops, hop);
            }
        }
        return List.copyOf(hops);
    }

    // RFC 7239: elements separated by ',', pairs by ';', only the for= values matter
    private static List<String> parseForwarded(List<String> headers) {
        List<String> hops = new ArrayList<>();
        for (String header : headers) {
            for (String element : splitOutsideQuotes(header, ',')) {
                for (String pair : splitOutsideQuotes(element, ';')) {
                    String[] keyValue = pair.split("=", 2);
                    if (keyValue.length == 2 && keyValue[0].trim().toLowerCase(Locale.ROOT).equals("for")) {
                        addHop(hops, keyValue[1]);
                    }
                }
            }
        }
        return List.copyOf(hops);
    }

    private static List<String> splitOutsideQuotes(String value, char separator) {
        List<String> parts = new ArrayList<>();
        boolean quoted = false;
        int start = 0;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '"') {
                quoted = !quoted;
            } else if (c == separator && !quoted) {
                parts.add(value.substring(start, i));
                start = i + 1;
            }
        }
        parts.add(value.substring(start));
        return parts;
    }

    private static void addHop(List<String> hops, String hop) {
        String address = stripPort(unquote(hop.trim()));
        if (!address.isEmpty()) {
            hops.add(address);
        }
    }

    private static String unquote(String value) {
        return value.length() > 1 && value.startsWith("\"") && value.endsWith("\"") ? value.substring(1, value.length() - 1) : value;
    }

    // "[v6]:port" and "[v6]" lose the brackets, "v4:port" loses the port; a bare IPv6 address has several colons and is kept
    private static String stripPort(String value) {
        int bracketEnd = value.indexOf(']');
        if (value.startsWith("[") && bracketEnd > 0) {
            return value.substring(1, bracketEnd);
        }
        int colon = value.indexOf(':');
        return colon > 0 && colon == value.lastIndexOf(':') ? value.substring(0, colon) : value;
    }

    private static List<String> headers(HttpServletRequest request, String name) {
        Enumeration<String> values = request.getHeaders(name);
        return values != null ? Collections.list(values) : List.of();
    }

    private static HttpServletRequest unwrap(HttpServletRequest request) {
        ServletRequest current = request;
        while (current instanceof ServletRequestWrapper wrapper) {
            current = wrapper.getRequest();
        }
        return current instanceof HttpServletRequest raw ? raw : request;
    }

}
