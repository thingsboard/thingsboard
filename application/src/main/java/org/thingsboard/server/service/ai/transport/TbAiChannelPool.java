// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.ai.transport;

import com.auth0.jwt.JWT;
import com.auth0.jwt.exceptions.JWTDecodeException;
import io.netty.handler.codec.http.websocketx.WebSocketClientHandshakeException;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.exception.ExceptionUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.thingsboard.ai.common.channel.ChannelProtocol;
import org.thingsboard.ai.common.channel.TbAiChannelClient;
import org.thingsboard.ai.common.client.TbAiClaims;
import org.thingsboard.ai.common.client.TbAiClient;
import org.thingsboard.common.util.ThingsBoardThreadFactory;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.id.UserId;
import org.thingsboard.server.queue.util.TbCoreComponent;
import org.thingsboard.server.service.install.ProjectInfo;
import reactor.core.scheduler.Schedulers;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongSupplier;

/**
 * Channels to TB AI on this tb-core node, one per user in the common case: each call carries its own client origin.
 * <ul>
 * <li>Calls of one user share a channel; concurrent first calls share one handshake.</li>
 * <li>At most {@code maxConnections} pooled channels per node. When full, the least recently used idle channel is
 * closed; if none is idle the call gets a transient channel that closes after it, so a full pool never delays or
 * refuses a call.</li>
 * <li>One sweeper closes channels idle for {@code idleTimeout} and retires channels older than {@code maxAge}, which
 * bounds how long a revoked token or changed subscription keeps working on an open channel.</li>
 * <li>Background calls (housekeeper deletions) always use transient channels.</li>
 * <li>After {@link #shutdown} no channel opens, so a call refused by the shutdown is not retried on a new one.</li>
 * </ul>
 */
@Slf4j
@Component
@TbCoreComponent
class TbAiChannelPool {

    record PoolKey(TenantId tenantId, UserId userId) {}

    private static final Duration SWEEP_INTERVAL = Duration.ofSeconds(5);
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(15);
    private static final int MAX_ACQUIRE_ATTEMPTS = 3;

    private final TbAiChannelClient channelClient;
    private final String tbVersion;
    private final int maxConnections;
    private final int maxOperationsPerConnection;
    private final long idleTimeoutNanos;
    private final long maxAgeNanos;
    private final long silenceTimeoutNanos;
    private final LongSupplier nanoClock;
    private final ConcurrentMap<PoolKey, Group> groups = new ConcurrentHashMap<>();
    private final AtomicInteger pooledConnections = new AtomicInteger();
    private final ScheduledExecutorService sweeper;
    private volatile boolean shutdown;

    @Autowired
    TbAiChannelPool(TbAiChannelClient channelClient,
                    ProjectInfo projectInfo,
                    @Value("${ai.channel.pool.max_connections:2000}") int maxConnections,
                    @Value("${ai.channel.pool.max_operations_per_connection:20}") int maxOperationsPerConnection,
                    @Value("${ai.channel.pool.idle_timeout_seconds:60}") long idleTimeoutSeconds,
                    @Value("${ai.channel.pool.max_age_minutes:10}") long maxAgeMinutes,
                    @Value("${ai.channel.pool.silence_timeout_seconds:60}") long silenceTimeoutSeconds) {
        this(channelClient, projectInfo.getProjectVersion(), maxConnections, maxOperationsPerConnection,
                Duration.ofSeconds(idleTimeoutSeconds), Duration.ofMinutes(maxAgeMinutes), Duration.ofSeconds(silenceTimeoutSeconds), System::nanoTime, true);
    }

    TbAiChannelPool(TbAiChannelClient channelClient, String tbVersion, int maxConnections, int maxOperationsPerConnection,
                    Duration idleTimeout, Duration maxAge, LongSupplier nanoClock, boolean startSweeper) {
        this(channelClient, tbVersion, maxConnections, maxOperationsPerConnection, idleTimeout, maxAge, Duration.ZERO, nanoClock, startSweeper);
    }

