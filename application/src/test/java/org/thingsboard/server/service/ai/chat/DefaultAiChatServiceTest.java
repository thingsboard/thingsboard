// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.ai.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.codec.ServerSentEvent;
import org.thingsboard.ai.common.channel.ChannelProtocol;
import org.thingsboard.ai.common.channel.ChatOperationRequest;
import org.thingsboard.ai.common.client.TbAiClient;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.cache.limits.RateLimitService;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.limit.LimitedApi;
import org.thingsboard.server.service.ai.TbAiService;
import org.thingsboard.server.service.ai.transport.TbAiTransport;
import org.thingsboard.server.service.ai.transport.TbAiTurnContext;
import org.thingsboard.server.service.ai.transport.TbAiTurnLink;
import org.thingsboard.server.service.ai.transport.TbAiOperation;
import org.thingsboard.server.service.ai.transport.TbAiOperations;
import org.thingsboard.server.service.security.model.SecurityUser;
import reactor.core.publisher.Flux;

import java.util.Objects;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.lenient;

@ExtendWith(MockitoExtension.class)
class DefaultAiChatServiceTest {

    @Mock
    TbAiService tbAiService;
    @Mock
    TbAiClient.TokenProvider tokenProvider;
    @Mock
    TbAiClient.TbAiResponse tbAiResponse;
    @Mock
    SecurityUser user;
    @Mock
    TbAiOperations operations;
    @Mock
    TbAiTransport tbAiTransport;
    @Mock
    RateLimitService rateLimitService;

    DefaultAiChatService service;

    @BeforeEach
    void setUp() {
        service = new DefaultAiChatService(tbAiService, tbAiTransport, operations, rateLimitService);
        lenient().when(operations.execute(any(TbAiOperation.class), any(SecurityUser.class), any(TbAiClient.TokenProvider.class)))
                .thenReturn(tbAiResponse);
    }

    @Test
    void shouldProcessWithCreditCheckAndDelegateToClient_whenCreateChatCalled() {
        // GIVEN
        JsonNode request = createChatRequest("New chat");
        UUID chatId = UUID.randomUUID();
        JsonNode expectedResponse = TextNode.valueOf(chatId.toString());
        given(tbAiService.process(any(), same(user), eq(true))).willReturn(expectedResponse);

        // WHEN
        JsonNode result = service.createChat(request, user);

        // THEN
        assertThat(result).isSameAs(expectedResponse);

        assertThat(captureProcessCall(true).apply(tokenProvider)).isSameAs(tbAiResponse);
        then(operations).should().execute(argThat(operation -> ChannelProtocol.CHAT_CREATE.equals(operation.type())
                && Objects.equals(new ChatOperationRequest(null, request), operation.payload())), same(user), same(tokenProvider));
        then(tbAiService).shouldHaveNoMoreInteractions();
    }

    @Test
    void shouldProcessWithoutCreditCheckAndDelegateToClient_whenUpdateChatCalled() {
        // GIVEN
        UUID chatId = UUID.randomUUID();
        JsonNode request = updateChatRequest("Updated chat");
        given(tbAiService.process(any(), same(user), eq(false))).willReturn(null);

        // WHEN
        service.updateChat(chatId, request, user);

        // THEN
        assertThat(captureProcessCall(false).apply(tokenProvider)).isSameAs(tbAiResponse);
        then(operations).should().execute(argThat(operation -> ChannelProtocol.CHAT_UPDATE.equals(operation.type())
                && Objects.equals(new ChatOperationRequest(chatId, request), operation.payload())), same(user), same(tokenProvider));
        then(tbAiService).shouldHaveNoMoreInteractions();
    }

    @Test
    void shouldProcessWithoutCreditCheckAndDelegateToClient_whenListChatsCalled() {
        // GIVEN
        UUID chatId = UUID.randomUUID();
        JsonNode expectedResponse = chatSummariesResponse(chatId, 1716460800000L, "My Test Chat");
        given(tbAiService.process(any(), same(user), eq(false))).willReturn(expectedResponse);

        // WHEN
        JsonNode result = service.listChats(user);

        // THEN
        assertThat(result).isSameAs(expectedResponse);

        assertThat(captureProcessCall(false).apply(tokenProvider)).isSameAs(tbAiResponse);
        then(operations).should().execute(argThat(operation -> ChannelProtocol.CHAT_LIST.equals(operation.type())
                && Objects.equals(null, operation.payload())), same(user), same(tokenProvider));
        then(tbAiService).shouldHaveNoMoreInteractions();
    }

