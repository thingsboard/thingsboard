// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.solutions;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.MissingNode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.common.util.TbVersionUtils;
import org.thingsboard.server.common.data.User;
import org.thingsboard.server.common.data.exception.ThingsboardErrorCode;
import org.thingsboard.server.common.data.exception.ThingsboardException;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.trendz.TrendzSolutionInstallInfo;
import org.thingsboard.server.common.data.trendz.TrendzSolutionInstallRequest;
import org.thingsboard.server.common.data.wl.WhiteLabelingParams;
import org.thingsboard.server.dao.subscription.SubscriptionService;
import org.thingsboard.server.dao.wl.WhiteLabelingService;
import org.thingsboard.server.exception.TrendzUnavailableException;
import org.thingsboard.server.exception.TrendzUnavailableReason;
import org.thingsboard.server.queue.util.TbCoreComponent;
import org.thingsboard.server.service.solutions.data.SolutionInstallContext;
import org.thingsboard.server.service.trendz.TrendzClient;
import org.thingsboard.server.service.trendz.TrendzClient.TrendzAccess;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

@TbCoreComponent
@Service
@Slf4j
@RequiredArgsConstructor
public class TrendzSolutionService {

    private static final String TEMPLATE_FILE = "trendz/template.json";
    private static final String SOLUTION_FILE = "solution.json";
    // Keep in sync with MIN_TRENDZ_VERSION and TRENDZ_VERSION_PATTERN in ui-ngx iot-hub-utils.ts
    private static final String MIN_TRENDZ_VERSION = "1.16.2";
    private static final Pattern VERSION_PATTERN = Pattern.compile("\\d{1,4}(\\.\\d{1,4}){0,3}");
    private static final String MIN_TRENDZ_VERSION_FIELD = "minTrendzVersion";
    private static final String REQUIRES_TRENDZ_FIELD = "requiresTrendz";
    static final String TRENDZ_NAME = "Trendz Analytics";
    // Same name the add-on notifications use when the tenant overrides the Trendz name.
    static final String ADVANCED_ANALYTICS_NAME = "Advanced Analytics";

    private final TrendzClient trendzClient;
    private final SubscriptionService subscriptionService;
    private final WhiteLabelingService whiteLabelingService;

    @Getter
    @Value("${trendz.release_notes_url:}")
    private String releaseNotesUrl;

    public void validateTrendz(Path solutionDir, User user) {
        if (!requiresTrendz(solutionDir)) {
            return;
        }
        subscriptionService.checkTrendzAllowed(user.getTenantId());
        String requiredVersion = findRequiredVersion(solutionDir);
        String name = trendzName(user.getTenantId());
        TrendzAccess access = trendzClient.checkTrendzAccess(user);
        if (access == TrendzAccess.NOT_SYNCED) {
            throw new TrendzUnavailableException(notSyncedMessage(name), TrendzUnavailableReason.NOT_SYNCED, requiredVersion);
        }
        Optional<String> version = trendzClient.findTrendzVersion();
        if (version.isEmpty()) {
            throw new TrendzUnavailableException(notReachableMessage(name), TrendzUnavailableReason.UNREACHABLE, requiredVersion);
        }
        if (TbVersionUtils.compare(version.get(), requiredVersion) < 0) {
            log.warn("Trendz {} is older than {}, required by the solution template", version.get(), requiredVersion);
            throw new TrendzUnavailableException(outdatedMessage(name, requiredVersion), TrendzUnavailableReason.OUTDATED, requiredVersion);
        }
        if (access == TrendzAccess.UNREACHABLE) {
            throw new TrendzUnavailableException(notReachableMessage(name), TrendzUnavailableReason.UNREACHABLE, requiredVersion);
        }
    }

    static String notSyncedMessage(String name) {
        return name + " is not connected to this platform. Ask your System Administrator to connect it in the " + name + " settings, then try again.";
    }

    static String notReachableMessage(String name) {
        return name + " is not reachable right now. Ask your System Administrator to check the " + name + " connection, then try again.";
    }

    static String outdatedMessage(String name, String requiredVersion) {
        return "This solution template needs " + name + " " + requiredVersion + " or newer. Ask your System Administrator to upgrade " + name + ".";
    }

    static String installFailedMessage(String name) {
        return name + " couldn't complete the installation, so nothing was installed. Try again; if it keeps failing, ask your System Administrator.";
    }

