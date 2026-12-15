// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.dao.usage;

import com.google.common.util.concurrent.Futures;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.thingsboard.server.common.data.ApiUsageRecordKey;
import org.thingsboard.server.common.data.ApiUsageState;
import org.thingsboard.server.common.data.TenantProfile;
import org.thingsboard.server.common.data.id.ApiUsageStateId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.kv.BasicTsKvEntry;
import org.thingsboard.server.common.data.kv.LongDataEntry;
import org.thingsboard.server.common.data.tenant.profile.DefaultTenantProfileConfiguration;
import org.thingsboard.server.common.data.tenant.profile.TenantProfileData;
import org.thingsboard.server.dao.entity.EntityCountService;
import org.thingsboard.server.dao.tenant.TbTenantProfileCache;
import org.thingsboard.server.dao.timeseries.TimeseriesService;
import org.thingsboard.server.dao.usagerecord.ApiUsageStateService;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;

@ExtendWith(MockitoExtension.class)
class BasicUsageInfoServiceTest {

    static final String AI_CREDITS_KEY = ApiUsageRecordKey.AI_CREDITS_COUNT.getApiCountKey();

    @Mock
    EntityCountService countService;
    @Mock
    ApiUsageStateService apiUsageStateService;
    @Mock
    TimeseriesService tsService;
    @Mock
    TbTenantProfileCache tenantProfileCache;

    @InjectMocks
    BasicUsageInfoService service;

    TenantId tenantId = TenantId.fromUUID(UUID.randomUUID());
    ApiUsageStateId apiUsageStateId = new ApiUsageStateId(UUID.randomUUID());

    @ParameterizedTest
    @CsvSource({
            "20000, 18700, 1300",
            "20000, 20000, 0",
            "20000, 20500, 0",
            "20000, 0, 20000"
    })
    void shouldReturnTheLimitMinusTheCreditsUsed_neverBelowZero(long max, long used, long expected) {
        // GIVEN
        givenMaxAiCredits(max);
        givenAiCreditsUsed(used);

        // WHEN
        Long left = service.getAiCreditsLeft(tenantId);

        // THEN
        assertThat(left).isEqualTo(expected);
    }

    @Test
    void shouldReturnNull_whenTheTenantProfileHasNoAiCreditsLimit() {
        // GIVEN
        givenMaxAiCredits(0);

        // WHEN
        Long left = service.getAiCreditsLeft(tenantId);

        // THEN
        assertThat(left).isNull();
        then(tsService).shouldHaveNoInteractions();
    }

    @Test
    void shouldReturnTheWholeLimit_whenTheTenantHasNoApiUsageStateYet() {
        // GIVEN
        givenMaxAiCredits(5000);
        given(apiUsageStateService.findTenantApiUsageState(tenantId)).willReturn(null);

        // WHEN
        Long left = service.getAiCreditsLeft(tenantId);

        // THEN
        assertThat(left).isEqualTo(5000L);
        then(tsService).shouldHaveNoInteractions();
    }

    void givenMaxAiCredits(long max) {
        DefaultTenantProfileConfiguration configuration = new DefaultTenantProfileConfiguration();
        configuration.setMaxAiCredits(max);
        TenantProfileData profileData = new TenantProfileData();
        profileData.setConfiguration(configuration);
        TenantProfile profile = new TenantProfile();
        profile.setProfileData(profileData);
        given(tenantProfileCache.get(tenantId)).willReturn(profile);
    }

    void givenAiCreditsUsed(long used) {
        ApiUsageState state = new ApiUsageState(apiUsageStateId);
        given(apiUsageStateService.findTenantApiUsageState(tenantId)).willReturn(state);
        given(tsService.findLatest(tenantId, apiUsageStateId, List.of(AI_CREDITS_KEY)))
                .willReturn(Futures.immediateFuture(List.of(new BasicTsKvEntry(1L, new LongDataEntry(AI_CREDITS_KEY, used)))));
    }

}