    @Test
    void shouldProcessWithoutCreditCheckAndDelegateToClient_whenGetChatMessagesCalled() {
        // GIVEN
        UUID chatId = UUID.randomUUID();
        JsonNode expectedResponse = chatMessagesResponse("Hello", "Hi there!");
        given(tbAiService.process(any(), same(user), eq(false))).willReturn(expectedResponse);

        // WHEN
        JsonNode result = service.getChatMessages(chatId, user);

        // THEN
        assertThat(result).isSameAs(expectedResponse);

        assertThat(captureProcessCall(false).apply(tokenProvider)).isSameAs(tbAiResponse);
        then(operations).should().execute(argThat(operation -> ChannelProtocol.CHAT_MESSAGES.equals(operation.type())
                && Objects.equals(new ChatOperationRequest(chatId, JacksonUtil.newObjectNode().put("toolCards", true)), operation.payload())),
                same(user), same(tokenProvider));
        then(tbAiService).shouldHaveNoMoreInteractions();
    }

    @Test
    void shouldProcessWithoutCreditCheckAndDelegateToClient_whenDeleteChatCalled() {
        // GIVEN
        UUID chatId = UUID.randomUUID();
        given(tbAiService.process(any(), same(user), eq(false))).willReturn(null);

        // WHEN
        service.deleteChat(chatId, user);

        // THEN
        assertThat(captureProcessCall(false).apply(tokenProvider)).isSameAs(tbAiResponse);
        then(operations).should().execute(argThat(operation -> ChannelProtocol.CHAT_DELETE.equals(operation.type())
                && Objects.equals(new ChatOperationRequest(chatId, null), operation.payload())), same(user), same(tokenProvider));
        then(tbAiService).shouldHaveNoMoreInteractions();
    }

    @Test
    void shouldProcessWithoutCreditCheckAndDelegateToClient_whenStopChatCalled() {
        // GIVEN
        UUID chatId = UUID.randomUUID();
        given(tbAiService.process(any(), same(user), eq(false))).willReturn(null);

        // WHEN
        service.stopChat(chatId, null, user);

        // THEN
        assertThat(captureProcessCall(false).apply(tokenProvider)).isSameAs(tbAiResponse);
        then(operations).should().execute(argThat(operation -> ChannelProtocol.CHAT_STOP.equals(operation.type())
                && Objects.equals(new ChatOperationRequest(chatId, null), operation.payload())), same(user), same(tokenProvider));
        then(tbAiService).shouldHaveNoMoreInteractions();
    }

    @Test
    void shouldPassTheStopRequestThrough_whenOnlyTheWaitIsStopped() {
        // GIVEN
        UUID chatId = UUID.randomUUID();
        JsonNode request = JacksonUtil.newObjectNode().put("waitOnly", true);
        given(tbAiService.process(any(), same(user), eq(false))).willReturn(null);

        // WHEN
        service.stopChat(chatId, request, user);

        // THEN
        assertThat(captureProcessCall(false).apply(tokenProvider)).isSameAs(tbAiResponse);
        then(operations).should().execute(argThat(operation -> ChannelProtocol.CHAT_STOP.equals(operation.type())
                && Objects.equals(new ChatOperationRequest(chatId, request), operation.payload())), same(user), same(tokenProvider));
        then(tbAiService).shouldHaveNoMoreInteractions();
    }

    @Test
    void shouldProcessStreamAndDelegateToTransportWithTurnContext_whenSendChatMessageWithClientContextCalled() {
        // GIVEN
        UUID chatId = UUID.randomUUID();
        JsonNode request = sendMessageBody("Generate a dashboard", "DASHBOARD_LIST");
        String tbAccessToken = "tb-access-token";
        String acceptLanguage = "es-ES";
        Flux<ServerSentEvent<String>> expectedStream = Flux.just(ServerSentEvent.<String>builder()
                .event("assistantMessage")
                .data("{\"message\":\"ok\"}")
                .build());
        TenantId tenantId = TenantId.fromUUID(UUID.randomUUID());
        given(user.getTenantId()).willReturn(tenantId);
        given(rateLimitService.checkRateLimit(LimitedApi.AI_CHAT_REQUESTS, tenantId)).willReturn(true);
        given(tbAiService.processStream(eq(chatId), any(), same(user), any(TbAiTurnLink.class), eq(true))).willReturn(expectedStream);
        var clientOrigin = "https://tb.example.com";
        var expectedContext = new TbAiTurnContext(user, tbAccessToken, acceptLanguage, tokenProvider, clientOrigin);
        given(tbAiTransport.sendChatMessage(eq(chatId), same(request), eq(expectedContext), any(TbAiTurnLink.class))).willReturn(expectedStream);

        // WHEN
        Flux<ServerSentEvent<String>> result = service.sendChatMessage(chatId, request, tbAccessToken, acceptLanguage, clientOrigin, user);

        // THEN
        assertThat(result).isSameAs(expectedStream);

        ProcessStreamCall call = captureProcessStreamCall(chatId, true);
        assertThat(call.action().apply(tokenProvider)).isSameAs(expectedStream);
        then(tbAiTransport).should().sendChatMessage(eq(chatId), same(request), eq(expectedContext), same(call.link()));
        then(tbAiTransport).shouldHaveNoMoreInteractions();
        then(tbAiService).shouldHaveNoMoreInteractions();
    }

