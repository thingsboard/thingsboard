// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.ai.transport;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Component;
import org.thingsboard.ai.common.client.TbAiClient;
import org.thingsboard.ai.common.client.TbAiClient.TbAiResponse;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.queue.util.TbCoreComponent;
import org.thingsboard.server.service.security.model.SecurityUser;
import org.thingsboard.server.service.security.system.SystemSecurityService;

@Slf4j
@Component
@TbCoreComponent
@RequiredArgsConstructor
public class TbAiOperations {

    public static final String UNAVAILABLE_MESSAGE = "The AI service is unavailable. Try again.";
    public static final String UNAVAILABLE_REASON = "UNAVAILABLE";
    public static final String TIMED_OUT_MESSAGE = "The AI service did not answer in time. Try again.";

    /**
     * The error a chat turn ends with when TB AI cannot be reached. Its reason tells the chat to reconnect to the turn,
     * which may still be running in TB AI, rather than show it as failed.
     */
    public static ServerSentEvent<String> unavailableEvent() {
        return ServerSentEvent.<String>builder()
                .event("error")
                .data(JacksonUtil.toString(JacksonUtil.newObjectNode()
                        .put("message", UNAVAILABLE_MESSAGE)
                        .put("reason", UNAVAILABLE_REASON)))
                .build();
    }

    private final ChannelTbAiOperations channelOperations;
    private final SystemSecurityService systemSecurityService;

    /**
     * For a call made on the user's behalf with no browser request at hand and no callback into ThingsBoard.
     */
    public TbAiResponse execute(TbAiOperation operation, SecurityUser user, TbAiClient.TokenProvider tokenProvider) {
        String clientOrigin = systemSecurityService.getBaseUrl(user.getAuthority(), user.getTenantId(), user.getCustomerId(), null);
        return execute(operation, new TbAiTurnContext(user, null, null, tokenProvider, clientOrigin));
    }

    public TbAiResponse execute(TbAiOperation operation, TbAiTurnContext context) {
        try {
            return channelOperations.execute(operation, context);
        } catch (TbAiChannelUnavailableException e) {
            log.warn("[{}][{}] AI channel unavailable for '{}': {}", context.tenantId(), context.userId(), operation.type(), e.getMessage());
            return ChannelTbAiOperations.failure(HttpStatus.SERVICE_UNAVAILABLE, UNAVAILABLE_MESSAGE);
        } catch (TbAiChannelRejectedException e) {
            return ChannelTbAiOperations.failure(e.getStatus(), e.getMessage());
        }
    }

}
