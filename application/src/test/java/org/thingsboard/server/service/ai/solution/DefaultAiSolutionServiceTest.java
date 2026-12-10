// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.ai.solution;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.thingsboard.ai.common.channel.ChannelProtocol;
import org.thingsboard.ai.common.channel.SolutionChatRequest;
import org.thingsboard.ai.common.channel.SolutionDataRequest;
import org.thingsboard.ai.common.channel.SolutionOperationRequest;
import org.thingsboard.ai.common.channel.SolutionStepRequest;
import org.thingsboard.ai.common.client.TbAiClient;
import org.thingsboard.ai.common.data.solution.SolutionStep;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.cache.limits.RateLimitService;
import org.thingsboard.server.common.data.exception.ThingsboardErrorCode;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.limit.LimitedApi;
import org.thingsboard.server.exception.ThingsboardRuntimeException;
import org.thingsboard.server.service.ai.TbAiService;
import org.thingsboard.server.service.ai.transport.TbAiOperation;
import org.thingsboard.server.service.ai.transport.TbAiOperations;
import org.thingsboard.server.service.ai.transport.TbAiTurnContext;
import org.thingsboard.server.service.security.model.SecurityUser;


import java.util.List;
import java.util.Objects;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.lenient;

@ExtendWith(MockitoExtension.class)
class DefaultAiSolutionServiceTest {

    @Mock
    TbAiService tbAiService;
    @Mock
    TbAiClient.TokenProvider tokenProvider;
    @Mock
    TbAiClient.TbAiResponse tbAiResponse;
    @Mock
    TbAiOperations operations;
    @Mock
    SecurityUser user;
    @Mock
    RateLimitService rateLimitService;

    TenantId tenantId = TenantId.fromUUID(UUID.randomUUID());

    String clientOrigin = "https://tb.example.com";

    DefaultAiSolutionService service;

    @BeforeEach
    void setUp() {
        service = new DefaultAiSolutionService(tbAiService, operations, rateLimitService);
        lenient().when(user.getTenantId()).thenReturn(tenantId);
        lenient().when(rateLimitService.checkRateLimit(LimitedApi.AI_CHAT_REQUESTS, tenantId)).thenReturn(true);
        lenient().when(operations.execute(any(TbAiOperation.class), any(SecurityUser.class), any(TbAiClient.TokenProvider.class)))
                .thenReturn(tbAiResponse);
    }

    @Test
    void shouldProcessWithCreditCheckAndDelegateToClient_whenStartNewCalled() {
        // GIVEN
        JsonNode expectedResponse = solutionResponse(UUID.randomUUID(), "Energy Monitoring", false, false);
        given(tbAiService.process(any(), same(user))).willReturn(expectedResponse);

        // WHEN
        JsonNode result = service.startNew(user);

        // THEN
        assertThat(result).isSameAs(expectedResponse);

        assertThat(captureProcessCallWithCreditCheck().apply(tokenProvider)).isSameAs(tbAiResponse);
        then(operations).should().execute(argThat(operation -> ChannelProtocol.SOLUTION_START.equals(operation.type())
                && Objects.equals(null, operation.payload())), same(user), same(tokenProvider));
        then(tbAiService).shouldHaveNoMoreInteractions();
    }

    @Test
    void shouldProcessWithoutCreditCheckAndDelegateToClient_whenGetSolutionCalled() {
        // GIVEN
        UUID solutionId = UUID.randomUUID();
        JsonNode expectedResponse = solutionResponse(solutionId, "Energy Monitoring", false, false);
        given(tbAiService.process(any(), same(user), eq(false))).willReturn(expectedResponse);

        // WHEN
        JsonNode result = service.getSolution(solutionId, user);

        // THEN
        assertThat(result).isSameAs(expectedResponse);

        assertThat(captureProcessCallWithoutCreditCheck().apply(tokenProvider)).isSameAs(tbAiResponse);
        then(operations).should().execute(argThat(operation -> ChannelProtocol.SOLUTION_GET.equals(operation.type())
                && Objects.equals(new SolutionOperationRequest(solutionId), operation.payload())), same(user), same(tokenProvider));
        then(tbAiService).shouldHaveNoMoreInteractions();
    }

