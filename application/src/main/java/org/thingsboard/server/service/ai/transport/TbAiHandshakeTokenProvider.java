// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.ai.transport;

import org.apache.commons.lang3.StringUtils;
import org.springframework.http.HttpHeaders;
import org.thingsboard.ai.common.client.TbAiClient;
import org.thingsboard.ai.common.client.TbAiHeaders;

import java.util.HashMap;
import java.util.Map;

/**
 * Token provider for opening a WebSocket to the AI service: the user's token (or a token taken earlier) plus the
 * ThingsBoard version, the user's language and, when known, the tenant's AI credits left as handshake headers.
 */
public final class TbAiHandshakeTokenProvider implements TbAiClient.TokenProvider {

    public static final String CREDITS_LEFT = "Ai-Credits-Left";

    private final TbAiClient.TokenProvider delegate;
    private final String token;
    private final String tbVersion;
    private final String acceptLanguage;
    private final Long creditsLeft;

    public TbAiHandshakeTokenProvider(TbAiClient.TokenProvider delegate, String token, String tbVersion, String acceptLanguage) {
        this(delegate, token, tbVersion, acceptLanguage, null);
    }

    public TbAiHandshakeTokenProvider(TbAiClient.TokenProvider delegate, String token, String tbVersion, String acceptLanguage, Long creditsLeft) {
        this.delegate = delegate;
        this.token = token;
        this.tbVersion = tbVersion;
        this.acceptLanguage = acceptLanguage;
        this.creditsLeft = creditsLeft;
    }

    @Override
    public String getToken() {
        return token != null ? token : delegate.getToken();
    }

    @Override
    public Map<String, String> getAdditionalInfo() {
        var headers = new HashMap<>(delegate.getAdditionalInfo());
        headers.put(TbAiHeaders.TB_VERSION, tbVersion);
        if (StringUtils.isNotBlank(acceptLanguage)) {
            headers.put(HttpHeaders.ACCEPT_LANGUAGE, acceptLanguage);
        }
        if (creditsLeft != null) {
            headers.put(CREDITS_LEFT, String.valueOf(creditsLeft));
        }
        return headers;
    }

}
