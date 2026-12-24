// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.ai.dictation;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.web.socket.BinaryMessage;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketMessage;
import org.springframework.web.socket.WebSocketSession;
import org.thingsboard.ai.common.dictation.DictationConnection;
import org.thingsboard.ai.common.dictation.DictationListener;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.id.CustomerId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.id.UserId;
import org.thingsboard.server.common.data.permission.Operation;
import org.thingsboard.server.common.data.permission.Resource;
import org.thingsboard.server.common.data.security.Authority;
import org.thingsboard.server.exception.AiCreditsExceededException;
import org.thingsboard.server.queue.scheduler.SchedulerComponent;
import org.thingsboard.server.service.ai.TbAiService;
import org.thingsboard.server.service.security.auth.jwt.JwtAuthenticationProvider;
import org.thingsboard.server.service.security.model.SecurityUser;
import org.thingsboard.server.service.security.permission.AccessControlService;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.core.scheduler.Schedulers;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.never;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AiDictationWebSocketHandlerTest {

    static final String TOKEN = "jwt";
    static final String START = "{\"type\":\"start\"}";
    static final String CANCEL = "{\"type\":\"cancel\"}";
    static final String ENDED = "{\"type\":\"ended\",\"reason\":\"cancelled\",\"seconds\":1.0,\"credits\":100}";
    static final long AUTH_TIMEOUT_MS = 10_000;

    @Mock
    TbAiService aiService;
    @Mock
    JwtAuthenticationProvider authenticationProvider;
    @Mock
    AccessControlService accessControlService;
    @Mock
    SchedulerComponent scheduler;
    @Mock
    WebSocketSession session;
    @Mock
    DictationConnection connection;

    AiDictationWebSocketHandler handler;
    Map<String, Object> attributes;
    List<String> sent;
    List<CloseStatus> closed;

    @BeforeEach
    void setUp() throws Exception {
        handler = new AiDictationWebSocketHandler(aiService, authenticationProvider, accessControlService, scheduler,
                Schedulers.immediate(), AUTH_TIMEOUT_MS, 5000);
        attributes = new HashMap<>();
        sent = new ArrayList<>();
        closed = new ArrayList<>();
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.ACCEPT_LANGUAGE, "uk-UA");
        given(session.getId()).willReturn("s1");
        given(session.getAttributes()).willReturn(attributes);
        given(session.getHandshakeHeaders()).willReturn(headers);
        given(session.isOpen()).willReturn(true);
        willAnswer(invocation -> sent.add(((TextMessage) invocation.getArgument(0)).getPayload()))
                .given(session).sendMessage(any(TextMessage.class));
        willAnswer(invocation -> closed.add(invocation.getArgument(0))).given(session).close(any(CloseStatus.class));
    }

    @Test
    void shouldFailUnauthorized_whenNoAuthArrivesBeforeTimeout() {
        // GIVEN
        Runnable timeout = connect();

        // WHEN
        timeout.run();

        // THEN
        assertThat(sent).containsExactly(error("UNAUTHORIZED", "Authentication required"));
        assertThat(closed).containsExactly(CloseStatus.POLICY_VIOLATION);
        then(aiService).shouldHaveNoInteractions();
    }

    @Test
    void shouldIgnoreAuthTimeout_whenAuthenticatedInTime() {
        // GIVEN
        Runnable timeout = connect();
        authenticateAs(Authority.TENANT_ADMIN);
        given(aiService.openDictation(any(), any(), any())).willReturn(Mono.just(connection));
        send(auth());

        // WHEN
        timeout.run();

        // THEN
        assertThat(sent).isEmpty();
        assertThat(closed).isEmpty();
    }

    @Test
    void shouldFailUnauthorized_whenFirstMessageIsNotAuth() {
        // GIVEN
        connect();

        // WHEN
        send(new BinaryMessage(new byte[]{1, 2}));

        // THEN
        assertThat(sent).containsExactly(error("UNAUTHORIZED", "Authentication required"));
        assertThat(closed).containsExactly(CloseStatus.POLICY_VIOLATION);
    }

    @Test
    void shouldFailUnauthorized_whenTokenIsInvalid() {
        // GIVEN
        connect();
        given(authenticationProvider.authenticate(TOKEN)).willThrow(new BadCredentialsException("Token has expired"));

        // WHEN
        send(auth());

        // THEN
        assertThat(sent).containsExactly(error("UNAUTHORIZED", "Authentication failed"));
        assertThat(closed).containsExactly(CloseStatus.POLICY_VIOLATION);
        then(aiService).shouldHaveNoInteractions();
    }

    @Test
    void shouldFailForbidden_whenUserIsNotTenantAdmin() {
        // GIVEN
        connect();
        authenticateAs(Authority.CUSTOMER_USER);

        // WHEN
        send(auth());

        // THEN
        assertThat(sent).containsExactly(error("FORBIDDEN", "Dictation is not available for this user"));
        assertThat(closed).containsExactly(CloseStatus.POLICY_VIOLATION);
        then(aiService).shouldHaveNoInteractions();
    }

    @Test
    void shouldCheckAiWritePermission_whenTenantAdminAuthenticates() throws Exception {
        // GIVEN
        connect();
        SecurityUser user = authenticateAs(Authority.TENANT_ADMIN);
        given(aiService.openDictation(any(), any(), any())).willReturn(Mono.just(connection));

        // WHEN
        send(auth());

        // THEN
        then(accessControlService).should().checkPermission(user, Resource.AI, Operation.WRITE);
        then(aiService).should().openDictation(eq(user), eq("uk-UA"), any());
    }

    @Test
    void shouldFailNoCredits_whenTenantHasNoCreditsLeft() {
        // GIVEN
        connect();
        authenticateAs(Authority.TENANT_ADMIN);
        given(aiService.openDictation(any(), any(), any())).willThrow(new AiCreditsExceededException(AiCreditsExceededException.TENANT_LIMIT));

        // WHEN
        send(auth());

        // THEN
        assertThat(sent).containsExactly(error("NO_CREDITS", "No AI credits left"));
        assertThat(closed).containsExactly(CloseStatus.POLICY_VIOLATION);
    }

    @Test
    void shouldForwardQueuedMessagesInOrder_whenAiConnectionOpens() {
        // GIVEN
        connect();
        authenticateAs(Authority.TENANT_ADMIN);
        Sinks.One<DictationConnection> opening = Sinks.one();
        given(aiService.openDictation(any(), any(), any())).willReturn(opening.asMono());
        send(auth());
        send(new TextMessage("{\"type\":\"start\"}"));
        send(new BinaryMessage(new byte[]{7, 8}));

        // WHEN
        opening.tryEmitValue(connection);

        // THEN
        InOrder order = inOrder(connection);
        order.verify(connection).sendText("{\"type\":\"start\"}");
        order.verify(connection).sendAudio(ByteBuffer.wrap(new byte[]{7, 8}));
        assertThat(closed).isEmpty();
    }

    @Test
    void shouldFailUnavailable_whenQueueOverflowsBeforeAiConnectionOpens() {
        // GIVEN
        connect();
        authenticateAs(Authority.TENANT_ADMIN);
        given(aiService.openDictation(any(), any(), any())).willReturn(Sinks.<DictationConnection>one().asMono());
        send(auth());
        for (int i = 0; i < 100; i++) {
            send(new BinaryMessage(new byte[]{1}));
        }

        // WHEN
        send(new BinaryMessage(new byte[]{1}));

        // THEN
        assertThat(sent).containsExactly(error("UNAVAILABLE", "The AI service did not answer in time"));
        assertThat(closed).containsExactly(CloseStatus.POLICY_VIOLATION);
    }

    @Test
    void shouldFailUnavailable_whenAiConnectionCannotOpen() {
        // GIVEN
        connect();
        authenticateAs(Authority.TENANT_ADMIN);
        given(aiService.openDictation(any(), any(), any())).willReturn(Mono.error(new IllegalStateException("refused")));

        // WHEN
        send(auth());

        // THEN
        assertThat(sent).containsExactly(error("UNAVAILABLE", "The AI service is not available"));
        assertThat(closed).containsExactly(CloseStatus.POLICY_VIOLATION);
    }

    @Test
    void shouldRelayAiEventsToBrowser() {
        // GIVEN
        connect();
        DictationListener listener = open();

        // WHEN
        listener.onText("{\"type\":\"final\",\"text\":\"hello\"}");

        // THEN
        assertThat(sent).containsExactly("{\"type\":\"final\",\"text\":\"hello\"}");
    }

    @Test
    void shouldCloseAiConnection_whenBrowserCloses() throws Exception {
        // GIVEN
        connect();
        open();

        // WHEN
        handler.afterConnectionClosed(session, CloseStatus.GOING_AWAY);
        send(new BinaryMessage(new byte[]{1}));

        // THEN
        then(connection).should().close(CloseStatus.NORMAL.getCode(), "");
        then(connection).should(never()).sendAudio(any());
    }

    @Test
    void shouldCloseBrowserNormally_whenAiConnectionCloses() {
        // GIVEN
        connect();
        DictationListener listener = open();

        // WHEN
        listener.onClose(CloseStatus.NORMAL.getCode(), "");
        listener.onClose(CloseStatus.NORMAL.getCode(), "");

        // THEN
        assertThat(closed).containsExactly(CloseStatus.NORMAL);
    }

    @Test
    void shouldCloseLateAiConnection_whenBrowserClosedWhileOpening() throws Exception {
        // GIVEN
        connect();
        authenticateAs(Authority.TENANT_ADMIN);
        Sinks.One<DictationConnection> opening = Sinks.one();
        given(aiService.openDictation(any(), any(), any())).willReturn(opening.asMono());
        send(auth());
        handler.afterConnectionClosed(session, CloseStatus.GOING_AWAY);

        // WHEN
        opening.tryEmitValue(connection);

        // THEN
        then(connection).should().close(CloseStatus.NORMAL.getCode(), "");
        then(connection).should(never()).sendText(anyString());
    }

    @Test
    void shouldFailBadRequest_whenNoStartArrivesInTime() {
        // GIVEN
        connect();
        open();
        Runnable startTimeout = scheduled(AUTH_TIMEOUT_MS, 2);

        // WHEN
        startTimeout.run();

        // THEN
        assertThat(sent).containsExactly(error("BAD_REQUEST", "Dictation did not start in time"));
        assertThat(closed).containsExactly(CloseStatus.POLICY_VIOLATION);
        then(connection).should().close(CloseStatus.NORMAL.getCode(), "");
    }

    @Test
    void shouldIgnoreStartTimeout_whenDictationStarted() {
        // GIVEN
        connect();
        open();
        send(new TextMessage(START));
        Runnable startTimeout = scheduled(AUTH_TIMEOUT_MS, 2);

        // WHEN
        startTimeout.run();

        // THEN
        assertThat(sent).isEmpty();
        assertThat(closed).isEmpty();
    }

    @Test
    void shouldFailBusy_whenUserAlreadyHoldsTheMostDictations() throws Exception {
        // GIVEN
        SecurityUser user = authenticateAs(Authority.TENANT_ADMIN);
        given(aiService.openDictation(any(), any(), any())).willReturn(Mono.just(connection));
        for (int i = 0; i < AiDictationWebSocketHandler.MAX_SESSIONS_PER_USER; i++) {
            WebSocketSession other = otherSession(new ArrayList<>());
            handler.afterConnectionEstablished(other);
            handler.handleMessage(other, auth());
        }
        connect();

        // WHEN
        send(auth());

        // THEN
        assertThat(sent).containsExactly(error("BUSY", "Another dictation is running"));
        assertThat(closed).containsExactly(CloseStatus.POLICY_VIOLATION);
        then(aiService).should(times(AiDictationWebSocketHandler.MAX_SESSIONS_PER_USER)).openDictation(eq(user), any(), any());
    }

    @Test
    void shouldFreeTheSlot_whenADictationCloses() throws Exception {
        // GIVEN
        authenticateAs(Authority.TENANT_ADMIN);
        given(aiService.openDictation(any(), any(), any())).willReturn(Mono.just(connection));
        List<WebSocketSession> others = new ArrayList<>();
        for (int i = 0; i < AiDictationWebSocketHandler.MAX_SESSIONS_PER_USER; i++) {
            WebSocketSession other = otherSession(new ArrayList<>());
            handler.afterConnectionEstablished(other);
            handler.handleMessage(other, auth());
            others.add(other);
        }
        handler.afterConnectionClosed(others.get(0), CloseStatus.NORMAL);
        connect();

        // WHEN
        send(auth());

        // THEN
        assertThat(sent).isEmpty();
        assertThat(closed).isEmpty();
    }

    @Test
    void shouldCancelAndCountTheEndedDictation_whenBrowserClosesWhileDictating() throws Exception {
        // GIVEN
        connect();
        DictationListener listener = open();
        send(new TextMessage(START));
        send(new BinaryMessage(new byte[]{1, 2}));

        // WHEN
        handler.afterConnectionClosed(session, CloseStatus.GOING_AWAY);

        // THEN
        then(connection).should().sendText(CANCEL);
        then(connection).should(never()).close(anyInt(), anyString());
        listener.onText(ENDED);
        then(connection).should().close(CloseStatus.NORMAL.getCode(), "");
        assertThat(sent).isEmpty();
    }

    @Test
    void shouldNotCancelTwice_whenBrowserCancelledBeforeClosing() throws Exception {
        // GIVEN
        connect();
        DictationListener listener = open();
        send(new TextMessage(START));
        send(new TextMessage(CANCEL));

        // WHEN
        handler.afterConnectionClosed(session, CloseStatus.NORMAL);
        listener.onText(ENDED);

        // THEN
        then(connection).should(times(1)).sendText(CANCEL);
        then(connection).should().close(CloseStatus.NORMAL.getCode(), "");
    }

    @Test
    void shouldCloseAiConnection_whenEndedNeverArrivesAfterBrowserClosed() throws Exception {
        // GIVEN
        connect();
        open();
        send(new TextMessage(START));
        handler.afterConnectionClosed(session, CloseStatus.GOING_AWAY);
        Runnable drain = scheduled(AiDictationWebSocketHandler.DRAIN_MS, 1);

        // WHEN
        drain.run();

        // THEN
        then(connection).should().close(CloseStatus.NORMAL.getCode(), "");
    }

    private Runnable scheduled(long delayMs, int count) {
        ArgumentCaptor<Runnable> tasks = ArgumentCaptor.forClass(Runnable.class);
        then(scheduler).should(times(count)).schedule(tasks.capture(), eq(delayMs), eq(TimeUnit.MILLISECONDS));
        return tasks.getAllValues().get(count - 1);
    }

    private WebSocketSession otherSession(List<String> events) throws Exception {
        WebSocketSession other = mock(WebSocketSession.class);
        Map<String, Object> otherAttributes = new HashMap<>();
        given(other.getId()).willReturn(UUID.randomUUID().toString());
        given(other.getAttributes()).willReturn(otherAttributes);
        given(other.getHandshakeHeaders()).willReturn(new HttpHeaders());
        given(other.isOpen()).willReturn(true);
        willAnswer(invocation -> events.add(((TextMessage) invocation.getArgument(0)).getPayload()))
                .given(other).sendMessage(any(TextMessage.class));
        return other;
    }

    private Runnable connect() {
        handler.afterConnectionEstablished(session);
        ArgumentCaptor<Runnable> timeout = ArgumentCaptor.forClass(Runnable.class);
        then(scheduler).should(atLeastOnce()).schedule(timeout.capture(), eq(AUTH_TIMEOUT_MS), eq(TimeUnit.MILLISECONDS));
        return timeout.getValue();
    }

    private DictationListener open() {
        authenticateAs(Authority.TENANT_ADMIN);
        given(aiService.openDictation(any(), any(), any())).willReturn(Mono.just(connection));
        send(auth());
        ArgumentCaptor<DictationListener> listener = ArgumentCaptor.forClass(DictationListener.class);
        then(aiService).should().openDictation(any(), any(), listener.capture());
        return listener.getValue();
    }

    private SecurityUser authenticateAs(Authority authority) {
        SecurityUser user = new SecurityUser();
        user.setId(new UserId(UUID.randomUUID()));
        user.setTenantId(TenantId.fromUUID(UUID.randomUUID()));
        user.setCustomerId(new CustomerId(UUID.randomUUID()));
        user.setAuthority(authority);
        given(authenticationProvider.authenticate(TOKEN)).willReturn(user);
        return user;
    }

    private void send(WebSocketMessage<?> message) {
        handler.handleMessage(session, message);
    }

    private static TextMessage auth() {
        return new TextMessage("{\"type\":\"auth\",\"token\":\"" + TOKEN + "\"}");
    }

    private static String error(String code, String message) {
        return JacksonUtil.toString(JacksonUtil.newObjectNode().put("type", "error").put("code", code).put("message", message));
    }

}