    @Test
    void shouldProcessWithoutCreditCheckAndDelegateToClient_whenGetSolutionsCalled() {
        // GIVEN
        JsonNode expectedResponse = solutionInfosResponse(UUID.randomUUID(), "Energy Monitoring");
        given(tbAiService.process(any(), same(user), eq(false))).willReturn(expectedResponse);

        // WHEN
        JsonNode result = service.getSolutions(user);

        // THEN
        assertThat(result).isSameAs(expectedResponse);

        assertThat(captureProcessCallWithoutCreditCheck().apply(tokenProvider)).isSameAs(tbAiResponse);
        then(operations).should().execute(argThat(operation -> ChannelProtocol.SOLUTION_LIST.equals(operation.type())
                && Objects.equals(null, operation.payload())), same(user), same(tokenProvider));
        then(tbAiService).shouldHaveNoMoreInteractions();
    }

    @Test
    void shouldRejectWithoutCallingTheAiService_whenAMessageHasNeitherTextNorFiles() {
        // WHEN
        Throwable thrown = catchThrowable(() -> service.chat(UUID.randomUUID(), SolutionStep.INITIAL_CONFIGURATION, null, List.of(), user));

        // THEN
        assertThat(thrown).isInstanceOf(ThingsboardRuntimeException.class).hasMessage("Message cannot be blank");
        assertThat(((ThingsboardRuntimeException) thrown).getErrorCode()).isEqualTo(ThingsboardErrorCode.BAD_REQUEST_PARAMS);
        then(tbAiService).shouldHaveNoInteractions();
    }

    @Test
    void shouldRefuseWithTooManyRequestsWithoutCallingTheAiService_whenTheTenantIsOverTheChatRequestsLimit() {
        // GIVEN
        given(rateLimitService.checkRateLimit(LimitedApi.AI_CHAT_REQUESTS, tenantId)).willReturn(false);

        // WHEN
        Throwable thrown = catchThrowable(() -> service.chat(UUID.randomUUID(), SolutionStep.INITIAL_CONFIGURATION, "Add humidity", List.of(), user));

        // THEN
        assertThat(thrown).isInstanceOf(ThingsboardRuntimeException.class).hasMessage("Rate limit exceeded");
        assertThat(((ThingsboardRuntimeException) thrown).getErrorCode()).isEqualTo(ThingsboardErrorCode.TOO_MANY_REQUESTS);
        then(tbAiService).shouldHaveNoInteractions();
    }

    @ParameterizedTest
    @EnumSource(SolutionStep.class)
    void shouldProcessWithCreditCheckAndDelegateToClient_whenChatCalled(SolutionStep step) {
        // GIVEN
        UUID solutionId = UUID.randomUUID();
        String message = "Add humidity monitoring to the solution.";
        JsonNode expectedResponse = solutionResponse(solutionId, "Energy Monitoring", false, false);
        given(tbAiService.process(any(), same(user))).willReturn(expectedResponse);

        // WHEN
        JsonNode result = service.chat(solutionId, step, message, List.of(), user);

        // THEN
        assertThat(result).isSameAs(expectedResponse);

        assertThat(captureProcessCallWithCreditCheck().apply(tokenProvider)).isSameAs(tbAiResponse);
        then(operations).should().execute(argThat(operation -> ChannelProtocol.SOLUTION_CHAT.equals(operation.type())
                && Objects.equals(new SolutionChatRequest(solutionId, step, message), operation.payload())), same(user), same(tokenProvider));
        then(tbAiService).shouldHaveNoMoreInteractions();
    }