    @Test
    void shouldAnswerWithRateLimitedError_whenTenantExceedsAiChatRequestsLimit() {
        // GIVEN
        UUID chatId = UUID.randomUUID();
        TenantId tenantId = TenantId.fromUUID(UUID.randomUUID());
        given(user.getTenantId()).willReturn(tenantId);
        given(rateLimitService.checkRateLimit(LimitedApi.AI_CHAT_REQUESTS, tenantId)).willReturn(false);

        // WHEN
        var events = service.sendChatMessage(chatId, sendMessageBody("And how many assets?", "DEVICE_LIST"),
                "tb-access-token", "en-US", "https://tb.example.com", user).collectList().block();

        // THEN
        assertThat(events).hasSize(1);
        assertThat(events.get(0).event()).isEqualTo("error");
        assertThat(events.get(0).data()).isEqualTo("{\"message\":\"Rate limit exceeded\",\"code\":\"RATE_LIMITED\"}");
        then(tbAiService).shouldHaveNoInteractions();
        then(tbAiTransport).shouldHaveNoInteractions();
    }

    @Test
    void shouldFollowTheRunningTurnWithoutCreditCheck_whenResumeChatCalled() {
        // GIVEN
        UUID chatId = UUID.randomUUID();
        Flux<ServerSentEvent<String>> expectedStream = Flux.just(ServerSentEvent.<String>builder()
                .event("turnResumed")
                .data("{}")
                .build());
        given(tbAiService.processStream(eq(chatId), any(), same(user), any(TbAiTurnLink.class), eq(false))).willReturn(expectedStream);
        var clientOrigin = "https://tb.example.com";
        var expectedContext = new TbAiTurnContext(user, "tb-access-token", "en-US", tokenProvider, clientOrigin);
        given(tbAiTransport.resumeChat(eq(chatId), eq(expectedContext), any(TbAiTurnLink.class))).willReturn(expectedStream);

        // WHEN
        Flux<ServerSentEvent<String>> result = service.resumeChat(chatId, "tb-access-token", "en-US", clientOrigin, user);

        // THEN
        assertThat(result).isSameAs(expectedStream);

        ProcessStreamCall call = captureProcessStreamCall(chatId, false);
        assertThat(call.action().apply(tokenProvider)).isSameAs(expectedStream);
        then(tbAiTransport).should().resumeChat(eq(chatId), eq(expectedContext), same(call.link()));
        then(tbAiTransport).shouldHaveNoMoreInteractions();
        then(tbAiService).shouldHaveNoMoreInteractions();
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private TbAiService.TbAiCall<TbAiClient.TbAiResponse> captureProcessCall(boolean checkCredits) {
        ArgumentCaptor<TbAiService.TbAiCall> callCaptor = ArgumentCaptor.forClass(TbAiService.TbAiCall.class);
        then(tbAiService).should().process(callCaptor.capture(), same(user), eq(checkCredits));
        return callCaptor.getValue();
    }

    private record ProcessStreamCall(TbAiService.TbAiCall<Flux<ServerSentEvent<String>>> action, TbAiTurnLink link) {}

    @SuppressWarnings({"rawtypes", "unchecked"})
    private ProcessStreamCall captureProcessStreamCall(UUID chatId, boolean checkCredits) {
        ArgumentCaptor<TbAiService.TbAiCall> callCaptor = ArgumentCaptor.forClass(TbAiService.TbAiCall.class);
        ArgumentCaptor<TbAiTurnLink> linkCaptor = ArgumentCaptor.forClass(TbAiTurnLink.class);
        then(tbAiService).should().processStream(eq(chatId), callCaptor.capture(), same(user), linkCaptor.capture(), eq(checkCredits));
        return new ProcessStreamCall(callCaptor.getValue(), linkCaptor.getValue());
    }

    private static ObjectNode createChatRequest(String title) {
        return JacksonUtil.newObjectNode()
                .put("title", title);
    }

    private static ObjectNode updateChatRequest(String title) {
        return JacksonUtil.newObjectNode()
                .put("title", title);
    }

    private static ObjectNode sendMessageBody(String message, String viewType) {
        ObjectNode body = JacksonUtil.newObjectNode().put("message", message);
        if (viewType != null) {
            ObjectNode clientContext = JacksonUtil.newObjectNode();
            clientContext.putObject("view").put("type", viewType);
            body.set("clientContext", clientContext);
        }
        return body;
    }

    private static ArrayNode chatSummariesResponse(UUID chatId, long createdTime, String title) {
        return JacksonUtil.newArrayNode()
                .add(JacksonUtil.newObjectNode()
                        .put("id", chatId.toString())
                        .put("createdTime", createdTime)
                        .put("title", title));
    }

    private static ArrayNode chatMessagesResponse(String userMessage, String assistantMessage) {
        return JacksonUtil.newArrayNode()
                .add(chatMessage("USER", userMessage))
                .add(chatMessage("AI", assistantMessage));
    }

    private static ObjectNode chatMessage(String from, String content) {
        return JacksonUtil.newObjectNode()
                .put("from", from)
                .put("content", content);
    }

}