    TbAiChannelPool(TbAiChannelClient channelClient, String tbVersion, int maxConnections, int maxOperationsPerConnection,
                    Duration idleTimeout, Duration maxAge, Duration silenceTimeout, LongSupplier nanoClock, boolean startSweeper) {
        this.channelClient = channelClient;
        this.tbVersion = tbVersion;
        this.maxConnections = maxConnections;
        this.maxOperationsPerConnection = maxOperationsPerConnection;
        this.idleTimeoutNanos = idleTimeout.toNanos();
        this.maxAgeNanos = maxAge.toNanos();
        this.silenceTimeoutNanos = silenceTimeout.toNanos();
        this.nanoClock = nanoClock;
        if (startSweeper) {
            this.sweeper = Executors.newSingleThreadScheduledExecutor(ThingsBoardThreadFactory.forName("tb-ai-channel-pool"));
            this.sweeper.scheduleWithFixedDelay(this::sweep, SWEEP_INTERVAL.toMillis(), SWEEP_INTERVAL.toMillis(), TimeUnit.MILLISECONDS);
        } else {
            this.sweeper = null;
        }
    }

    /**
     * A channel with one slot reserved for the caller, who must give it back through
     * {@link TbAiPooledConnection#finish} or {@link TbAiPooledConnection#unreserve}. {@code fresh} skips the open
     * channels, for a retry after a channel refused the call. Fails with {@link TbAiChannelUnavailableException} or
     * {@link TbAiChannelRejectedException}.
     */
    CompletableFuture<TbAiPooledConnection> acquire(TbAiTurnContext context, boolean fresh) {
        return acquire(context, fresh, 1);
    }

    private CompletableFuture<TbAiPooledConnection> acquire(TbAiTurnContext context, boolean fresh, int attempt) {
        if (shutdown) {
            return CompletableFuture.failedFuture(new TbAiChannelUnavailableException("Server is shutting down", null));
        }
        if (context.isBackground()) {
            return connect(context, null, false);
        }
        PoolKey key = new PoolKey(context.tenantId(), context.userId());
        CompletableFuture<TbAiPooledConnection> pending = null;
        if (!fresh) {
            String limits = limitsOf(currentToken(context));
            Group group = groups.computeIfAbsent(key, k -> new Group());
            synchronized (group) {
                long now = nanoClock.getAsLong();
                for (int i = group.connections.size() - 1; i >= 0; i--) {
                    TbAiPooledConnection connection = group.connections.get(i);
                    if (connection.isStaleFor(limits)) {
                        log.debug("[{}] Retiring an AI channel opened with other limits", key);
                        connection.retire();
                        continue;
                    }
                    if (connection.tryReserve(now)) {
                        return CompletableFuture.completedFuture(connection);
                    }
                }
                pending = group.connecting;
            }
        }
        if (pending != null) {
            return pending.thenCompose(connection -> connection.tryReserve(nanoClock.getAsLong())
                    ? CompletableFuture.completedFuture(connection)
                    : retryAcquire(context, attempt));
        }
        boolean pooled = tryTakePoolSlot() || (evictIdleConnection() && tryTakePoolSlot());
        if (!pooled) {
            log.debug("[{}] AI channel pool is full ({}), using a transient channel", key, maxConnections);
            return connect(context, key, false);
        }
        Group group = groups.computeIfAbsent(key, k -> new Group());
        synchronized (group) {
            if (!fresh) {
                CompletableFuture<TbAiPooledConnection> started = group.connecting;
                if (started != null) {
                    pooledConnections.decrementAndGet();
                    return started.thenCompose(connection -> connection.tryReserve(nanoClock.getAsLong())
                            ? CompletableFuture.completedFuture(connection)
                            : retryAcquire(context, attempt));
                }
            }
            CompletableFuture<TbAiPooledConnection> ready = connect(context, key, true);
            group.connecting = ready;
            ready.whenComplete((connection, error) -> {
                synchronized (group) {
                    if (group.connecting == ready) {
                        group.connecting = null;
                    }
                    // A channel closed right after hello has already left the pool (removed() then found nothing).
                    if (connection != null && !connection.isRemoved()) {
                        group.connections.add(connection);
                    }
                }
            });
            return ready;
        }
    }

