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
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.thingsboard.ai.common.dictation.DictationCommand;
import org.thingsboard.ai.common.dictation.DictationConnection;
import org.thingsboard.ai.common.dictation.DictationErrorCode;
import org.thingsboard.ai.common.dictation.DictationEvent;
import org.thingsboard.ai.common.dictation.DictationListener;
import org.thingsboard.ai.common.dictation.DictationProtocol;
import org.thingsboard.common.util.JacksonUtil;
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
import reactor.core.scheduler.Scheduler;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Bridges one browser dictation to one dictation connection on the AI service. The browser authenticates with its
 * first message ({"type":"auth","token":...}) and must send {"type":"start"} soon after; every later message, JSON
 * text or PCM audio, goes to the AI service as it is, and every event of the AI service comes back to the browser as
 * it is, so the speech-to-text model is known only to the AI service. When the browser goes away after a start, the
 * AI connection stays open until the AI service reports the ended dictation, so its AI credits are still counted.
 */
@Slf4j
@RequiredArgsConstructor
class AiDictationWebSocketHandler implements WebSocketHandler {

    static final String PATH = "/api/ws/ai/dictation";
    static final int MAX_SESSIONS_PER_USER = 2;
    static final long DRAIN_MS = 5_000;

    private static final String STATE = AiDictationWebSocketHandler.class.getName();
    private static final int SEND_BUFFER_BYTES = 256 * 1024;
    private static final int MAX_PENDING_MESSAGES = 100;
    private static final String CANCEL = JacksonUtil.toString(JacksonUtil.newObjectNode().put(DictationProtocol.TYPE, DictationProtocol.CANCEL));

    private final TbAiService aiService;
    private final JwtAuthenticationProvider authenticationProvider;
    private final AccessControlService accessControlService;
    private final SchedulerComponent scheduler;
    private final Scheduler openScheduler;
    private final long authTimeoutMs;
    private final int sendTimeoutMs;

    private final ConcurrentMap<UserId, AtomicInteger> sessionsByUser = new ConcurrentHashMap<>();

    @Override
    public void afterConnectionEstablished(WebSocketSession rawSession) {
        var browser = new ConcurrentWebSocketSessionDecorator(rawSession, sendTimeoutMs, SEND_BUFFER_BYTES);
        var state = new Bridge(browser, rawSession.getHandshakeHeaders().getFirst(HttpHeaders.ACCEPT_LANGUAGE));
        rawSession.getAttributes().put(STATE, state);
        scheduler.schedule(state::authTimeout, authTimeoutMs, TimeUnit.MILLISECONDS);
    }

