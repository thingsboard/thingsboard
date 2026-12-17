// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.dao.legal;

import org.junit.jupiter.api.Test;
import org.thingsboard.server.exception.DataValidationException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LegalDocumentsSanitizerTest {

    @Test
    void keepsFormattingAndSafeLinks() {
        String html = "<h2>Terms</h2><p><b>Bold</b> <a href=\"https://example.com/terms\" target=\"_blank\">link</a></p><ul><li>one</li></ul>";

        String clean = LegalDocumentsSanitizer.sanitizeText(html);

        assertThat(clean).contains("<h2>Terms</h2>", "<b>Bold</b>", "href=\"https://example.com/terms\"", "<li>one</li>");
    }

    @Test
    void removesScriptsHandlersStylesAndUnsafeUrls() {
        String html = "<p onclick=\"alert(1)\" style=\"color:red\">text</p><script>alert(2)</script>"
                + "<a href=\"javascript:alert(3)\">bad</a><img src=\"data:image/png;base64,AAAA\"/><iframe src=\"https://evil\"></iframe>";

        String clean = LegalDocumentsSanitizer.sanitizeText(html);

        assertThat(clean).contains("text").doesNotContain("onclick", "style", "<script", "alert(2)", "javascript:", "data:image", "<iframe");
    }

    @Test
    void keepsPublicAndHttpsImagesOnly() {
        assertThat(LegalDocumentsSanitizer.sanitizeText("<img src=\"/api/images/public/abc_123\"/>")).contains("/api/images/public/abc_123");
        assertThat(LegalDocumentsSanitizer.sanitizeText("<img src=\"http://example.com/a.png\"/>")).doesNotContain("<img");
    }

    @Test
    void rendersEscapedAppTitle() {
        String rendered = LegalDocumentsSanitizer.render("<p>${appTitle} provides the service</p>", "<b>Acme & Co</b>");

        assertThat(rendered).isEqualTo("<p>&lt;b&gt;Acme &amp; Co&lt;/b&gt; provides the service</p>");
    }

    @Test
    void validatesTitles() {
        assertThat(LegalDocumentsSanitizer.validateTitle("  Data Processing Agreement ")).isEqualTo("Data Processing Agreement");
        assertThatThrownBy(() -> LegalDocumentsSanitizer.validateTitle(" ")).isInstanceOf(DataValidationException.class);
        assertThatThrownBy(() -> LegalDocumentsSanitizer.validateTitle("<b>AI</b>")).isInstanceOf(DataValidationException.class);
        assertThatThrownBy(() -> LegalDocumentsSanitizer.validateTitle("{{constructor}}")).isInstanceOf(DataValidationException.class);
        assertThatThrownBy(() -> LegalDocumentsSanitizer.validateTitle("x".repeat(256))).isInstanceOf(DataValidationException.class);
    }

}