    private String trendzName(TenantId tenantId) {
        try {
            if (subscriptionService.whiteLabelingEnabled(tenantId)) {
                WhiteLabelingParams params = whiteLabelingService.getMergedTenantWhiteLabelingParams(tenantId);
                if (params != null && Boolean.TRUE.equals(params.getOverrideTrendzName())) {
                    return ADVANCED_ANALYTICS_NAME;
                }
            }
        } catch (Exception e) {
            log.debug("[{}] Failed to resolve the white-labeled Trendz name", tenantId, e);
        }
        return TRENDZ_NAME;
    }

    private boolean hasTemplate(Path solutionDir) {
        return Files.exists(solutionDir.resolve(TEMPLATE_FILE));
    }

    public void provisionTrendz(SolutionInstallContext ctx) throws ThingsboardException {
        if (!hasTemplate(ctx.getTempDir())) {
            return;
        }
        ctx.setTrendzInstalled(true);

        TrendzSolutionInstallRequest request = new TrendzSolutionInstallRequest(
                ctx.getItemId(), findRequiredVersion(ctx.getTempDir()), toTbIdMap(ctx.getRealIds()),
                JacksonUtil.toJsonNode(ctx.getTempDir().resolve(TEMPLATE_FILE)));
        TrendzSolutionInstallInfo install;
        try {
            install = trendzClient.installTrendzSolution(request, ctx.getUser());
        } catch (ThingsboardException e) {
            throw new ThingsboardException(installFailedMessage(trendzName(ctx.getTenantId())), e, ThingsboardErrorCode.GENERAL);
        }
        if (install == null || install.idMap() == null) {
            log.warn("[{}] Trendz returned no install result for solution {}", ctx.getTenantId(), ctx.getItemId());
            throw new ThingsboardException(installFailedMessage(trendzName(ctx.getTenantId())), ThingsboardErrorCode.GENERAL);
        }
        ctx.getRealIds().putAll(install.idMap());
    }

    public void runTasks(SolutionInstallContext ctx) {
        if (!ctx.isTrendzInstalled()) {
            return;
        }
        User user = ctx.getUser();
        try {
            trendzClient.runTrendzSolution(ctx.getItemId(), user);
            log.debug("[{}][{}] Started Trendz solution {} tasks", user.getTenantId(), user.getId(), ctx.getItemId());
        } catch (Exception e) {
            log.warn("[{}][{}] Failed to start Trendz solution {} tasks", user.getTenantId(), user.getId(), ctx.getItemId(), e);
        }
    }

    public void rollback(SolutionInstallContext ctx) {
        if (ctx.isTrendzInstalled()) {
            delete(ctx.getUser(), ctx.getItemId());
        }
    }

    public void delete(User user, UUID itemId) {
        try {
            trendzClient.deleteTrendzSolution(itemId, user);
        } catch (Exception e) {
            log.warn("[{}] Failed to delete Trendz solution content {}", user.getTenantId(), itemId, e);
        }
    }

    boolean requiresTrendz(Path solutionDir) {
        return hasTemplate(solutionDir) || readSolutionFile(solutionDir).path(REQUIRES_TRENDZ_FIELD).asBoolean(false);
    }

    private String findRequiredVersion(Path solutionDir) {
        String templateVersion = readSolutionFile(solutionDir).path(MIN_TRENDZ_VERSION_FIELD).asText(null);
        if (templateVersion == null) {
            return MIN_TRENDZ_VERSION;
        }
        if (!isValidVersion(templateVersion)) {
            log.warn("Ignoring invalid {} in {}", MIN_TRENDZ_VERSION_FIELD, solutionDir.resolve(SOLUTION_FILE));
            return MIN_TRENDZ_VERSION;
        }
        if (TbVersionUtils.compare(templateVersion, MIN_TRENDZ_VERSION) < 0) {
            return MIN_TRENDZ_VERSION;
        }
        return templateVersion;
    }

    private static JsonNode readSolutionFile(Path solutionDir) {
        Path solutionFile = solutionDir.resolve(SOLUTION_FILE);
        JsonNode solution = Files.exists(solutionFile) ? JacksonUtil.toJsonNode(solutionFile) : null;
        return solution != null ? solution : MissingNode.getInstance();
    }

    public static boolean isValidVersion(String version) {
        return version != null && VERSION_PATTERN.matcher(version).matches();
    }

    private Map<UUID, UUID> toTbIdMap(Map<String, String> realIds) {
        Map<UUID, UUID> tbIdMap = new HashMap<>();
        realIds.forEach((oldId, newId) -> {
            if (isUuid(oldId) && isUuid(newId)) {
                tbIdMap.put(UUID.fromString(oldId), UUID.fromString(newId));
            }
        });
        return tbIdMap;
    }

    private static boolean isUuid(String value) {
        try {
            UUID.fromString(value);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

}
