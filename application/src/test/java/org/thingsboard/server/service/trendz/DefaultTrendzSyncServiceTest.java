// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.trendz;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.page.PageData;
import org.thingsboard.server.common.data.page.PageLink;
import org.thingsboard.server.common.data.trendz.TrendzConfiguration;
import org.thingsboard.server.common.data.trendz.TrendzSettings;
import org.thingsboard.server.common.data.trendz.TrendzSynchronizationResult;
import org.thingsboard.server.common.data.trendz.TrendzSynchronizationResultType;
import org.thingsboard.server.common.data.trendz.TrendzSynchronizationStatus;
import org.thingsboard.server.dao.pat.ApiKeyService;
import org.thingsboard.server.dao.trendz.TrendzSettingsService;
import org.thingsboard.server.dao.trendz.TrendzSyncService;
import org.thingsboard.server.dao.user.UserService;
import org.thingsboard.server.service.security.system.SystemSecurityService;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
public class DefaultTrendzSyncServiceTest {

    private static final String TRENDZ_URL = "http://trendz:8888";
    private static final String TB_URL = "http://tb:8080";

    @Mock
    private ApiKeyService apiKeyService;
    @Mock
    private UserService userService;
    @Mock
    private TrendzSettingsService trendzSettingsService;
    @Mock
    private SystemSecurityService systemSecurityService;
    @Mock
    private TrendzClient trendzClient;

    private DefaultTrendzSyncService trendzSyncService;

    @BeforeEach
    public void setUp() {
        trendzSyncService = new DefaultTrendzSyncService(apiKeyService, userService, trendzSettingsService,
                systemSecurityService, trendzClient);
        ReflectionTestUtils.setField(trendzSyncService, "trendzEnabled", true);
    }

    @Test
    public void syncIsPostponedWhileThereIsNoSystemAdministrator() {
        when(trendzSettingsService.findTrendzSettings()).thenReturn(new TrendzSettings(
                new TrendzConfiguration(TRENDZ_URL, TB_URL),
                new TrendzSynchronizationResult(null, 0L, TrendzSynchronizationResultType.SYNC_NOT_INITIALIZED,
                        TrendzSynchronizationStatus.NOT_AVAILABLE)));
        when(apiKeyService.findInternalApiKeyByDescription(TenantId.SYS_TENANT_ID, TrendzSyncService.TRENDZ_API_KEY_DESCRIPTION))
                .thenReturn(null);
        when(userService.findSysAdmins(any(PageLink.class))).thenReturn(new PageData<>(List.of(), 0, 0, false));

        TrendzSettings result = trendzSyncService.performSync();

        assertThat(result.synchronizationResult().type()).isEqualTo(TrendzSynchronizationResultType.SYNC_NOT_INITIALIZED);
        assertThat(result.synchronizationResult().status()).isEqualTo(TrendzSynchronizationStatus.NOT_AVAILABLE);
        verify(trendzSettingsService).saveTrendzSettings(eq(result));
        verify(apiKeyService, never()).saveApiKey(any(), any());
        verifyNoInteractions(trendzClient);
    }

}
