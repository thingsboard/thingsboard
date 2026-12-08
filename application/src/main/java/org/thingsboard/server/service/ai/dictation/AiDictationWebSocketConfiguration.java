// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.ai.dictation;

import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.thingsboard.server.queue.util.TbCoreComponent;
import org.thingsboard.server.service.ai.TbAiService;
import org.thingsboard.server.service.security.auth.jwt.JwtAuthenticationProvider;
import org.thingsboard.server.service.security.permission.AccessControlService;

@Configuration
@TbCoreComponent
@RequiredArgsConstructor
class AiDictationWebSocketConfiguration implements WebSocketConfigurer {

    private final TbAiService aiService;
    private final JwtAuthenticationProvider authenticationProvider;
    private final AccessControlService accessControlService;
    private AiDictationWebSocketHandler handler;

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        handler = new AiDictationWebSocketHandler(aiService, authenticationProvider, accessControlService);
        registry.addHandler(handler, AiDictationWebSocketHandler.PATH).setAllowedOriginPatterns("*");
    }

    @PreDestroy
    void destroy() {
        if (handler != null) {
            handler.destroy();
        }
    }

}
