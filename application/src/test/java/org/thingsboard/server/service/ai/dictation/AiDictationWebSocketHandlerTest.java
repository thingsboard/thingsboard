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

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AiDictationWebSocketHandlerTest {

    static final String TOKEN = "jwt";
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
        handler = new AiDictationWebSocketHandler(aiService, authenticationProvider, accessControlService, scheduler, AUTH_TIMEOUT_MS, 5000);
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

    private Runnable connect() {
        handler.afterConnectionEstablished(session);
        ArgumentCaptor<Runnable> timeout = ArgumentCaptor.forClass(Runnable.class);
        then(scheduler).should().schedule(timeout.capture(), eq(AUTH_TIMEOUT_MS), eq(TimeUnit.MILLISECONDS));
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
