// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.ai.dictation;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.web.socket.BinaryMessage;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.AbstractWebSocketHandler;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.thingsboard.ai.common.dictation.DictationConnection;
import org.thingsboard.ai.common.dictation.DictationListener;
import org.thingsboard.ai.common.dictation.DictationProtocol;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.permission.Operation;
import org.thingsboard.server.common.data.permission.Resource;
import org.thingsboard.server.common.data.security.Authority;
import org.thingsboard.server.exception.AiCreditsExceededException;
import org.thingsboard.server.service.ai.TbAiService;
import org.thingsboard.server.service.security.auth.jwt.JwtAuthenticationProvider;
import org.thingsboard.server.service.security.model.SecurityUser;
import org.thingsboard.server.service.security.permission.AccessControlService;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.Queue;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Bridges one browser dictation to one dictation connection on the AI service. The browser authenticates with its
 * first message ({"type":"auth","token":...}); every later message, JSON text or PCM audio, goes to the AI service
 * as it is, and every event of the AI service comes back to the browser as it is, so the speech-to-text model is
 * known only to the AI service.
 */
@Slf4j
@RequiredArgsConstructor
class AiDictationWebSocketHandler extends AbstractWebSocketHandler {

    static final String PATH = "/api/ws/ai/dictation";

    private static final String STATE = AiDictationWebSocketHandler.class.getName();
    private static final long AUTH_TIMEOUT_MS = 10_000;
    private static final int SEND_TIME_LIMIT_MS = 10_000;
    private static final int SEND_BUFFER_BYTES = 256 * 1024;
    private static final int MAX_PENDING_MESSAGES = 100;