    @Override
    public void handleMessage(WebSocketSession rawSession, WebSocketMessage<?> message) {
        Bridge bridge = bridge(rawSession);
        if (bridge != null && (message instanceof TextMessage || message instanceof BinaryMessage)) {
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

    @Override
    public boolean supportsPartialMessages() {
        return false;
    }

    private static Bridge bridge(WebSocketSession rawSession) {
        return (Bridge) rawSession.getAttributes().get(STATE);
    }

    private boolean acquire(UserId userId) {
        AtomicInteger sessions = sessionsByUser.computeIfAbsent(userId, id -> new AtomicInteger());
        if (sessions.incrementAndGet() > MAX_SESSIONS_PER_USER) {
            release(userId);
            return false;
        }
        return true;
    }

    private void release(UserId userId) {
        sessionsByUser.computeIfPresent(userId, (id, sessions) -> sessions.decrementAndGet() <= 0 ? null : sessions);
    }

    private final class Bridge implements DictationListener {

        private final WebSocketSession browser;
        private final String acceptLanguage;
        private final Queue<WebSocketMessage<?>> pending = new ArrayDeque<>();
        private SecurityUser user;
        private boolean holdsSlot;
        private DictationConnection ai;
        private boolean closed;
        private boolean started;
        private boolean cancelled;
        private boolean ended;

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
            if (message instanceof TextMessage text) {
                DictationCommand command = parse(text.getPayload(), DictationCommand.class, new DictationCommand.Unknown());
                started |= command instanceof DictationCommand.Start;
                cancelled |= command instanceof DictationCommand.Cancel;
            }
            if (ai == null) {
                if (pending.size() >= MAX_PENDING_MESSAGES) {
                    fail(DictationErrorCode.UNAVAILABLE, "The AI service did not answer in time");
                    return;
                }
                pending.add(message);
                return;
            }
            forward(message);
        }

        private void authenticate(WebSocketMessage<?> message) {
            JsonNode auth = message instanceof TextMessage text ? parse(text.getPayload(), JsonNode.class, null) : null;
            if (auth == null || !"auth".equals(auth.path(DictationProtocol.TYPE).asText()) || !auth.path("token").isTextual()) {
                fail(DictationErrorCode.UNAUTHORIZED, "Authentication required");
                return;
            }
            SecurityUser authenticated;
            try {
                authenticated = authenticationProvider.authenticate(auth.get("token").asText());
                if (authenticated.getAuthority() != Authority.TENANT_ADMIN) {
                    fail(DictationErrorCode.FORBIDDEN, "Dictation is not available for this user");
                    return;
                }
                accessControlService.checkPermission(authenticated, Resource.AI, Operation.WRITE);
            } catch (Exception e) {
                fail(DictationErrorCode.UNAUTHORIZED, "Authentication failed");
                return;
            }
            if (!acquire(authenticated.getId())) {
                fail(DictationErrorCode.BUSY, "Another dictation is running");
                return;
            }
            user = authenticated;
            holdsSlot = true;
            scheduler.schedule(this::startTimeout, authTimeoutMs, TimeUnit.MILLISECONDS);
            Mono.defer(() -> aiService.openDictation(authenticated, acceptLanguage, this))
                    .subscribeOn(openScheduler)
                    .timeout(Duration.ofMillis(authTimeoutMs))
                    .subscribe(this::opened, this::openFailed);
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

        private synchronized void openFailed(Throwable error) {
            if (closed) {
                return;
            }
            if (error instanceof AiCreditsExceededException) {
                fail(DictationErrorCode.NO_CREDITS, "No AI credits left");
                return;
            }
            log.debug("[{}][{}] Dictation could not reach the AI service: {}", user.getTenantId(), user.getId(), error.getMessage());
            fail(DictationErrorCode.UNAVAILABLE, "The AI service is not available");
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
            if (parse(text, DictationEvent.class, new DictationEvent.Unknown()) instanceof DictationEvent.Ended) {
                synchronized (this) {
                    ended = true;
                    if (closed) {
                        if (ai != null) {
                            ai.close(CloseStatus.NORMAL.getCode(), "");
                        }
                        return;
                    }
                }
            }
            send(text);
        }

        @Override
        public void onClose(int code, String reason) {
            synchronized (this) {
                ended = true;
                releaseSlot();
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
            releaseSlot();
            if (ai == null) {
                return;
            }
            if (started && !ended) {
                if (!cancelled) {
                    ai.sendText(CANCEL);
                }
                scheduler.schedule(this::drainTimeout, DRAIN_MS, TimeUnit.MILLISECONDS);
                return;
            }
            ai.close(CloseStatus.NORMAL.getCode(), "");
        }

        synchronized void authTimeout() {
            if (user == null && !closed) {
                fail(DictationErrorCode.UNAUTHORIZED, "Authentication required");
            }
        }

        synchronized void startTimeout() {
            if (!started && !closed) {
                fail(DictationErrorCode.BAD_REQUEST, "Dictation did not start in time");
            }
        }

        synchronized void drainTimeout() {
            if (!ended && ai != null) {
                ai.close(CloseStatus.NORMAL.getCode(), "");
            }
        }

        private void releaseSlot() {
            if (holdsSlot) {
                holdsSlot = false;
                release(user.getId());
            }
        }

        private void fail(DictationErrorCode code, String message) {
            send(JacksonUtil.toString(new DictationEvent.Error(code, message)));
            closed = true;
            pending.clear();
            releaseSlot();
            if (ai != null) {
                ai.close(CloseStatus.NORMAL.getCode(), "");
            }
            closeBrowser(CloseStatus.POLICY_VIOLATION);
        }

        private void send(String text) {
            try {
                browser.sendMessage(new TextMessage(text));
            } catch (IOException | RuntimeException e) {
                log.debug("[{}] Dictation event not delivered: {}", browser.getId(), e.getMessage());
            }
        }

        private void closeBrowser(CloseStatus status) {
            try {
                browser.close(status);
            } catch (IOException e) {
                log.debug("[{}] Dictation close failed: {}", browser.getId(), e.getMessage());
            }
        }

        private static <T> T parse(String json, Class<T> type, T fallback) {
            try {
                T value = JacksonUtil.fromString(json, type);
                return value != null ? value : fallback;
            } catch (RuntimeException e) {
                return fallback;
            }
        }

    }

}
