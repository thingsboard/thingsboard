// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.solutions;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.common.util.TbVersionUtils;
import org.thingsboard.server.common.data.User;
import org.thingsboard.server.common.data.exception.ThingsboardErrorCode;
import org.thingsboard.server.common.data.exception.ThingsboardException;
import org.thingsboard.server.common.data.trendz.TrendzSolutionInstallInfo;
import org.thingsboard.server.common.data.trendz.TrendzSolutionInstallRequest;
import org.thingsboard.server.queue.util.TbCoreComponent;
import org.thingsboard.server.service.solutions.data.SolutionInstallContext;
import org.thingsboard.server.service.trendz.TrendzClient;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@TbCoreComponent
@Service
@Slf4j
@RequiredArgsConstructor
public class TrendzSolutionService {

    private static final String TEMPLATE_FILE = "trendz/template.json";
    private static final String SOLUTION_FILE = "solution.json";
    private static final String MIN_TRENDZ_VERSION = "1.16.2";
    private static final String MIN_TRENDZ_VERSION_FIELD = "minTrendzVersion";
    static final String TRENDZ_NOT_REACHABLE_MESSAGE =
            "Trendz Analytics is not reachable right now. Ask your System Administrator to check the Trendz connection, then try again.";

    private final TrendzClient trendzClient;

    public Optional<String> validateTrendz(Path solutionDir) {
        Optional<String> version = trendzClient.findTrendzVersion();
        if (version.isEmpty()) {
            return Optional.of(TRENDZ_NOT_REACHABLE_MESSAGE);
        }
        String requiredVersion = findRequiredVersion(solutionDir);
        if (TbVersionUtils.compare(version.get(), requiredVersion) < 0) {
            log.warn("Trendz {} is older than {}, required by the solution template", version.get(), requiredVersion);
            return Optional.of(outdatedMessage(requiredVersion));
        }
        return Optional.empty();
    }

    static String outdatedMessage(String requiredVersion) {
        return "This solution template needs Trendz Analytics " + requiredVersion + " or newer. Ask your System Administrator to upgrade Trendz.";
    }

    public boolean hasTemplate(Path solutionDir) {
        return Files.exists(solutionDir.resolve(TEMPLATE_FILE));
    }

    public void provisionTrendz(SolutionInstallContext ctx) throws ThingsboardException {
        if (!hasTemplate(ctx.getTempDir())) {
            return;
        }
        ctx.setHasTrendzEntities(true);

        TrendzSolutionInstallRequest request = new TrendzSolutionInstallRequest(
                ctx.getItemId(), findRequiredVersion(ctx.getTempDir()), toTbIdMap(ctx.getRealIds()),
                JacksonUtil.toJsonNode(ctx.getTempDir().resolve(TEMPLATE_FILE)));
        TrendzSolutionInstallInfo install = trendzClient.installTrendzSolution(request, ctx.getUser());
        if (install == null || install.idMap() == null) {
            throw new ThingsboardException("Trendz returned no install result", ThingsboardErrorCode.GENERAL);
        }
        ctx.getRealIds().putAll(install.idMap());
    }

    public void runTasks(SolutionInstallContext ctx) {
        if (!ctx.isHasTrendzEntities()) {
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
        if (ctx.isHasTrendzEntities()) {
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

    private String findRequiredVersion(Path solutionDir) {
        Path solutionFile = solutionDir.resolve(SOLUTION_FILE);
        if (!Files.exists(solutionFile)) {
            return MIN_TRENDZ_VERSION;
        }
        String templateVersion = JacksonUtil.toJsonNode(solutionFile).path(MIN_TRENDZ_VERSION_FIELD).asText(null);
        if (templateVersion == null || TbVersionUtils.compare(templateVersion, MIN_TRENDZ_VERSION) < 0) {
            return MIN_TRENDZ_VERSION;
        }
        return templateVersion;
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
