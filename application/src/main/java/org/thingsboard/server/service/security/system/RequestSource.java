// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.security.system;

import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletRequestWrapper;
import jakarta.servlet.http.HttpServletRequest;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;

// read from the container request: Spring's forwarded-header filter rewrites getRemoteAddr() from client-supplied headers
public record RequestSource(String peerAddress, List<String> forwardedFor, boolean forwarded) implements Serializable {

    public static final String ATTRIBUTE = RequestSource.class.getName();

    public static RequestSource of(HttpServletRequest request) {
        HttpServletRequest raw = unwrap(request);
        List<String> forwardedFor = new ArrayList<>();
        Enumeration<String> values = raw.getHeaders("X-Forwarded-For");
        while (values != null && values.hasMoreElements()) {
            for (String entry : values.nextElement().split(",")) {
                String trimmed = entry.trim();
                if (!trimmed.isEmpty()) {
                    forwardedFor.add(trimmed);
                }
            }
        }
        boolean forwarded = !forwardedFor.isEmpty() || raw.getHeader("Forwarded") != null;
        return new RequestSource(raw.getRemoteAddr(), List.copyOf(forwardedFor), forwarded);
    }

    private static HttpServletRequest unwrap(HttpServletRequest request) {
        ServletRequest current = request;
        while (current instanceof ServletRequestWrapper wrapper) {
            current = wrapper.getRequest();
        }
        return current instanceof HttpServletRequest raw ? raw : request;
    }

}