    private CompletableFuture<TbAiPooledConnection> retryAcquire(TbAiTurnContext context, int attempt) {
        if (attempt >= MAX_ACQUIRE_ATTEMPTS) {
            return CompletableFuture.failedFuture(new TbAiChannelUnavailableException("No AI channel with free capacity", null));
        }
        return acquire(context, true, attempt + 1);
    }

    /**
     * Opens a channel; its hello carries the opening call's origin, which TB AI uses for start frames without one. One
     * timer bounds the whole handshake: when it fires the connection leaves the pool at once, and a WebSocket upgrade
     * that completes later is closed as soon as its session arrives (see {@link TbAiPooledConnection#opened}).
     */
    private CompletableFuture<TbAiPooledConnection> connect(TbAiTurnContext context, PoolKey key, boolean pooled) {
        var connection = new TbAiPooledConnection(key, context.clientOrigin(), pooled,
                maxOperationsPerConnection, channelClient.codec(), this, nanoClock.getAsLong());
        String token = currentToken(context);
        connection.handshakeLimits(limitsOf(token));
        channelClient.connect(handshakeTokenProvider(context, token), connection)
                .subscribeOn(Schedulers.boundedElastic())
                .subscribe(connection::opened, error -> connection.failed(toConnectError(error)));
        return connection.ready()
                .orTimeout(CONNECT_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)
                .whenComplete((ready, error) -> {
                    if (error != null) {
                        connection.failed(error);
                    }
                })
                .exceptionallyCompose(error -> CompletableFuture.failedFuture(unwrap(error)));
    }

    void release(TbAiPooledConnection connection) {
        if (connection.releasePoolSlot()) {
            pooledConnections.decrementAndGet();
        }
    }

    /**
     * Called once when a channel closes or fails to open.
     */
    void removed(TbAiPooledConnection connection) {
        Group group = connection.key() != null ? groups.get(connection.key()) : null;
        if (group != null) {
            synchronized (group) {
                group.connections.remove(connection);
            }
        }
        release(connection);
    }

    long nanoTime() {
        return nanoClock.getAsLong();
    }

    int pooledConnections() {
        return pooledConnections.get();
    }

    void sweep() {
        try {
            long now = nanoClock.getAsLong();
            int closed = 0;
            int lost = 0;
            for (Map.Entry<PoolKey, Group> entry : groups.entrySet()) {
                List<TbAiPooledConnection> snapshot;
                synchronized (entry.getValue()) {
                    snapshot = new ArrayList<>(entry.getValue().connections);
                }
                for (TbAiPooledConnection connection : snapshot) {
                    if (connection.dropIfSilent(now, silenceTimeoutNanos)) {
                        lost++;
                    } else if (connection.sweep(now, idleTimeoutNanos, maxAgeNanos)) {
                        closed++;
                    }
                }
                groups.computeIfPresent(entry.getKey(), (key, group) -> {
                    synchronized (group) {
                        return group.connections.isEmpty() && group.connecting == null ? null : group;
                    }
                });
            }
            if (lost > 0) {
                log.debug("AI channel pool: {} channel(s) running chat turns got nothing from TB AI for {} s and were dropped",
                        lost, TimeUnit.NANOSECONDS.toSeconds(silenceTimeoutNanos));
            }
            if (closed > 0 || log.isTraceEnabled()) {
                log.debug("AI channel pool: {} pooled channel(s), {} user(s), {} closed as idle or aged",
                        pooledConnections.get(), groups.size(), closed);
            }
        } catch (Exception e) {
            log.warn("Failed to sweep the AI channel pool", e);
        }
    }