    @Test
    void shouldProcessWithCreditCheckAndDelegateToClient_whenCreateSolutionCalled() {
        // GIVEN
        UUID solutionId = UUID.randomUUID();
        JsonNode expectedResponse = solutionResponse(solutionId, "Energy Monitoring", true, false);
        given(tbAiService.process(any(), same(user))).willReturn(expectedResponse);

        // WHEN
        JsonNode result = service.createSolution(solutionId, user);

        // THEN
        assertThat(result).isSameAs(expectedResponse);

        assertThat(captureProcessCallWithCreditCheck().apply(tokenProvider)).isSameAs(tbAiResponse);
        then(operations).should().execute(argThat(operation -> ChannelProtocol.SOLUTION_CREATE.equals(operation.type())
                && Objects.equals(new SolutionOperationRequest(solutionId), operation.payload())), same(user), same(tokenProvider));
        then(tbAiService).shouldHaveNoMoreInteractions();
    }

    @Test
    void shouldProcessWithCreditCheckAndDelegateToClient_whenUpdateDataCalled() {
        // GIVEN
        UUID solutionId = UUID.randomUUID();
        String dataKey = "solutionTitle";
        JsonNode value = TextNode.valueOf("Energy Monitoring");
        JsonNode expectedResponse = solutionResponse(solutionId, "Energy Monitoring", false, false);
        given(tbAiService.process(any(), same(user))).willReturn(expectedResponse);

        // WHEN
        JsonNode result = service.updateData(solutionId, dataKey, value, user);

        // THEN
        assertThat(result).isSameAs(expectedResponse);

        assertThat(captureProcessCallWithCreditCheck().apply(tokenProvider)).isSameAs(tbAiResponse);
        then(operations).should().execute(argThat(operation -> ChannelProtocol.SOLUTION_DATA_UPDATE.equals(operation.type())
                && Objects.equals(new SolutionDataRequest(solutionId, dataKey, value), operation.payload())), same(user), same(tokenProvider));
        then(tbAiService).shouldHaveNoMoreInteractions();
    }

    @ParameterizedTest
    @EnumSource(SolutionStep.class)
    void shouldProcessWithoutCreditCheckAndDelegateToClient_whenClearStepCalled(SolutionStep step) {
        // GIVEN
        UUID solutionId = UUID.randomUUID();
        given(tbAiService.process(any(), same(user), eq(false))).willReturn(null);

        // WHEN
        service.clearStep(solutionId, step, user);

        // THEN
        assertThat(captureProcessCallWithoutCreditCheck().apply(tokenProvider)).isSameAs(tbAiResponse);
        then(operations).should().execute(argThat(operation -> ChannelProtocol.SOLUTION_STEP_CLEAR.equals(operation.type())
                && Objects.equals(new SolutionStepRequest(solutionId, step), operation.payload())), same(user), same(tokenProvider));
        then(tbAiService).shouldHaveNoMoreInteractions();
    }

    @Test
    void shouldProcessWithoutCreditCheckAndDelegateToClient_whenStopSolutionCalled() {
        // GIVEN
        UUID solutionId = UUID.randomUUID();
        given(tbAiService.process(any(), same(user), eq(false))).willReturn(null);

        // WHEN
        service.stopSolution(solutionId, user);

        // THEN
        assertThat(captureProcessCallWithoutCreditCheck().apply(tokenProvider)).isSameAs(tbAiResponse);
        then(operations).should().execute(argThat(operation -> ChannelProtocol.SOLUTION_STOP.equals(operation.type())
                && Objects.equals(new SolutionOperationRequest(solutionId), operation.payload())), same(user), same(tokenProvider));
        then(tbAiService).shouldHaveNoMoreInteractions();
    }

