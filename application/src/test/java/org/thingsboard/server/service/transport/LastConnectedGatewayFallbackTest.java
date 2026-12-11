// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.transport;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.thingsboard.server.service.install.DatabaseSchemaSettingsService;
import org.thingsboard.server.service.install.lts.V4_4_2_1Migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LastConnectedGatewayFallbackTest {

    private final DatabaseSchemaSettingsService schemaSettingsService = mock(DatabaseSchemaSettingsService.class);
    private final LastConnectedGatewayFallback fallback = new LastConnectedGatewayFallback(schemaSettingsService);

    @Test
    void staysEnabledUntilMigrationIsRecordedAndChecksOncePerInterval() {
        when(schemaSettingsService.isDbSchemaVersionAtLeast(V4_4_2_1Migration.VERSION)).thenReturn(false);

        assertThat(fallback.isEnabled()).isTrue();
        assertThat(fallback.isEnabled()).isTrue();

        verify(schemaSettingsService, times(1)).isDbSchemaVersionAtLeast(V4_4_2_1Migration.VERSION);
    }

    @Test
    void turnsOffForGoodOnceMigrationIsRecorded() {
        when(schemaSettingsService.isDbSchemaVersionAtLeast(V4_4_2_1Migration.VERSION)).thenReturn(false, true, false);

        assertThat(fallback.isEnabled()).isTrue();
        expireCheckInterval();
        assertThat(fallback.isEnabled()).isFalse();
        expireCheckInterval();
        assertThat(fallback.isEnabled()).isFalse();

        verify(schemaSettingsService, times(2)).isDbSchemaVersionAtLeast(V4_4_2_1Migration.VERSION);
    }

    @Test
    void staysEnabledWhenSchemaVersionCannotBeRead() {
        when(schemaSettingsService.isDbSchemaVersionAtLeast(V4_4_2_1Migration.VERSION))
                .thenThrow(new RuntimeException("DB is down"))
                .thenReturn(true);

        assertThat(fallback.isEnabled()).isTrue();
        expireCheckInterval();
        assertThat(fallback.isEnabled()).isFalse();
    }

    private void expireCheckInterval() {
        ReflectionTestUtils.setField(fallback, "nextCheckTs", 0L);
    }

}
