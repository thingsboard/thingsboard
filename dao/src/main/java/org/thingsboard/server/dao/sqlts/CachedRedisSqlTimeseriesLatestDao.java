// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
package org.thingsboard.server.dao.sqlts;

import com.google.common.util.concurrent.FutureCallback;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.MoreExecutors;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;
import org.thingsboard.server.cache.TbCacheValueWrapper;
import org.thingsboard.server.cache.VersionedTbCache;
import org.thingsboard.server.common.data.id.DeviceProfileId;
import org.thingsboard.server.common.data.id.EntityId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.kv.BasicTsKvEntry;
import org.thingsboard.server.common.data.kv.DeleteTsKvQuery;
import org.thingsboard.server.common.data.kv.TsKvEntry;
import org.thingsboard.server.common.data.kv.TsKvLatestRemovingResult;
import org.thingsboard.server.common.stats.DefaultCounter;
import org.thingsboard.server.common.stats.StatsFactory;
import org.thingsboard.server.dao.cache.CacheExecutorService;
import org.thingsboard.server.dao.sql.citus.CitusSettings;
import org.thingsboard.server.dao.timeseries.TimeseriesLatestDao;
import org.thingsboard.server.dao.timeseries.TsLatestCacheKey;
import org.thingsboard.server.dao.util.SqlTsLatestAnyDaoCachedRedis;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

@Slf4j
@Component
@SqlTsLatestAnyDaoCachedRedis
@RequiredArgsConstructor
@Primary
public class CachedRedisSqlTimeseriesLatestDao extends BaseAbstractSqlTimeseriesDao implements TimeseriesLatestDao {
    public static final String STATS_NAME = "ts_latest.cache";
    private static final long FAILURE_LOG_INTERVAL_MS = TimeUnit.SECONDS.toMillis(30);
    final CacheExecutorService cacheExecutorService;
    final SqlTimeseriesLatestDao sqlDao;
    final StatsFactory statsFactory;
    final VersionedTbCache<TsLatestCacheKey, TsKvEntry> cache;
    final CitusSettings citusSettings;
    DefaultCounter hitCounter;
    DefaultCounter missCounter;
    private final AtomicLong lastFailureLogTime = new AtomicLong();
    private final AtomicLong suppressedFailures = new AtomicLong();

    @PostConstruct
    public void init() {
        log.info("Init Redis cache-aside SQL Timeseries Latest DAO");
        this.hitCounter = statsFactory.createDefaultCounter(STATS_NAME, "result", "hit");
        this.missCounter = statsFactory.createDefaultCounter(STATS_NAME, "result", "miss");
    }

    @Override
    public ListenableFuture<Long> saveLatest(TenantId tenantId, EntityId entityId, TsKvEntry tsKvEntry) {
        ListenableFuture<Long> future = sqlDao.saveLatest(tenantId, entityId, tsKvEntry);
        future = Futures.transform(future, version -> {
                    cache.put(new TsLatestCacheKey(entityId, tsKvEntry.getKey()), new BasicTsKvEntry(tsKvEntry.getTs(), ((BasicTsKvEntry) tsKvEntry).getKv(), version));
                    return version;
                },
                cacheExecutorService);
        Futures.addCallback(future, new FutureCallback<>() {
            @Override
            public void onSuccess(Long result) {
                log.trace("saveLatest onSuccess [{}][{}][{}]", entityId, tsKvEntry.getKey(), tsKvEntry);
            }

            @Override
            public void onFailure(Throwable t) {
                logFailure("saveLatest", entityId, tsKvEntry.getKey(), t);
            }
        }, MoreExecutors.directExecutor());
        return future;
    }

    @Override
    public ListenableFuture<TsKvLatestRemovingResult> removeLatest(TenantId tenantId, EntityId entityId, DeleteTsKvQuery query) {
        ListenableFuture<TsKvLatestRemovingResult> future = sqlDao.removeLatest(tenantId, entityId, query);
        future = Futures.transform(future, x -> {
                    if (x.isRemoved()) {
                        TsLatestCacheKey key = new TsLatestCacheKey(entityId, query.getKey());
                        Long version = x.getVersion();
                        TsKvEntry newTsKvEntry = x.getData();
                        if (citusSettings.isEnabled()) {
                            // Citus uses a per-row version: a rewritten latest is a fresh INSERT whose version resets
                            // to 1, so a version-guarded put would be rejected by the cache that still holds the higher
                            // version of the just-deleted row. Evict instead and let the next read repopulate from DB
                            // (mirrors CachedAttributesService).
                            // Even with shared Redis a race remains: a reader that fetched the row just before this
                            // DELETE committed can run its read-through cache.put AFTER this evict, leaving the cache
                            // serving the deleted value. Because versioned puts are strict-greater, a re-created row
                            // (per-row version restarting at 1) cannot displace that stale entry until the cache TTL
                            // expires. This is the documented "self-heals at cache TTL" acceptance for the
                            // delete+re-create race.
                            cache.evict(key);
                        } else if (newTsKvEntry != null) {
                            cache.put(key, new BasicTsKvEntry(newTsKvEntry.getTs(), ((BasicTsKvEntry) newTsKvEntry).getKv(), version));
                        } else {
                            cache.evict(key, version);
                        }
                    }
                    return x;
                },
                cacheExecutorService);
        Futures.addCallback(future, new FutureCallback<>() {
            @Override
            public void onSuccess(TsKvLatestRemovingResult result) {
                log.trace("removeLatest onSuccess [{}][{}][{}]", entityId, query.getKey(), query);
            }

            @Override
            public void onFailure(Throwable t) {
                logFailure("removeLatest", entityId, query.getKey(), t);
            }
        }, MoreExecutors.directExecutor());
        return future;
    }

