// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.solutions;

import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.Dashboard;
import org.thingsboard.server.common.data.DataConstants;
import org.thingsboard.server.common.data.ResourceExportData;
import org.thingsboard.server.common.data.ResourceSubType;
import org.thingsboard.server.common.data.ResourceType;
import org.thingsboard.server.common.data.TbResourceInfo;
import org.thingsboard.server.common.data.TbResourceInfoFilter;
import org.thingsboard.server.common.data.page.PageLink;
import org.thingsboard.server.controller.AbstractControllerTest;
import org.thingsboard.server.dao.dashboard.DashboardService;
import org.thingsboard.server.dao.resource.ResourceService;
import org.thingsboard.server.dao.service.DaoSqlTest;
import org.thingsboard.server.service.solutions.data.SolutionInstallContext;
import org.thingsboard.server.service.solutions.data.solution.TenantSolutionTemplateInstructions;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@DaoSqlTest
public class JsModuleSolutionServiceSqlTest extends AbstractControllerTest {

    private static final String SYSTEM_LINK = "/api/resource/js_module/system/utils.js";

    @Autowired
    private JsModuleSolutionService jsModuleSolutionService;
    @Autowired
    private DashboardService dashboardService;
    @Autowired
    private ResourceService resourceService;

    @Test
    public void testEmbeddedModuleIsCreatedOnceTrackedAndLinkedWhenTheDashboardIsSaved() throws Exception {
        SolutionInstallContext ctx = new SolutionInstallContext(tenantId, "js-modules", UUID.randomUUID(),
                Files.createTempDirectory("js-modules-"), tenantAdminUser, new TenantSolutionTemplateInstructions());
        ResourceExportData embedded = embeddedModule("export const answer = 42;");
        List<ResourceExportData> resources = List.of(embedded);

        jsModuleSolutionService.provisionEmbeddedJsModules(ctx, resources);
        Dashboard saved = dashboardService.saveDashboard(dashboard(resources));

        List<TbResourceInfo> modules = tenantJsModules();
        assertThat(modules).hasSize(1);
        assertThat(ctx.getCreatedEntitiesList()).containsExactly(modules.get(0).getId());
        assertThat(embedded.getNewLink()).isEqualTo(modules.get(0).getLink());
        Dashboard found = dashboardService.findDashboardById(tenantId, saved.getId());
        assertThat(found.getConfiguration().get("module").asText())
                .isEqualTo(DataConstants.TB_RESOURCE_PREFIX + modules.get(0).getLink());
    }

    @Test
    public void testSaveDashboardDoesNotImportAResourceThatAlreadyHasANewLink() {
        ResourceExportData provisioned = embeddedModule("export const provisioned = true;");
        provisioned.setNewLink("/api/resource/js_module/tenant/provisioned.js");

        dashboardService.saveDashboard(dashboard(List.of(provisioned)));

        assertThat(tenantJsModules()).isEmpty();
        assertThat(provisioned.getNewLink()).isEqualTo("/api/resource/js_module/tenant/provisioned.js");
    }

    private Dashboard dashboard(List<ResourceExportData> resources) {
        Dashboard dashboard = new Dashboard();
        dashboard.setTenantId(tenantId);
        dashboard.setTitle("JS modules");
        dashboard.setConfiguration(JacksonUtil.newObjectNode().put("module", DataConstants.TB_RESOURCE_PREFIX + SYSTEM_LINK));
        dashboard.setResources(resources);
        return dashboard;
    }

    private static ResourceExportData embeddedModule(String source) {
        return ResourceExportData.builder()
                .type(ResourceType.JS_MODULE)
                .subType(ResourceSubType.MODULE)
                .title("utils.js")
                .fileName("utils.js")
                .resourceKey("utils.js")
                .link(SYSTEM_LINK)
                .data(Base64.getEncoder().encodeToString(source.getBytes(StandardCharsets.UTF_8)))
                .build();
    }

    private List<TbResourceInfo> tenantJsModules() {
        TbResourceInfoFilter filter = TbResourceInfoFilter.builder()
                .tenantId(tenantId)
                .resourceTypes(Set.of(ResourceType.JS_MODULE))
                .build();
        return resourceService.findTenantResourcesByTenantId(filter, new PageLink(100)).getData();
    }

}
