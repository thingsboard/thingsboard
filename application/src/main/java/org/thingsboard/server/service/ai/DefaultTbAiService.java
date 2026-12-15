// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.ai;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Service;
import org.thingsboard.ai.common.channel.ChannelProtocol;
import org.thingsboard.ai.common.client.TbAiClient;
import org.thingsboard.ai.common.client.TbAiClient.TbAiResponse;
import org.thingsboard.ai.common.data.usage.ApiUsageInfo;
import org.thingsboard.ai.common.dictation.DictationConnection;
import org.thingsboard.ai.common.dictation.DictationEvent;
import org.thingsboard.ai.common.dictation.DictationInfo;
import org.thingsboard.ai.common.dictation.DictationListener;
import org.thingsboard.ai.common.dictation.TbAiDictationClient;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.ApiUsageRecordKey;
import org.thingsboard.server.common.data.UsageInfo;
import org.thingsboard.server.common.data.User;
import org.thingsboard.server.common.data.exception.ThingsboardErrorCode;
import org.thingsboard.server.common.stats.TbApiUsageReportClient;
import org.thingsboard.server.dao.usage.UsageInfoService;
import org.thingsboard.server.exception.AiCreditsExceededException;
import org.thingsboard.server.exception.ThingsboardRuntimeException;
import org.thingsboard.server.queue.util.TbCoreComponent;
import org.thingsboard.server.service.ai.transport.TbAiChannelRejectedException;
import org.thingsboard.server.service.ai.transport.TbAiChannelUnavailableException;
import org.thingsboard.server.service.ai.transport.TbAiOperation;
import org.thingsboard.server.service.ai.transport.TbAiHandshakeTokenProvider;
import org.thingsboard.server.service.ai.transport.TbAiOperations;
import org.thingsboard.server.service.apiusage.TbApiUsageStateService;
import org.thingsboard.server.service.install.ProjectInfo;
import org.thingsboard.server.service.security.model.SecurityUser;
import org.thingsboard.server.service.ai.transport.TbAiTurnLink;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeoutException;

@Slf4j
@Service
@TbCoreComponent
@RequiredArgsConstructor
class DefaultTbAiService implements TbAiService {

    private final TbApiUsageStateService apiUsageStateService;
    private final TbApiUsageReportClient apiUsageReportClient;
    private final Optional<TbAiTokenProvider> tokenProvider;
    private final TbAiSettings aiSettings;
    private final TbAiOperations operations;
    private final TbAiDictationClient dictationClient;
    private final ProjectInfo projectInfo;
    private final UsageInfoService usageInfoService;

    @Override
    public JsonNode process(TbAiCall<TbAiResponse> call, SecurityUser user, boolean checkCredits) {
        checkEnabled();
        if (checkCredits) {
            checkApiUsage(user);
        }
        TbAiResponse response = call.apply(createCheckedTokenProvider(user));
        return processResponse(response, user);
    }

    @Override
    public Flux<ServerSentEvent<String>> processStream(UUID chatId, TbAiCall<Flux<ServerSentEvent<String>>> call, SecurityUser user,
                                                       TbAiTurnLink link, boolean checkCredits) {
        checkEnabled();
        if (checkCredits) {
            checkApiUsage(user);
        }
        TbAiClient.TokenProvider tokenProvider = createCheckedTokenProvider(user);
        return Flux.defer(() -> {
            // Eager subscribe so client cancel does not drop the trailing creditsUsed event.
            Sinks.Many<ServerSentEvent<String>> clientSink = Sinks.many().unicast().onBackpressureBuffer();

            call.apply(tokenProvider)
                    .timeout(Duration.ofSeconds(aiSettings.getSseInactivityTimeoutSeconds()))
                    .subscribe(
                            event -> {
                                if (log.isTraceEnabled()) {
                                    log.trace("[{}] Received SSE event '{}'{}: {}", chatId, event.event(),
                                            event.comment() != null ? " (comment: '" + event.comment() + "')" : "", truncate(event.data()));
                                }
                                var processed = processEvent(event, user);
                                if (processed != null) {
                                    clientSink.tryEmitNext(processed);
                                }
                            },
                            error -> {
                                clientSink.tryEmitNext(errorEvent(toUserFriendlyMessage(error)));
                                clientSink.tryEmitComplete();
                            },
                            clientSink::tryEmitComplete
                    );

            Flux<ServerSentEvent<String>> client = clientSink.asFlux();
            return link != null ? client.doOnCancel(link::clientLeft) : client;
        });
    }

    @Override
    public boolean isEnabled() {
        return aiSettings.isEnabled();
    }

    @Override
    public ApiUsageInfo getApiUsageInfo(SecurityUser user) {
        if (!isEnabled()) {
            return new ApiUsageInfo(Map.of(), 0);
        }
        try {
            return JacksonUtil.IGNORE_UNKNOWN_PROPERTIES_AND_ENUMS_JSON_MAPPER.treeToValue(
                    process(tokenProvider -> operations.execute(new TbAiOperation(ChannelProtocol.USAGE_GET, null), user, tokenProvider), user, false), ApiUsageInfo.class);
        } catch (Exception e) {
            log.warn("[{}][{}] Couldn't get AI API usage info", user.getTenantId(), user.getId(), e);
            return new ApiUsageInfo(Map.of(), 0);
        }
    }

    @Override
    public DictationInfo getDictationInfo(SecurityUser user) {
        if (!isEnabled() || tokenProvider.isEmpty()) {
            return DictationInfo.disabled();
        }
        try {
            DictationInfo info = JacksonUtil.IGNORE_UNKNOWN_PROPERTIES_AND_ENUMS_JSON_MAPPER.treeToValue(
                    process(provider -> operations.execute(new TbAiOperation(ChannelProtocol.DICTATION_CONFIG, null, ChannelProtocol.DICTATION_CAPABILITY), user, provider), user, false),
                    DictationInfo.class);
            return info != null ? info : DictationInfo.disabled();
        } catch (Exception e) {
            log.debug("[{}][{}] Dictation is not available: {}", user.getTenantId(), user.getId(), e.getMessage());
            return DictationInfo.disabled();
        }
    }