    @Test
    void shouldProcessWithoutCreditCheckAndDelegateToClient_whenInstallSolutionCalled() {
        // GIVEN
        UUID solutionId = UUID.randomUUID();
        String tbAccessToken = "tb-access-token";
        JsonNode expectedResponse = solutionInstallResultResponse(UUID.randomUUID());
        given(tbAiService.process(any(), same(user), eq(false))).willReturn(expectedResponse);
        stubOperations();

        // WHEN
        JsonNode result = service.installSolution(solutionId, tbAccessToken, clientOrigin, user);

        // THEN
        assertThat(result).isSameAs(expectedResponse);

        assertThat(captureProcessCallWithoutCreditCheck().apply(tokenProvider)).isSameAs(tbAiResponse);
        TbAiTurnContext[] context = new TbAiTurnContext[1];
        TbAiOperation operation = captureOperation(context);
        assertThat(operation.type()).isEqualTo(ChannelProtocol.SOLUTION_INSTALL);
        assertThat(operation.payload()).isEqualTo(new SolutionOperationRequest(solutionId));
        assertThat(context[0].clientOrigin()).isEqualTo(clientOrigin);
        assertThat(context[0].tbAccessToken()).isEqualTo(tbAccessToken);
        assertThat(context[0].tokenProvider()).isSameAs(tokenProvider);
        then(tbAiService).shouldHaveNoMoreInteractions();
    }

    @Test
    void shouldProcessWithoutCreditCheckAndDelegateToClient_whenUninstallSolutionCalled() {
        // GIVEN
        UUID solutionId = UUID.randomUUID();
        String tbAccessToken = "tb-access-token";
        JsonNode expectedResponse = solutionResponse(solutionId, "Energy Monitoring", true, false);
        given(tbAiService.process(any(), same(user), eq(false))).willReturn(expectedResponse);
        stubOperations();

        // WHEN
        JsonNode result = service.uninstallSolution(solutionId, tbAccessToken, clientOrigin, user);

        // THEN
        assertThat(result).isSameAs(expectedResponse);

        assertThat(captureProcessCallWithoutCreditCheck().apply(tokenProvider)).isSameAs(tbAiResponse);
        TbAiTurnContext[] context = new TbAiTurnContext[1];
        TbAiOperation operation = captureOperation(context);
        assertThat(operation.type()).isEqualTo(ChannelProtocol.SOLUTION_UNINSTALL);
        assertThat(operation.payload()).isEqualTo(new SolutionOperationRequest(solutionId));
        assertThat(context[0].clientOrigin()).isEqualTo(clientOrigin);
        assertThat(context[0].tbAccessToken()).isEqualTo(tbAccessToken);
        assertThat(context[0].tokenProvider()).isSameAs(tokenProvider);
        then(tbAiService).shouldHaveNoMoreInteractions();
    }

