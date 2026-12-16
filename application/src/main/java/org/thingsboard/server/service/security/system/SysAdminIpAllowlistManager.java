// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.security.system;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.thingsboard.server.common.data.exception.ThingsboardErrorCode;
import org.thingsboard.server.common.data.exception.ThingsboardException;
import org.thingsboard.server.common.data.security.model.IpAllowlistCallerInfo;
import org.thingsboard.server.common.data.security.model.IpAllowlistSettings;
import org.thingsboard.server.common.data.security.model.IpAllowlistSettingsInfo;
import org.thingsboard.server.dao.settings.IpAllowlistSettingsService;
import org.thingsboard.server.queue.util.TbCoreComponent;

import java.util.List;

// reads and edits the stored SYS_ADMIN IP allowlist; enforcement is SysAdminIpAccessService
@Service
@TbCoreComponent
@RequiredArgsConstructor
public class SysAdminIpAllowlistManager {

    private final SysAdminIpAccessService accessService;
    private final IpAllowlistSettingsService ipAllowlistSettingsService;

    public IpAllowlistCallerInfo getCallerInfo(RequestSource caller) {
        String ip = accessService.resolveClientIp(caller);
        return new IpAllowlistCallerInfo(ip, accessService.isBehindUntrustedProxy(caller), IpAllowlistUtils.isLoopback(ip));
    }

    public IpAllowlistSettingsInfo getIpAllowlistSettings() {
        return toInfo(ipAllowlistSettingsService.getIpAllowlistSettings());
    }

    // refuses a list that would exclude the caller's own IP
    public IpAllowlistSettingsInfo saveIpAllowlist(List<String> entries, RequestSource caller) throws ThingsboardException {
        IpAllowlist parsed = parseIpAllowlist(entries);
        checkNotLockingOut(parsed, caller);
        return save(parsed);
    }

    // the caller confirmed saving a list even if it excludes their own IP
    public IpAllowlistSettingsInfo forceSaveIpAllowlist(List<String> entries) throws ThingsboardException {
        return save(parseIpAllowlist(entries));
    }

    IpAllowlist parseIpAllowlist(List<String> entries) throws ThingsboardException {
        try {
            return IpAllowlist.of(entries != null ? entries : List.of());
        } catch (IllegalArgumentException e) {
            throw new ThingsboardException(e.getMessage(), ThingsboardErrorCode.BAD_REQUEST_PARAMS);
        }
    }

    void checkNotLockingOut(IpAllowlist newIpAllowlist, RequestSource caller) throws ThingsboardException {
        String callerIp = accessService.resolveClientIp(caller);
        if (!accessService.admits(newIpAllowlist, callerIp)) {
            throw new ThingsboardException("Saving this list would lock out your own current IP (" + (callerIp != null ? callerIp : "unknown") + ").",
                    ThingsboardErrorCode.IP_ALLOWLIST_LOCKOUT);
        }
    }

    private IpAllowlistSettingsInfo save(IpAllowlist allowlist) {
        IpAllowlistSettings settings = new IpAllowlistSettings();
        settings.setIpAllowlist(allowlist.entries());
        return toInfo(ipAllowlistSettingsService.saveIpAllowlistSettings(settings));
    }

    private IpAllowlistSettingsInfo toInfo(IpAllowlistSettings settings) {
        IpAllowlistSettingsInfo info = new IpAllowlistSettingsInfo();
        info.setIpAllowlist(settings.getIpAllowlist());
        info.setProvisionedIpAllowlist(accessService.getProvisionedIpAllowlist());
        return info;
    }

}
