// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.ttl;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.thingsboard.server.common.msg.queue.ServiceType;
import org.thingsboard.server.dao.device.DeviceCertificateRevocationService;
import org.thingsboard.server.queue.discovery.PartitionService;

import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
public class DeviceCertificateRevocationsCleanUpServiceTest {

    private static final long TTL_SEC = 3600;

    @Mock
    private PartitionService partitionService;
    @Mock
    private DeviceCertificateRevocationService revocationService;

    private DeviceCertificateRevocationsCleanUpService cleanUpService;

    @BeforeEach
    public void setUp() {
        cleanUpService = new DeviceCertificateRevocationsCleanUpService(partitionService, revocationService);
        ReflectionTestUtils.setField(cleanUpService, "ttlInSec", TTL_SEC);
    }

    @Test
    public void removesRevocationsOfCertificatesExpiredBeforeTtl() {
        when(partitionService.isSystemTenantPartitionMine(ServiceType.TB_CORE)).thenReturn(true);
        long before = System.currentTimeMillis();

        cleanUpService.cleanUp();

        long after = System.currentTimeMillis();
        ArgumentCaptor<Long> threshold = ArgumentCaptor.forClass(Long.class);
        verify(revocationService).deleteRevocationsExpiredBefore(threshold.capture());
        long ttlMs = TimeUnit.SECONDS.toMillis(TTL_SEC);
        assertThat(threshold.getValue()).isBetween(before - ttlMs, after - ttlMs);
    }

    @Test
    public void skipsWhenSystemTenantPartitionIsNotMine() {
        when(partitionService.isSystemTenantPartitionMine(ServiceType.TB_CORE)).thenReturn(false);

        cleanUpService.cleanUp();

        verify(revocationService, never()).deleteRevocationsExpiredBefore(anyLong());
    }

    @ParameterizedTest
    @ValueSource(strings = {"mqttSkipValidityCheck", "coapSkipValidityCheck", "lwm2mSkipValidityCheck"})
    public void skipsWhenTransportSkipsValidityCheck(String flag) {
        when(partitionService.isSystemTenantPartitionMine(ServiceType.TB_CORE)).thenReturn(true);
        ReflectionTestUtils.setField(cleanUpService, flag, true);

        cleanUpService.cleanUp();

        verify(revocationService, never()).deleteRevocationsExpiredBefore(anyLong());
    }

}