    @Test
    void shouldProcessWithoutCreditCheckAndDelegateToClient_whenDeleteSolutionCalled() {
        // GIVEN
        UUID solutionId = UUID.randomUUID();
        given(tbAiService.process(any(), same(user), eq(false))).willReturn(null);

        // WHEN
        service.deleteSolution(solutionId, user);

        // THEN
        assertThat(captureProcessCallWithoutCreditCheck().apply(tokenProvider)).isSameAs(tbAiResponse);
        then(operations).should().execute(argThat(operation -> ChannelProtocol.SOLUTION_DELETE.equals(operation.type())
                && Objects.equals(new SolutionOperationRequest(solutionId), operation.payload())), same(user), same(tokenProvider));
        then(tbAiService).shouldHaveNoMoreInteractions();
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private TbAiService.TbAiCall<TbAiClient.TbAiResponse> captureProcessCallWithoutCreditCheck() {
        ArgumentCaptor<TbAiService.TbAiCall> callCaptor = ArgumentCaptor.forClass(TbAiService.TbAiCall.class);
        then(tbAiService).should().process(callCaptor.capture(), same(user), eq(false));
        return callCaptor.getValue();
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private TbAiService.TbAiCall<TbAiClient.TbAiResponse> captureProcessCallWithCreditCheck() {
        ArgumentCaptor<TbAiService.TbAiCall> callCaptor = ArgumentCaptor.forClass(TbAiService.TbAiCall.class);
        then(tbAiService).should().process(callCaptor.capture(), same(user));
        return callCaptor.getValue();
    }

    private void stubOperations() {
        given(operations.execute(any(), any())).willReturn(tbAiResponse);
    }

    private TbAiOperation captureOperation(TbAiTurnContext[] context) {
        ArgumentCaptor<TbAiOperation> operationCaptor = ArgumentCaptor.forClass(TbAiOperation.class);
        ArgumentCaptor<TbAiTurnContext> contextCaptor = ArgumentCaptor.forClass(TbAiTurnContext.class);
        then(operations).should().execute(operationCaptor.capture(), contextCaptor.capture());
        context[0] = contextCaptor.getValue();
        return operationCaptor.getValue();
    }

    private static ObjectNode solutionResponse(UUID solutionId, String solutionTitle, boolean built, boolean installed) {
        ObjectNode response = JacksonUtil.newObjectNode()
                .put("id", solutionId.toString())
                .put("createdTime", 1716460800000L)
                .put("tenantId", UUID.randomUUID().toString());
        response.set("states", solutionStatesResponse());
        response.set("data", solutionDataResponse(solutionTitle));
        response.set("metadata", solutionMetadataResponse(built, installed));
        return response;
    }

    private static ObjectNode solutionStatesResponse() {
        ObjectNode state = JacksonUtil.newObjectNode()
                .put("chatId", UUID.randomUUID().toString())
                .put("status", "IN_PROGRESS")
                .put("built", false)
                .put("skipInterviewAllowed", true);
        state.set("messages", JacksonUtil.newArrayNode()
                .add(chatMessage("AI", "Let's configure this solution.")));
        state.set("pendingChanges", JacksonUtil.newArrayNode()
                .add("Create humidity alarm rule"));

        ObjectNode states = JacksonUtil.newObjectNode();
        states.set("INITIAL_CONFIGURATION", state);
        return states;
    }

    private static ObjectNode solutionDataResponse(String solutionTitle) {
        return JacksonUtil.newObjectNode()
                .put("solutionTitle", solutionTitle)
                .put("solutionCounter", 7)
                .put("summary", "Monitor energy usage and humidity for the building.")
                .put("demoRequirements", "Use simulated telemetry.")
                .put("dashboardRequirements", "Show temperature, humidity and energy consumption.");
    }

    private static ObjectNode solutionMetadataResponse(boolean built, boolean installed) {
        ObjectNode metadata = JacksonUtil.newObjectNode()
                .put("built", built)
                .put("installed", installed);
        metadata.set("failures", JacksonUtil.newObjectNode());
        return metadata;
    }

    private static ArrayNode solutionInfosResponse(UUID solutionId, String solutionTitle) {
        return JacksonUtil.newArrayNode()
                .add(JacksonUtil.newObjectNode()
                        .put("id", solutionId.toString())
                        .put("createdTime", 1716460800000L)
                        .put("solutionTitle", solutionTitle)
                        .put("built", true)
                        .put("installed", false));
    }

    private static ObjectNode solutionInstallResultResponse(UUID dashboardId) {
        ObjectNode mainDashboardId = JacksonUtil.newObjectNode()
                .put("entityType", "DASHBOARD")
                .put("id", dashboardId.toString());
        ObjectNode response = JacksonUtil.newObjectNode();
        response.set("createdEntities", JacksonUtil.newArrayNode());
        response.set("mainDashboardId", mainDashboardId);
        response.set("entityResults", JacksonUtil.newObjectNode());
        return response;
    }

    private static ObjectNode chatMessage(String from, String content) {
        return JacksonUtil.newObjectNode()
                .put("from", from)
                .put("content", content);
    }

}
