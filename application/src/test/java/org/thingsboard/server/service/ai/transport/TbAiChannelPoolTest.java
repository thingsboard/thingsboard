// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.ai.transport;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.thingsboard.ai.common.channel.ChannelFrame;
import org.thingsboard.ai.common.channel.ChannelProtocol;
import org.thingsboard.ai.common.client.TbAiHeaders;
import org.thingsboard.ai.common.client.TbAiTokenFactory;
import org.thingsboard.ai.common.data.usage.RateLimitScope;
import org.thingsboard.ai.common.data.usage.RateLimitedApi;
import org.thingsboard.ai.common.data.user.ProfileConfig;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.id.UserId;
import org.thingsboard.server.service.security.model.SecurityUser;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

class TbAiChannelPoolTest {

    static final String TB_VERSION = "4.4.0";
    static final TbAiTokenFactory TOKEN_FACTORY = new TbAiTokenFactory("test", Base64.getEncoder()
            .encodeToString("tb-ai-channel-pool-test-signing-key-".repeat(2).getBytes(StandardCharsets.UTF_8)), Duration.ofMinutes(60));

    AtomicLong now = new AtomicLong(1_000_000_000L);
    FakeTbAiServer server = FakeTbAiServer.start((connection, frame) -> {});
    TbAiChannelPool pool;

    @AfterEach
    void tearDown() {
        if (pool != null) {
            pool.shutdown();
        }
        server.close();
    }

    @Test
    void shouldShareOneHandshake_whenUserMakesConcurrentFirstCalls() {
        // GIVEN
        pool = pool(10);
        TbAiTurnContext context = context(user(), "https://tb.example.com");

        // WHEN
        CompletableFuture<TbAiPooledConnection> first = pool.acquire(context, false);
        CompletableFuture<TbAiPooledConnection> second = pool.acquire(context, false);

        // THEN
        assertThat(join(first)).isSameAs(join(second));
        assertThat(server.connections.get()).isEqualTo(1);
        assertThat(pool.pooledConnections()).isEqualTo(1);
    }

    @Test
    void shouldSendTbVersionAndAcceptLanguage_whenOpeningChannel() {
        // GIVEN
        pool = pool(10);
        TbAiTurnContext context = new TbAiTurnContext(user(), null, "de-DE", () -> "token", "https://tb.example.com");

        // WHEN
        join(pool.acquire(context, false));

        // THEN
        assertThat(server.handshakeHeaders).singleElement().satisfies(headers -> {
            assertThat(headers.get(TbAiHeaders.TB_VERSION)).isEqualTo(TB_VERSION);
            assertThat(headers.get(HttpHeaders.ACCEPT_LANGUAGE)).isEqualTo("de-DE");
        });
    }

    @Test
    void shouldSendTbVersionWithoutAcceptLanguage_whenContextHasNoLanguage() {
        // GIVEN
        pool = pool(10);

        // WHEN
        join(pool.acquire(context(user(), "https://tb.example.com"), false));

        // THEN
        assertThat(server.handshakeHeaders).singleElement().satisfies(headers -> {
            assertThat(headers.get(TbAiHeaders.TB_VERSION)).isEqualTo(TB_VERSION);
            assertThat(headers.contains(HttpHeaders.ACCEPT_LANGUAGE)).isFalse();
        });
    }

    @Test
    void shouldReuseChannel_whenSameUserCallsAgain() {
        // GIVEN
        pool = pool(10);
        TbAiTurnContext context = context(user(), "https://tb.example.com");
        TbAiPooledConnection connection = join(pool.acquire(context, false));
        connection.unreserve(now.get());

        // WHEN
        TbAiPooledConnection again = join(pool.acquire(context, false));

        // THEN
        assertThat(again).isSameAs(connection);
        assertThat(server.connections.get()).isEqualTo(1);
    }

    @Test
    void shouldShareChannel_whenUserComesThroughDifferentOrigins() {
        // GIVEN
        pool = pool(10);
        SecurityUser user = user();
        TbAiPooledConnection mainOrigin = join(pool.acquire(context(user, "https://tb.example.com"), false));

        // WHEN
        TbAiPooledConnection otherOrigin = join(pool.acquire(context(user, "https://other.example.com"), false));
        TbAiPooledConnection otherUser = join(pool.acquire(context(user(), "https://tb.example.com"), false));

        // THEN
        assertThat(otherOrigin).isSameAs(mainOrigin);
        assertThat(otherUser).isNotSameAs(mainOrigin);
        assertThat(server.connections.get()).isEqualTo(2);
    }

