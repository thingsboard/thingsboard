// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.ai.dictation;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.thingsboard.server.queue.scheduler.SchedulerComponent;
import org.thingsboard.server.queue.util.TbCoreComponent;
import org.thingsboard.server.service.ai.TbAiService;
import org.thingsboard.server.service.security.auth.jwt.JwtAuthenticationProvider;
import org.thingsboard.server.service.security.permission.AccessControlService;
import reactor.core.scheduler.Schedulers;

@Configuration
@TbCoreComponent
@RequiredArgsConstructor
class AiDictationWebSocketConfiguration implements WebSocketConfigurer {

    private final TbAiService aiService;
    private final JwtAuthenticationProvider authenticationProvider;
    private final AccessControlService accessControlService;
    private final SchedulerComponent scheduler;

    @Value("${server.ws.auth_timeout_ms:10000}")
    private long authTimeoutMs;

    @Value("${server.ws.send_timeout:5000}")
    private int sendTimeoutMs;

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(new AiDictationWebSocketHandler(aiService, authenticationProvider, accessControlService, scheduler,
                Schedulers.boundedElastic(), authTimeoutMs, sendTimeoutMs), AiDictationWebSocketHandler.PATH).setAllowedOriginPatterns("*");
    }

}