    private final TbAiService aiService;
    private final JwtAuthenticationProvider authenticationProvider;
    private final AccessControlService accessControlService;

    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("ai-dictation-auth").daemon().factory());

    @Override
    public void afterConnectionEstablished(WebSocketSession rawSession) {
        var browser = new ConcurrentWebSocketSessionDecorator(rawSession, SEND_TIME_LIMIT_MS, SEND_BUFFER_BYTES);
        var state = new Bridge(browser, rawSession.getHandshakeHeaders().getFirst(HttpHeaders.ACCEPT_LANGUAGE));
        rawSession.getAttributes().put(STATE, state);
        timer.schedule(state::authTimeout, AUTH_TIMEOUT_MS, TimeUnit.MILLISECONDS);
    }

    @Override
    protected void handleTextMessage(WebSocketSession rawSession, TextMessage message) {
        Bridge bridge = bridge(rawSession);
        if (bridge != null) {
            bridge.fromBrowser(message);
        }
    }

    @Override
    protected void handleBinaryMessage(WebSocketSession rawSession, BinaryMessage message) {
        Bridge bridge = bridge(rawSession);
        if (bridge != null) {
            bridge.fromBrowser(message);
        }
    }

    @Override
    public void handleTransportError(WebSocketSession rawSession, Throwable exception) {
        log.debug("[{}] Dictation transport error: {}", rawSession.getId(), exception.getMessage());
    }

    @Override
    public void afterConnectionClosed(WebSocketSession rawSession, CloseStatus status) {
        Bridge bridge = bridge(rawSession);
        if (bridge != null) {
            bridge.browserClosed();
        }
    }

    void destroy() {
        timer.shutdownNow();
    }

    private static Bridge bridge(WebSocketSession rawSession) {
        return (Bridge) rawSession.getAttributes().get(STATE);
    }

    private final class Bridge implements DictationListener {

        private final WebSocketSession browser;
        private final String acceptLanguage;
        private final Queue<WebSocketMessage<?>> pending = new ArrayDeque<>();
        private SecurityUser user;
        private DictationConnection ai;
        private boolean closed;

        Bridge(WebSocketSession browser, String acceptLanguage) {
            this.browser = browser;
            this.acceptLanguage = acceptLanguage;
        }

        synchronized void fromBrowser(WebSocketMessage<?> message) {
            if (closed) {
                return;
            }
            if (user == null) {
                authenticate(message);
                return;
            }
            if (ai == null) {
                if (pending.size() >= MAX_PENDING_MESSAGES) {
                    fail("UNAVAILABLE", "The AI service did not answer in time");
                    return;
                }
                pending.add(message);
                return;
            }
            forward(message);
        }

        private void authenticate(WebSocketMessage<?> message) {
            JsonNode auth = message instanceof TextMessage text ? JacksonUtil.toJsonNode(text.getPayload()) : null;
            if (auth == null || !"auth".equals(auth.path(DictationProtocol.TYPE).asText()) || !auth.path("token").isTextual()) {
                fail("UNAUTHORIZED", "Authentication required");
                return;
            }
            try {
                SecurityUser authenticated = authenticationProvider.authenticate(auth.get("token").asText());
                if (authenticated.getAuthority() != Authority.TENANT_ADMIN) {
                    fail("FORBIDDEN", "Dictation is not available for this user");
                    return;
                }
                accessControlService.checkPermission(authenticated, Resource.AI, Operation.WRITE);
                user = authenticated;
            } catch (Exception e) {
                fail("UNAUTHORIZED", "Authentication failed");
                return;
            }
            try {
                aiService.openDictation(user, acceptLanguage, this).subscribe(this::opened, this::openFailed);
            } catch (AiCreditsExceededException e) {
                fail(DictationProtocol.NO_CREDITS, "No AI credits left");
            } catch (RuntimeException e) {
                fail("UNAVAILABLE", e.getMessage());
            }
        }

        private synchronized void opened(DictationConnection connection) {
            if (closed) {
                connection.close(CloseStatus.NORMAL.getCode(), "");
                return;
            }
            ai = connection;
            while (!pending.isEmpty()) {
                forward(pending.poll());
            }
        }

        private void openFailed(Throwable error) {
            log.debug("[{}][{}] Dictation could not reach the AI service: {}", user.getTenantId(), user.getId(), error.getMessage());
            synchronized (this) {
                fail("UNAVAILABLE", "The AI service is not available");
            }
        }

        private void forward(WebSocketMessage<?> message) {
            if (message instanceof TextMessage text) {
                ai.sendText(text.getPayload());
            } else if (message instanceof BinaryMessage binary) {
                ByteBuffer payload = binary.getPayload();
                ai.sendAudio(payload.duplicate());
            }
        }

        @Override
        public void onText(String text) {
            try {
                browser.sendMessage(new TextMessage(text));
            } catch (IOException | RuntimeException e) {
                log.debug("[{}] Dictation event not delivered: {}", browser.getId(), e.getMessage());
            }
        }

        @Override
        public void onClose(int code, String reason) {
            synchronized (this) {
                if (closed) {
                    return;
                }
                closed = true;
            }
            closeBrowser(CloseStatus.NORMAL);
        }

        synchronized void browserClosed() {
            closed = true;
            pending.clear();
            if (ai != null) {
                ai.close(CloseStatus.NORMAL.getCode(), "");
            }
        }

        synchronized void authTimeout() {
            if (user == null && !closed) {
                fail("UNAUTHORIZED", "Authentication required");
            }
        }

        private void fail(String code, String message) {
            onText(JacksonUtil.toString(JacksonUtil.newObjectNode()
                    .put(DictationProtocol.TYPE, DictationProtocol.ERROR).put("code", code).put("message", message)));
            closed = true;
            pending.clear();
            if (ai != null) {
                ai.close(CloseStatus.NORMAL.getCode(), "");
            }
            closeBrowser(CloseStatus.POLICY_VIOLATION);
        }

        private void closeBrowser(CloseStatus status) {
            try {
                browser.close(status);
            } catch (IOException e) {
                log.debug("[{}] Dictation close failed: {}", browser.getId(), e.getMessage());
            }
        }

    }

}