    @Override
    public Mono<DictationConnection> openDictation(SecurityUser user, String acceptLanguage, DictationListener listener) {
        checkEnabled();
        checkApiUsage(user);
        TbAiClient.TokenProvider handshake = new TbAiHandshakeTokenProvider(createCheckedTokenProvider(user), null,
                projectInfo.getProjectVersion(), acceptLanguage, creditsLeft(user));
        return dictationClient.connect(handshake, new DictationListener() {
            @Override
            public void onText(String text) {
                if (dictationEvent(text) instanceof DictationEvent.Ended ended) {
                    reportCreditsUsed(user, (int) ended.credits());
                }
                listener.onText(text);
            }

            @Override
            public void onClose(int code, String reason) {
                listener.onClose(code, reason);
            }
        });
    }

    private Long creditsLeft(SecurityUser user) {
        try {
            UsageInfo usage = usageInfoService.getUsageInfo(user.getTenantId());
            if (usage.getMaxAiCredits() <= 0) {
                return null;
            }
            return Math.max(0, usage.getMaxAiCredits() - usage.getAiCredits());
        } catch (RuntimeException e) {
            log.warn("[{}] Failed to read the AI credits left for a dictation", user.getTenantId(), e);
            return null;
        }
    }

    private static DictationEvent dictationEvent(String text) {
        try {
            return JacksonUtil.fromString(text, DictationEvent.class);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private void checkEnabled() {
        if (!isEnabled()) {
            throw new ThingsboardRuntimeException("AI feature is disabled", ThingsboardErrorCode.PERMISSION_DENIED);
        }
    }

    /**
     * Reads the token before the call reaches the channel pool, so a token the user may not have (e.g. AI is not in the
     * subscription plan) fails the call with its own error rather than as a channel that cannot be opened, and is
     * checked on every call rather than only when a channel opens.
     */
    private TbAiClient.TokenProvider createCheckedTokenProvider(SecurityUser user) {
        TbAiTokenProvider provider = tokenProvider.orElseThrow(() -> new ThingsboardRuntimeException("AI feature is not available", ThingsboardErrorCode.BAD_REQUEST_PARAMS));
        provider.getToken(user);
        return TbAiTokenProviderFactory.userScoped(provider, user);
    }

    private ServerSentEvent<String> processEvent(ServerSentEvent<String> event, SecurityUser user) {
        if ("creditsUsed".equals(event.event())) {
            JsonNode node = JacksonUtil.toJsonNode(event.data());
            if (node == null || !node.isObject() || !node.has("creditsUsed") || !node.get("creditsUsed").isIntegralNumber()) {
                log.error("Malformed creditsUsed event: {}", event);
                throw new IllegalStateException("Internal error");
            }
            reportCreditsUsed(user, node.get("creditsUsed").asInt());
            return null;
        }
        return event;
    }

    private static ServerSentEvent<String> errorEvent(String message) {
        return ServerSentEvent.<String>builder()
                .event("error")
                .data(JacksonUtil.toString(JacksonUtil.newObjectNode().put("message", message)))
                .build();
    }

    private static String toUserFriendlyMessage(Throwable e) {
        if (e instanceof TimeoutException) {
            return TbAiOperations.TIMED_OUT_MESSAGE;
        } else if (e instanceof TbAiChannelUnavailableException) {
            return TbAiOperations.UNAVAILABLE_MESSAGE;
        } else if (e instanceof TbAiChannelRejectedException || e instanceof ThingsboardRuntimeException) {
            return e.getMessage();
        }
        return "Internal error";
    }

    private JsonNode processResponse(TbAiResponse response, SecurityUser user) {
        reportCreditsUsed(user, response.getCreditsUsed());
        if (response.isSuccess()) {
            return response.getValue();
        } else {
            throw new ThingsboardRuntimeException(response.getError(), toErrorCode(response.getStatus()));
        }
    }

    static ThingsboardErrorCode toErrorCode(int status) {
        return switch (status) {
            case 400, 413, 415, 422 -> ThingsboardErrorCode.BAD_REQUEST_PARAMS;
            case 404 -> ThingsboardErrorCode.ITEM_NOT_FOUND;
            case 409 -> ThingsboardErrorCode.VERSION_CONFLICT;
            case 429 -> ThingsboardErrorCode.TOO_MANY_REQUESTS;
            case 401, 403 -> ThingsboardErrorCode.PERMISSION_DENIED;
            case 502, 503, 504 -> ThingsboardErrorCode.SERVICE_UNAVAILABLE;
            default -> ThingsboardErrorCode.GENERAL;
        };
    }

    private void checkApiUsage(SecurityUser user) {
        if (!apiUsageStateService.getApiUsageState(user.getTenantId()).isAiEnabled()) {
            throw new AiCreditsExceededException(AiCreditsExceededException.TENANT_LIMIT);
        }
    }

    private void reportCreditsUsed(User user, int creditsUsed) {
        if (creditsUsed > 0) {
            apiUsageReportClient.report(user.getTenantId(), user.getCustomerId(), ApiUsageRecordKey.AI_CREDITS_COUNT, creditsUsed);
        }
    }

    private static final String TRUNCATE_MARKER = "... (truncated)";

    private String truncate(String data) {
        return StringUtils.abbreviate(data, TRUNCATE_MARKER, aiSettings.getSseLogMaxDataLength());
    }

}