    @Test
    void shouldOpenNoChannel_whenPoolIsShutDown() {
        // GIVEN
        pool = pool(10);
        pool.shutdown();

        // WHEN-THEN
        assertThatThrownBy(() -> join(pool.acquire(context(user(), "https://tb.example.com"), false)))
                .hasCauseInstanceOf(TbAiChannelUnavailableException.class)
                .hasMessageEndingWith("Server is shutting down");
        assertThat(server.connections.get()).isZero();
    }

    @Test
    void shouldCloseChannel_whenIdleLongerThanTimeout() {
        // GIVEN
        pool = pool(10);
        TbAiPooledConnection connection = join(pool.acquire(context(user(), "https://tb.example.com"), false));
        connection.unreserve(now.get());

        // WHEN
        now.addAndGet(Duration.ofSeconds(30).toNanos());
        pool.sweep();
        int openAfterHalfTimeout = server.openConnections.get();
        now.addAndGet(Duration.ofSeconds(31).toNanos());
        pool.sweep();

        // THEN
        assertThat(openAfterHalfTimeout).isEqualTo(1);
        await().atMost(5, TimeUnit.SECONDS).until(() -> server.openConnections.get() == 0);
        await().atMost(5, TimeUnit.SECONDS).until(() -> pool.pooledConnections() == 0);
    }

    @Test
    void shouldRetireBusyChannel_whenOlderThanMaxAge() {
        // GIVEN
        pool = pool(10);
        TbAiTurnContext context = context(user(), "https://tb.example.com");
        TbAiPooledConnection busy = join(pool.acquire(context, false));

        // WHEN
        now.addAndGet(Duration.ofMinutes(11).toNanos());
        pool.sweep();
        TbAiPooledConnection next = join(pool.acquire(context, false));
        busy.unreserve(now.get());

        // THEN
        assertThat(next).isNotSameAs(busy);
        await().atMost(5, TimeUnit.SECONDS).until(() -> server.openConnections.get() == 1);
    }

    @Test
    void shouldEvictIdleChannel_whenPoolIsFull() {
        // GIVEN
        pool = pool(1);
        TbAiPooledConnection idle = join(pool.acquire(context(user(), "https://tb.example.com"), false));
        idle.unreserve(now.get());

        // WHEN
        TbAiPooledConnection next = join(pool.acquire(context(user(), "https://tb.example.com"), false));

        // THEN
        assertThat(next.isPooled()).isTrue();
        await().atMost(5, TimeUnit.SECONDS).until(() -> server.openConnections.get() == 1);
    }

    @Test
    void shouldUseTransientChannel_whenPoolIsFullOfBusyChannels() {
        // GIVEN
        pool = pool(1);
        join(pool.acquire(context(user(), "https://tb.example.com"), false));

        // WHEN
        TbAiPooledConnection overflow = join(pool.acquire(context(user(), "https://tb.example.com"), false));
        overflow.unreserve(now.get());

        // THEN
        assertThat(overflow.isPooled()).isFalse();
        assertThat(pool.pooledConnections()).isEqualTo(1);
        await().atMost(5, TimeUnit.SECONDS).until(() -> server.openConnections.get() == 1);
    }

    @Test
    void shouldUseTransientChannel_whenCallIsBackgroundWork() {
        // GIVEN
        pool = pool(10);
        TbAiTurnContext context = TbAiTurnContext.background(TenantId.fromUUID(UUID.randomUUID()), new UserId(UUID.randomUUID()),
                () -> "token", "https://tb.example.com");

        // WHEN
        TbAiPooledConnection connection = join(pool.acquire(context, false));
        connection.unreserve(now.get());

        // THEN
        assertThat(connection.isPooled()).isFalse();
        assertThat(pool.pooledConnections()).isZero();
        await().atMost(5, TimeUnit.SECONDS).until(() -> server.openConnections.get() == 0);
    }

    @Test
    void shouldFailWithRejection_whenTokenIsRefused() {
        // GIVEN
        server.close();
        server = FakeTbAiServer.rejecting(401);
        pool = pool(10);

        // WHEN-THEN
        assertThatThrownBy(() -> join(pool.acquire(context(user(), "https://tb.example.com"), false)))
                .hasCauseInstanceOf(TbAiChannelRejectedException.class);
        await().atMost(5, TimeUnit.SECONDS).until(() -> pool.pooledConnections() == 0);
    }