    @PreDestroy
    void shutdown() {
        shutdown = true;
        if (sweeper != null) {
            sweeper.shutdownNow();
        }
        groups.values().forEach(group -> {
            List<TbAiPooledConnection> snapshot;
            synchronized (group) {
                snapshot = new ArrayList<>(group.connections);
            }
            snapshot.forEach(connection -> connection.close(ChannelProtocol.CLOSE_GOING_AWAY, "Server is shutting down"));
        });
    }

    private boolean tryTakePoolSlot() {
        while (true) {
            int current = pooledConnections.get();
            if (current >= maxConnections) {
                return false;
            }
            if (pooledConnections.compareAndSet(current, current + 1)) {
                return true;
            }
        }
    }

    private boolean evictIdleConnection() {
        TbAiPooledConnection oldest = null;
        long oldestUse = Long.MAX_VALUE;
        for (Group group : groups.values()) {
            synchronized (group) {
                for (TbAiPooledConnection connection : group.connections) {
                    if (connection.isIdle() && connection.lastUsedNanos() < oldestUse) {
                        oldest = connection;
                        oldestUse = connection.lastUsedNanos();
                    }
                }
            }
        }
        if (oldest == null || !oldest.evictIfIdle()) {
            return false;
        }
        // Free the evicted channel's slot now rather than when its close is reported, so the caller can take it.
        release(oldest);
        return true;
    }

    private static String currentToken(TbAiTurnContext context) {
        try {
            return context.tokenProvider() != null ? context.tokenProvider().getToken() : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    static String limitsOf(String token) {
        if (token == null) {
            return null;
        }
        try {
            return JWT.decode(token).getClaim(TbAiClaims.PROFILE_CONFIG).asString();
        } catch (JWTDecodeException e) {
            return null;
        }
    }

    private TbAiClient.TokenProvider handshakeTokenProvider(TbAiTurnContext context, String token) {
        return new TbAiHandshakeTokenProvider(context.tokenProvider(), token, tbVersion, context.acceptLanguage());
    }

    private static Throwable toConnectError(Throwable error) {
        for (Throwable cause : ExceptionUtils.getThrowableList(error)) {
            if (cause instanceof WebSocketClientHandshakeException handshake && handshake.response() != null) {
                int status = handshake.response().status().code();
                if (status == HttpStatus.UNAUTHORIZED.value() || status == HttpStatus.FORBIDDEN.value()) {
                    return new TbAiChannelRejectedException(HttpStatus.valueOf(status));
                }
            }
            if (cause instanceof TbAiChannelRejectedException || cause instanceof TbAiChannelUnavailableException) {
                return cause;
            }
        }
        return new TbAiChannelUnavailableException("Cannot open the AI channel: " + ExceptionUtils.getRootCauseMessage(error), error);
    }

    private static Throwable unwrap(Throwable error) {
        Throwable cause = error;
        while ((cause instanceof java.util.concurrent.CompletionException || cause instanceof java.util.concurrent.ExecutionException)
                && cause.getCause() != null) {
            cause = cause.getCause();
        }
        if (cause instanceof TbAiChannelRejectedException || cause instanceof TbAiChannelUnavailableException) {
            return cause;
        }
        if (cause instanceof java.util.concurrent.TimeoutException) {
            return new TbAiChannelUnavailableException("AI channel handshake timed out", cause);
        }
        return new TbAiChannelUnavailableException("Cannot open the AI channel: " + ExceptionUtils.getRootCauseMessage(cause), cause);
    }

    private static final class Group {

        private final List<TbAiPooledConnection> connections = new ArrayList<>();
        private CompletableFuture<TbAiPooledConnection> connecting;

    }

}