    @Override
    public ListenableFuture<List<TsKvLatestRemovingResult>> removeAllLatest(TenantId tenantId, EntityId entityId) {
        ListenableFuture<List<TsKvLatestRemovingResult>> future = Futures.transform(sqlDao.removeAllLatest(tenantId, entityId), results -> {
            results.forEach(result -> {
                TsLatestCacheKey key = new TsLatestCacheKey(entityId, result.getKey());
                if (citusSettings.isEnabled()) {
                    cache.evict(key); // per-row versions, see removeLatest
                } else {
                    cache.evict(key, result.getVersion());
                }
            });
            return results;
        }, cacheExecutorService);
        Futures.addCallback(future, new FutureCallback<>() {
            @Override
            public void onSuccess(List<TsKvLatestRemovingResult> results) {
                log.trace("removeAllLatest onSuccess [{}]", entityId);
            }

            @Override
            public void onFailure(Throwable t) {
                logFailure("removeAllLatest", entityId, null, t);
            }
        }, MoreExecutors.directExecutor());
        return future;
    }

    /**
     * A failed save or remove fails the returned future, so the caller does not publish the subscription update.
     * Log it, at most once per {@link #FAILURE_LOG_INTERVAL_MS}: when Redis fails, every write fails.
     */
    private void logFailure(String operation, EntityId entityId, String key, Throwable t) {
        long now = System.currentTimeMillis();
        long lastLogTime = lastFailureLogTime.get();
        if (now - lastLogTime >= FAILURE_LOG_INTERVAL_MS && lastFailureLogTime.compareAndSet(lastLogTime, now)) {
            log.warn("[{}][{}] {} failed ({} more latest-value write failures since the previous log)",
                    entityId, key, operation, suppressedFailures.getAndSet(0), t);
        } else {
            suppressedFailures.incrementAndGet();
        }
    }

    @Override
    public ListenableFuture<Optional<TsKvEntry>> findLatestOpt(TenantId tenantId, EntityId entityId, String key) {
        log.trace("findLatestOpt");
        return doFindLatest(tenantId, entityId, key);
    }

    @Override
    public ListenableFuture<TsKvEntry> findLatest(TenantId tenantId, EntityId entityId, String key) {
        return Futures.transform(doFindLatest(tenantId, entityId, key), x -> sqlDao.wrapNullTsKvEntry(key, x.orElse(null)), MoreExecutors.directExecutor());
    }

    public ListenableFuture<Optional<TsKvEntry>> doFindLatest(TenantId tenantId, EntityId entityId, String key) {
        final TsLatestCacheKey cacheKey = new TsLatestCacheKey(entityId, key);
        ListenableFuture<TbCacheValueWrapper<TsKvEntry>> cacheFuture = cacheExecutorService.submit(() -> cache.get(cacheKey));

        return Futures.transformAsync(cacheFuture, (cacheValueWrap) -> {
            if (cacheValueWrap != null) {
                final TsKvEntry tsKvEntry = cacheValueWrap.get();
                log.debug("findLatest cache hit [{}][{}][{}]", entityId, key, tsKvEntry);
                return Futures.immediateFuture(Optional.ofNullable(tsKvEntry));
            }
            log.debug("findLatest cache miss [{}][{}]", entityId, key);
            ListenableFuture<Optional<TsKvEntry>> daoFuture = sqlDao.findLatestOpt(tenantId, entityId, key);

            return Futures.transform(daoFuture, daoValue -> {
                cache.put(cacheKey, daoValue.orElse(null));
                return daoValue;
            }, MoreExecutors.directExecutor());
        }, MoreExecutors.directExecutor());
    }

    @Override
    public ListenableFuture<List<TsKvEntry>> findAllLatest(TenantId tenantId, EntityId entityId) {
        return sqlDao.findAllLatest(tenantId, entityId);
    }

    @Override
    public List<String> findAllKeysByDeviceProfileId(TenantId tenantId, DeviceProfileId deviceProfileId) {
        return sqlDao.findAllKeysByDeviceProfileId(tenantId, deviceProfileId);
    }

    @Override
    public List<String> findAllKeysByEntityIds(TenantId tenantId, List<EntityId> entityIds) {
        return sqlDao.findAllKeysByEntityIds(tenantId, entityIds);
    }

    @Override
    public ListenableFuture<List<String>> findAllKeysByEntityIdsAsync(TenantId tenantId, List<EntityId> entityIds) {
        return sqlDao.findAllKeysByEntityIdsAsync(tenantId, entityIds);
    }

    @Override
    public List<TsKvEntry> findLatestByEntityIds(TenantId tenantId, List<EntityId> entityIds) {
        return sqlDao.findLatestByEntityIds(tenantId, entityIds);
    }

    @Override
    public ListenableFuture<List<TsKvEntry>> findLatestByEntityIdsAsync(TenantId tenantId, List<EntityId> entityIds) {
        return sqlDao.findLatestByEntityIdsAsync(tenantId, entityIds);
    }

}