    @Test
    void shouldFailAsUnavailable_whenServerHasNoChannelEndpoint() {
        // GIVEN
        server.close();
        server = FakeTbAiServer.rejecting(404);
        pool = pool(10);

        // WHEN-THEN
        assertThatThrownBy(() -> join(pool.acquire(context(user(), "https://tb.example.com"), false)))
                .hasCauseInstanceOf(TbAiChannelUnavailableException.class);
        await().atMost(5, TimeUnit.SECONDS).until(() -> pool.pooledConnections() == 0);
    }

    @Test
    void shouldRetireIdleChannel_whenTheTokenCarriesOtherLimits() {
        // GIVEN
        pool = pool(10);
        SecurityUser user = user();
        AtomicReference<String> token = new AtomicReference<>(token("10:60", "198.51.100.10"));
        TbAiTurnContext context = context(user, token);
        TbAiPooledConnection before = join(pool.acquire(context, false));
        before.unreserve(now.get());

        // WHEN
        token.set(token("1:60", "198.51.100.10"));
        TbAiPooledConnection after = join(pool.acquire(context, false));

        // THEN
        assertThat(after).isNotSameAs(before);
        assertThat(server.connections.get()).isEqualTo(2);
        await().atMost(5, TimeUnit.SECONDS).until(() -> server.openConnections.get() == 1);
    }

    @Test
    void shouldFinishTheRunningCallOnAStaleChannel_thenCloseIt() {
        // GIVEN
        pool = pool(10);
        AtomicReference<String> token = new AtomicReference<>(token("10:60", "198.51.100.10"));
        TbAiTurnContext context = context(user(), token);
        TbAiPooledConnection busy = join(pool.acquire(context, false));

        // WHEN
        token.set(token("1:60", "198.51.100.10"));
        TbAiPooledConnection next = join(pool.acquire(context, false));
        int openWhileBusy = server.openConnections.get();
        busy.unreserve(now.get());

        // THEN
        assertThat(next).isNotSameAs(busy);
        assertThat(openWhileBusy).isEqualTo(2);
        await().atMost(5, TimeUnit.SECONDS).until(() -> server.openConnections.get() == 1);
    }

    @Test
    void shouldKeepChannel_whenOnlyTheClientAddressChanged() {
        // GIVEN
        pool = pool(10);
        AtomicReference<String> token = new AtomicReference<>(token("10:60", "198.51.100.10"));
        TbAiTurnContext context = context(user(), token);
        TbAiPooledConnection desktop = join(pool.acquire(context, false));
        desktop.unreserve(now.get());

        // WHEN
        token.set(token("10:60", "203.0.113.20"));
        TbAiPooledConnection mobile = join(pool.acquire(context, false));
        mobile.unreserve(now.get());
        token.set(token("10:60", "198.51.100.10"));
        TbAiPooledConnection desktopAgain = join(pool.acquire(context, false));

        // THEN
        assertThat(mobile).isSameAs(desktop);
        assertThat(desktopAgain).isSameAs(desktop);
        assertThat(server.connections.get()).isEqualTo(1);
    }

    @Test
    void shouldDropChannelAndEndItsTurns_whenTbAiSendsNothingForTheSilenceTimeout() {
        // GIVEN
        pool = silentPool();
        TbAiPooledConnection connection = join(pool.acquire(context(user(), "https://tb.example.com"), false));
        RecordingExchange turn = new RecordingExchange(true);
        connection.start(turn, ChannelFrame.request(ChannelProtocol.CHAT_SEND, null));

        // WHEN
        now.addAndGet(Duration.ofSeconds(36).toNanos());
        pool.sweep();

        // THEN
        assertThat(turn.closes).containsExactly(ChannelProtocol.CLOSE_SESSION_NOT_RELIABLE);
        assertThat(pool.pooledConnections()).isZero();
        assertThat(connection.tryReserve(now.get())).isFalse();
    }

    @Test
    void shouldKeepChannel_whenAFrameArrivedWithinTheSilenceTimeout() {
        // GIVEN
        pool = silentPool();
        TbAiPooledConnection connection = join(pool.acquire(context(user(), "https://tb.example.com"), false));
        RecordingExchange turn = new RecordingExchange(true);
        ChannelFrame start = ChannelFrame.request(ChannelProtocol.CHAT_SEND, null);
        connection.start(turn, start);
        now.addAndGet(Duration.ofSeconds(20).toNanos());
        connection.onFrame(connection.session(), new ChannelFrame(ChannelProtocol.CHAT_EVENT, null, null, null, start.id()));

        // WHEN
        now.addAndGet(Duration.ofSeconds(20).toNanos());
        pool.sweep();

        // THEN
        assertThat(turn.closes).isEmpty();
        assertThat(pool.pooledConnections()).isEqualTo(1);
    }

