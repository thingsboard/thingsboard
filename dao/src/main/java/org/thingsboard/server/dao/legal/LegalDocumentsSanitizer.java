// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.dao.legal;

import org.apache.commons.codec.digest.DigestUtils;
import org.owasp.validator.html.AntiSamy;
import org.owasp.validator.html.Policy;
import org.owasp.validator.html.PolicyException;
import org.owasp.validator.html.ScanException;
import org.thingsboard.server.common.data.StringUtils;
import org.thingsboard.server.exception.DataValidationException;

import java.io.InputStream;
import java.util.regex.Pattern;

public final class LegalDocumentsSanitizer {

    public static final String APP_TITLE_PLACEHOLDER = "${appTitle}";
    public static final int MAX_TITLE_LENGTH = 255;

    private static final Pattern FORBIDDEN_TITLE_CHARS = Pattern.compile("[<>{}]");
    private static final Policy POLICY = loadPolicy();

    private LegalDocumentsSanitizer() {
    }

    public static String sanitizeText(String html) {
        try {
            return new AntiSamy().scan(html, POLICY).getCleanHTML().trim();
        } catch (ScanException | PolicyException e) {
            throw new DataValidationException("Document text is not valid HTML: " + e.getMessage());
        }
    }

    public static String validateTitle(String title) {
        String trimmed = title != null ? title.trim() : null;
        if (StringUtils.isEmpty(trimmed)) {
            throw new DataValidationException("Additional agreement title is required");
        }
        if (trimmed.length() > MAX_TITLE_LENGTH) {
            throw new DataValidationException("Additional agreement title is longer than " + MAX_TITLE_LENGTH + " characters");
        }
        if (FORBIDDEN_TITLE_CHARS.matcher(trimmed).find()) {
            throw new DataValidationException("Additional agreement title must not contain <, >, { or }");
        }
        return trimmed;
    }

    public static String hash(String text) {
        return "sha256:" + DigestUtils.sha256Hex(text);
    }

    public static String render(String text, String appTitle) {
        return text.replace(APP_TITLE_PLACEHOLDER, escapeHtml(appTitle));
    }

    static String escapeHtml(String value) {
        StringBuilder sb = new StringBuilder(value.length());
        for (char c : value.toCharArray()) {
            switch (c) {
                case '&' -> sb.append("&amp;");
                case '<' -> sb.append("&lt;");
                case '>' -> sb.append("&gt;");
                case '"' -> sb.append("&quot;");
                case '\'' -> sb.append("&#39;");
                default -> sb.append(c);
            }
        }
        return sb.toString();
    }

    private static Policy loadPolicy() {
        try (InputStream inputStream = LegalDocumentsSanitizer.class.getClassLoader().getResourceAsStream("legal-documents-policy.xml")) {
            if (inputStream == null) {
                throw new IllegalStateException("Legal documents policy file not found");
            }
            return Policy.getInstance(inputStream);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to load legal documents policy", e);
        }
    }

}
