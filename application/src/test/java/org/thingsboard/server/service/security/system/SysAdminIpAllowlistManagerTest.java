// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.security.system;

import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.thingsboard.server.common.data.exception.ThingsboardErrorCode;
import org.thingsboard.server.common.data.exception.ThingsboardException;
import org.thingsboard.server.common.data.security.model.IpAllowlistSettings;
import org.thingsboard.server.dao.settings.IpAllowlistSettingsService;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class SysAdminIpAllowlistManagerTest {

    private final IpAllowlistSettingsService settingsService = mock(IpAllowlistSettingsService.class);
    private final SysAdminIpAccessService accessService = new SysAdminIpAccessService(settingsService, "192.0.2.99", "10.0.0.0/24");
    private final SysAdminIpAllowlistManager service = new SysAdminIpAllowlistManager(accessService, settingsService);

    @Test
    public void parseIpAllowlist_rejectsInvalidEntryAsBadRequest() {
        assertThatThrownBy(() -> service.parseIpAllowlist(List.of("198.51.100.0/24", "not-an-ip")))
                .isInstanceOf(ThingsboardException.class)
                .hasMessageContaining("not-an-ip")
                .extracting(e -> ((ThingsboardException) e).getErrorCode()).isEqualTo(ThingsboardErrorCode.BAD_REQUEST_PARAMS);
    }

    @Test
    public void checkNotLockingOut_allowsIncludedCaller_andRejectsExcludedOrUnknown() throws Exception {
        IpAllowlist list = service.parseIpAllowlist(List.of("198.51.100.0/24"));
        assertThatCode(() -> service.checkNotLockingOut(list, new RequestSource("198.51.100.7", List.of(), false))).doesNotThrowAnyException();
        assertThatThrownBy(() -> service.checkNotLockingOut(list, new RequestSource("203.0.113.1", List.of(), false)))
                .extracting(e -> ((ThingsboardException) e).getErrorCode()).isEqualTo(ThingsboardErrorCode.IP_ALLOWLIST_LOCKOUT);
        assertThatThrownBy(() -> service.checkNotLockingOut(list, RequestSource.unknownClient("10.0.0.7")))
                .hasMessageContaining("unknown");
    }

    @Test
    public void settingsInfo_flagsNativeForwardHeadersStrategy() {
        when(settingsService.getIpAllowlistSettings()).thenReturn(new IpAllowlistSettings());
        assertThat(service.getIpAllowlistSettings().isUnsupportedForwardHeadersStrategy()).isFalse();

        ReflectionTestUtils.setField(service, "forwardHeadersStrategy", "framework");
        assertThat(service.getIpAllowlistSettings().isUnsupportedForwardHeadersStrategy()).isFalse();

        ReflectionTestUtils.setField(service, "forwardHeadersStrategy", "native");
        assertThat(service.getIpAllowlistSettings().isUnsupportedForwardHeadersStrategy()).isTrue();
    }

    @Test
    public void saveIpAllowlist_refusesLockout_butForceSaves() throws Exception {
        when(settingsService.saveIpAllowlistSettings(any())).thenAnswer(invocation -> invocation.getArgument(0));
        RequestSource excluded = new RequestSource("203.0.113.1", List.of(), false);
        assertThatThrownBy(() -> service.saveIpAllowlist(List.of("198.51.100.0/24"), excluded, false)).isInstanceOf(ThingsboardException.class);
        verify(settingsService, never()).saveIpAllowlistSettings(any());

        assertThat(service.saveIpAllowlist(List.of("198.51.100.0/24"), excluded, true).getIpAllowlist()).containsExactly("198.51.100.0/24");
    }

    @Test
    public void settingsInfo_carriesTheProvisionedList() {
        when(settingsService.getIpAllowlistSettings()).thenReturn(new IpAllowlistSettings());
        assertThat(service.getIpAllowlistSettings().getProvisionedIpAllowlist()).containsExactly("192.0.2.99");
    }

}
