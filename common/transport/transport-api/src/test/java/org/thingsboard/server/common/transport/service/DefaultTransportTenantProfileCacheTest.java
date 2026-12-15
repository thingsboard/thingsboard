// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
package org.thingsboard.server.common.transport.service;

import com.google.common.util.concurrent.Striped;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.thingsboard.server.common.data.ApiUsageState;
import org.thingsboard.server.common.data.ApiUsageStateValue;
import org.thingsboard.server.common.data.EntityType;
import org.thingsboard.server.common.data.TenantProfile;
import org.thingsboard.server.common.data.exception.TenantNotFoundException;
import org.thingsboard.server.common.data.id.ApiUsageStateId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.id.TenantProfileId;
import org.thingsboard.server.common.transport.TransportService;
import org.thingsboard.server.common.transport.limits.TransportRateLimitService;
import org.thingsboard.server.common.util.ProtoUtils;
import org.thingsboard.server.gen.transport.TransportProtos.GetEntityProfileRequestMsg;
import org.thingsboard.server.gen.transport.TransportProtos.GetEntityProfileResponseMsg;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Lock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DefaultTransportTenantProfileCacheTest {

    private DefaultTransportTenantProfileCache cache;
    private TransportService transportService;
    private TransportRateLimitService rateLimitService;
    private ExecutorService executor;

    // Must match DefaultTransportTenantProfileCache.TENANT_PROFILE_FETCH_LOCK_STRIPES.
    private static final int STRIPE_COUNT = 1024;

    private final TenantId tenantA = TenantId.fromUUID(UUID.randomUUID());
    // Deterministically pick a tenant that maps to a DIFFERENT stripe than tenantA, so the cross-tenant
    // test below cannot flake on the ~1/1024 chance two random UUIDs hash to the same stripe.
    private final TenantId tenantB = differentStripeFrom(tenantA);

    private static TenantId differentStripeFrom(TenantId other) {
        Striped<Lock> probe = Striped.lock(STRIPE_COUNT);
        TenantId candidate = TenantId.fromUUID(UUID.randomUUID());
        while (probe.get(candidate) == probe.get(other)) {
            candidate = TenantId.fromUUID(UUID.randomUUID());
        }
        return candidate;
    }

    @BeforeEach
    void setUp() {
        cache = new DefaultTransportTenantProfileCache();
        transportService = mock(TransportService.class);
        rateLimitService = mock(TransportRateLimitService.class);
        doNothing().when(rateLimitService).update(any(TenantId.class), anyBoolean());
        cache.setTransportService(transportService);
        cache.setRateLimitService(rateLimitService);
        executor = Executors.newCachedThreadPool();
    }

    @AfterEach
    void tearDown() {
        executor.shutdownNow();
    }

    @Test
    void fetchForOneTenantDoesNotBlockResolutionOfAnotherTenant() throws Exception {
        CountDownLatch tenantAFetchStarted = new CountDownLatch(1);
        CountDownLatch releaseTenantA = new CountDownLatch(1);

        GetEntityProfileResponseMsg responseA = responseFor(tenantA);
        GetEntityProfileResponseMsg responseB = responseFor(tenantB);

        when(transportService.getEntityProfile(any())).thenAnswer(invocation -> {
            GetEntityProfileRequestMsg msg = invocation.getArgument(0);
            TenantId requested = TenantId.fromUUID(new UUID(msg.getEntityIdMSB(), msg.getEntityIdLSB()));
            if (requested.equals(tenantA)) {
                tenantAFetchStarted.countDown();
                releaseTenantA.await(5, TimeUnit.SECONDS);
                return responseA;
            }
            return responseB;
        });

        // T1 starts fetching tenantA's profile and blocks inside the cross-service round-trip.
        Future<TenantProfile> tenantAResult = executor.submit(() -> cache.get(tenantA));
        assertThat(tenantAFetchStarted.await(5, TimeUnit.SECONDS))
                .as("tenantA fetch should have started").isTrue();

        // T2 resolves a different tenant - it must NOT wait for tenantA's in-flight fetch.
        // Fails today (single global lock); passes once locking is per-tenant.
        TenantProfile tenantBProfile = CompletableFuture
                .supplyAsync(() -> cache.get(tenantB), executor)
                .get(2, TimeUnit.SECONDS);
        assertThat(tenantBProfile).isNotNull();

        releaseTenantA.countDown();
        assertThat(tenantAResult.get(5, TimeUnit.SECONDS)).isNotNull();
    }

    @Test
    void concurrentMissesForSameTenantDedupeToSingleFetch() throws Exception {
        // The per-tenant lock exists precisely so that concurrent cold misses for the SAME tenant collapse
        // into a single cross-service fetch (the rest are served from cache). Assert that contract directly.
        int callers = 8;
        CountDownLatch fetchStarted = new CountDownLatch(1);
        CountDownLatch releaseFetch = new CountDownLatch(1);

        when(transportService.getEntityProfile(any())).thenAnswer(invocation -> {
            fetchStarted.countDown();
            // Hold the (single) in-flight fetch open while the other callers pile up on the per-tenant lock.
            releaseFetch.await(5, TimeUnit.SECONDS);
            return responseFor(tenantA);
        });

        CountDownLatch allSubmitted = new CountDownLatch(callers);
        List<Future<TenantProfile>> results = new ArrayList<>();
        for (int i = 0; i < callers; i++) {
            results.add(executor.submit(() -> {
                allSubmitted.countDown();
                return cache.get(tenantA);
            }));
        }

        assertThat(allSubmitted.await(5, TimeUnit.SECONDS)).as("all callers should start").isTrue();
        assertThat(fetchStarted.await(5, TimeUnit.SECONDS)).as("the first fetch should start").isTrue();
        releaseFetch.countDown();

        for (Future<TenantProfile> result : results) {
            assertThat(result.get(5, TimeUnit.SECONDS)).isNotNull();
        }
        // All 8 callers resolved the same tenant, but only one of them hit the backend.
        verify(transportService, times(1)).getEntityProfile(any());
    }

    @Test
    void replyWithoutTenantProfileThrowsTenantNotFoundAndCachesNothing() {
        when(transportService.getEntityProfile(any())).thenReturn(GetEntityProfileResponseMsg.newBuilder()
                .setEntityType(EntityType.TENANT.name())
                .build());

        assertThatThrownBy(() -> cache.get(tenantA))
                .isInstanceOf(TenantNotFoundException.class)
                .extracting(e -> ((TenantNotFoundException) e).getTenantId()).isEqualTo(tenantA);
        assertThatThrownBy(() -> cache.get(tenantA)).isInstanceOf(TenantNotFoundException.class);

        verify(transportService, times(2)).getEntityProfile(any());
        verify(rateLimitService, never()).update(any(TenantId.class), anyBoolean());
    }

    private GetEntityProfileResponseMsg responseFor(TenantId tenantId) {
        TenantProfile profile = new TenantProfile(new TenantProfileId(UUID.randomUUID()));
        profile.setName("profile-" + tenantId.getId());
        return GetEntityProfileResponseMsg.newBuilder()
                .setEntityType(EntityType.TENANT.name())
                .setTenantProfile(ProtoUtils.toProto(profile))
                .setApiState(ProtoUtils.toProto(enabledApiUsageState(tenantId)))
                .build();
    }

    private ApiUsageState enabledApiUsageState(TenantId tenantId) {
        ApiUsageState state = new ApiUsageState(new ApiUsageStateId(UUID.randomUUID()));
        state.setTenantId(tenantId);
        state.setEntityId(tenantId);
        state.setTransportState(ApiUsageStateValue.ENABLED);
        state.setDbStorageState(ApiUsageStateValue.ENABLED);
        state.setReExecState(ApiUsageStateValue.ENABLED);
        state.setJsExecState(ApiUsageStateValue.ENABLED);
        state.setTbelExecState(ApiUsageStateValue.ENABLED);
        state.setEmailExecState(ApiUsageStateValue.ENABLED);
        state.setSmsExecState(ApiUsageStateValue.ENABLED);
        state.setAlarmExecState(ApiUsageStateValue.ENABLED);
        state.setReportExecState(ApiUsageStateValue.ENABLED);
        state.setAiState(ApiUsageStateValue.ENABLED);
        state.setVersion(1L);
        return state;
    }

}