    @Test
    void shouldKeepSilentChannel_whenTheSilenceCheckIsOff() {
        // GIVEN
        pool = pool(10);
        TbAiPooledConnection connection = join(pool.acquire(context(user(), "https://tb.example.com"), false));
        RecordingExchange turn = new RecordingExchange(true);
        connection.start(turn, ChannelFrame.request(ChannelProtocol.CHAT_SEND, null));

        // WHEN
        now.addAndGet(Duration.ofMinutes(9).toNanos());
        pool.sweep();

        // THEN
        assertThat(turn.closes).isEmpty();
        assertThat(pool.pooledConnections()).isEqualTo(1);
    }

    @Test
    void shouldKeepChannel_whenOnlyOperationsWithoutHeartbeatsRunOnIt() {
        // GIVEN
        pool = silentPool();
        TbAiPooledConnection connection = join(pool.acquire(context(user(), "https://tb.example.com"), false));
        RecordingExchange operation = new RecordingExchange(false);
        connection.start(operation, ChannelFrame.request(ChannelProtocol.USAGE_GET, null));

        // WHEN
        now.addAndGet(Duration.ofSeconds(60).toNanos());
        pool.sweep();

        // THEN
        assertThat(operation.closes).isEmpty();
        assertThat(pool.pooledConnections()).isEqualTo(1);
    }

    @Test
    void shouldNotCountTheIdleTimeBeforeATurn_whenTheTurnStartsOnAQuietChannel() {
        // GIVEN
        pool = silentPool();
        TbAiPooledConnection connection = join(pool.acquire(context(user(), "https://tb.example.com"), false));
        now.addAndGet(Duration.ofSeconds(50).toNanos());
        RecordingExchange turn = new RecordingExchange(true);
        connection.start(turn, ChannelFrame.request(ChannelProtocol.CHAT_SEND, null));

        // WHEN
        now.addAndGet(Duration.ofSeconds(10).toNanos());
        pool.sweep();

        // THEN
        assertThat(turn.closes).isEmpty();
    }

    TbAiChannelPool pool(int maxConnections) {
        return new TbAiChannelPool(server.client(), TB_VERSION, maxConnections, 20, Duration.ofSeconds(60), Duration.ofMinutes(10), now::get, false);
    }

    TbAiChannelPool silentPool() {
        return new TbAiChannelPool(server.client(), TB_VERSION, 10, 20, Duration.ofSeconds(60), Duration.ofMinutes(10), Duration.ofSeconds(35), now::get, false);
    }

    static final class RecordingExchange implements TbAiChannelExchange {

        final List<Integer> closes = new CopyOnWriteArrayList<>();
        private final boolean heartbeats;

        RecordingExchange(boolean heartbeats) {
            this.heartbeats = heartbeats;
        }

        @Override
        public void onFrame(TbAiPooledConnection connection, ChannelFrame frame) {
        }

        @Override
        public void onClose(int code, String reason) {
            closes.add(code);
        }

        @Override
        public boolean expectsHeartbeats() {
            return heartbeats;
        }

    }

    static TbAiPooledConnection join(CompletableFuture<TbAiPooledConnection> future) {
        return future.orTimeout(10, TimeUnit.SECONDS).join();
    }

    static SecurityUser user() {
        SecurityUser user = mock(SecurityUser.class);
        given(user.getTenantId()).willReturn(TenantId.fromUUID(UUID.randomUUID()));
        given(user.getId()).willReturn(new UserId(UUID.randomUUID()));
        return user;
    }

    static TbAiTurnContext context(SecurityUser user, String origin) {
        return new TbAiTurnContext(user, null, null, () -> "token", origin);
    }

    static TbAiTurnContext context(SecurityUser user, AtomicReference<String> token) {
        return new TbAiTurnContext(user, null, null, token::get, "https://tb.example.com");
    }

    static String token(String chatRequestsLimit, String clientAddress) {
        ProfileConfig profileConfig = new ProfileConfig();
        profileConfig.setRateLimits(Map.of(RateLimitedApi.AI_CHAT_REQUESTS, Map.of(RateLimitScope.TENANT, chatRequestsLimit)));
        return TOKEN_FACTORY.createToken(UUID.randomUUID().toString(), profileConfig, Map.of("clientAddress", clientAddress));
    }

}
