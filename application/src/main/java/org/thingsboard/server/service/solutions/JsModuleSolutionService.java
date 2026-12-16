// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.solutions;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.thingsboard.server.common.data.DataConstants;
import org.thingsboard.server.common.data.ResourceExportData;
import org.thingsboard.server.common.data.ResourceSubType;
import org.thingsboard.server.common.data.ResourceType;
import org.thingsboard.server.common.data.TbResource;
import org.thingsboard.server.common.data.TbResourceDeleteResult;
import org.thingsboard.server.common.data.TbResourceInfo;
import org.thingsboard.server.common.data.id.TbResourceId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.dao.resource.ResourceService;
import org.thingsboard.server.queue.util.TbCoreComponent;
import org.thingsboard.server.service.solutions.data.SolutionInstallContext;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.stream.Stream;

@TbCoreComponent
@Service
@Slf4j
@RequiredArgsConstructor
public class JsModuleSolutionService {

    private static final String MODULES_DIR = "js_modules";
    private static final String MODULE_EXTENSION = ".js";

    private final ResourceService resourceService;

    public void provisionJsModules(SolutionInstallContext ctx) throws IOException {
        Path modulesDir = ctx.getTempDir().resolve(MODULES_DIR);
        if (!Files.isDirectory(modulesDir)) {
            return;
        }
        List<Path> files;
        try (Stream<Path> list = Files.list(modulesDir)) {
            files = list.filter(file -> file.getFileName().toString().endsWith(MODULE_EXTENSION)).sorted().toList();
        }
        for (Path file : files) {
            String fileName = file.getFileName().toString();
            ResourceExportData exportData = ResourceExportData.builder()
                    .type(ResourceType.JS_MODULE)
                    .subType(ResourceSubType.MODULE)
                    .title(fileName)
                    .fileName(fileName)
                    .resourceKey(fileName)
                    .data(Base64.getEncoder().encodeToString(Files.readAllBytes(file)))
                    .build();
            TbResource resource = provision(ctx, exportData);
            // Dashboards in a template reference js_modules/<file> by the tenant link it would get under its file name.
            putLink(ctx, TbResourceInfo.buildLink(ResourceType.JS_MODULE, false, fileName), resource.getLink());
        }
    }

    public void provisionEmbeddedJsModules(SolutionInstallContext ctx, List<ResourceExportData> resources) {
        if (resources == null) {
            return;
        }
        // Setting newLink makes BaseResourceService.importResources skip these entries when the dashboard is saved,
        // so each module is created once, here, and registered for rollback (pinned by JsModuleSolutionServiceSqlTest).
        for (ResourceExportData resource : resources) {
            if (isEmbeddedJsModule(resource)) {
                resource.setNewLink(provision(ctx, resource).getLink());
                putLink(ctx, resource.getLink(), resource.getNewLink());
            }
        }
    }

    public void deleteJsModule(TenantId tenantId, TbResourceId resourceId) {
        TbResourceDeleteResult result = resourceService.deleteResource(tenantId, resourceId, false);
        if (!result.isSuccess()) {
            log.warn("[{}] JS module {} is kept, it is still referenced: {}", tenantId, resourceId, result.getReferences());
        }
    }

    private TbResource provision(SolutionInstallContext ctx, ResourceExportData exportData) {
        TbResource resource = resourceService.toResource(ctx.getTenantId(), exportData);
        if (resource.getId() == null) {
            resource = resourceService.saveResource(resource);
            ctx.register(resource.getId());
        }
        return resource;
    }

    private static void putLink(SolutionInstallContext ctx, String link, String newLink) {
        if (link != null && !link.equals(newLink)) {
            ctx.getRealIds().put(DataConstants.TB_RESOURCE_PREFIX + link, DataConstants.TB_RESOURCE_PREFIX + newLink);
        }
    }

    private static boolean isEmbeddedJsModule(ResourceExportData resource) {
        return resource.getType() == ResourceType.JS_MODULE && resource.getNewLink() == null && resource.getData() != null;
    }

}
