// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.solutions;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.Dashboard;
import org.thingsboard.server.common.data.ResourceSubType;
import org.thingsboard.server.common.data.ResourceType;
import org.thingsboard.server.common.data.TbResource;
import org.thingsboard.server.common.data.TbResourceInfo;
import org.thingsboard.server.common.data.TbResourceInfoFilter;
import org.thingsboard.server.common.data.iot_hub.SolutionTemplateInstalledItemDescriptor;
import org.thingsboard.server.common.data.page.PageLink;
import org.thingsboard.server.common.data.permission.MergedUserPermissions;
import org.thingsboard.server.common.data.permission.Operation;
import org.thingsboard.server.common.data.permission.Resource;
import org.thingsboard.server.controller.AbstractControllerTest;
import org.thingsboard.server.dao.dashboard.DashboardService;
import org.thingsboard.server.dao.resource.ResourceService;
import org.thingsboard.server.dao.service.DaoSqlTest;
import org.thingsboard.server.service.resource.TbResourceService;
import org.thingsboard.server.service.security.model.SecurityUser;
import org.thingsboard.server.service.security.model.UserPrincipal;
import org.thingsboard.server.service.solutions.data.solution.SolutionInstallResponse;
import org.thingsboard.server.service.trendz.TrendzClient;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;

@DaoSqlTest
public class SolutionInstallSqlTest extends AbstractControllerTest {

    private static final UUID ITEM_ID = UUID.randomUUID();
    private static final String TENANT_MODULE_LINK = "tb-resource;/api/resource/js_module/tenant/";

    @Autowired
    private SolutionService solutionService;
    @Autowired
    private TbResourceService tbResourceService;
    @Autowired
    private ResourceService resourceService;
    @Autowired
    private DashboardService dashboardService;
    @MockitoBean
    private TrendzClient trendzClient;

    @Test
    public void testInstallProvisionsJsModulesAndUninstallDeletesOnlyTheOnesItCreated() throws Exception {
        TbResourceInfo sharedModule = saveModule("shared.js", "export const shared = 1;");
        TbResourceInfo userModule = saveModule("utils.js", "export const mine = 1;");
        SecurityUser user = securityUser();

        SolutionInstallResponse response = solutionService.installSolution(user, tenantId, ITEM_ID, zip(solutionFiles()), null);

        assertThat(response.isSuccess()).as(response.getDetails()).isTrue();
        List<TbResourceInfo> modules = tenantJsModules();
        assertThat(modules).hasSize(4);
        TbResourceInfo templateUtils = findOtherThan(modules, "utils", userModule);
        TbResourceInfo embedded = findOtherThan(modules, "embedded", null);
        assertThat(response.getCreatedEntityIds()).contains(templateUtils.getId(), embedded.getId())
                .doesNotContain(sharedModule.getId(), userModule.getId());

        Dashboard dashboard = dashboardService.findDashboardById(tenantId, response.getDashboardId());
        JsonNode configuration = dashboard.getConfiguration();
        assertThat(configuration.get("utils").asText()).isEqualTo("tb-resource;" + templateUtils.getLink());
        assertThat(configuration.get("shared").asText()).isEqualTo("tb-resource;" + sharedModule.getLink());
        assertThat(configuration.get("embedded").asText()).isEqualTo("tb-resource;" + embedded.getLink());
        assertThat(embedded.getLink()).startsWith("/api/resource/js_module/tenant/");

        SolutionTemplateInstalledItemDescriptor descriptor = new SolutionTemplateInstalledItemDescriptor();
        descriptor.setCreatedEntityIds(response.getCreatedEntityIds());
        solutionService.deleteSolution(tenantId, ITEM_ID, descriptor, user);

        assertThat(tenantJsModules()).extracting(TbResourceInfo::getId)
                .containsExactlyInAnyOrder(sharedModule.getId(), userModule.getId());
        verifyNoInteractions(trendzClient);
    }

    private Map<String, String> solutionFiles() {
        Map<String, String> files = new LinkedHashMap<>();
        files.put("solution.json", "{\"title\": \"JS modules\"}");
        files.put("js_modules/shared.js", "export const shared = 1;");
        files.put("js_modules/utils.js", "export const template = 1;");
        files.put("entities/dashboards.json", "[{\"name\": \"JS modules\", \"file\": \"overview.json\", \"main\": true}]");
        files.put("dashboards/overview.json", JacksonUtil.toString(JacksonUtil.newObjectNode()
                .<ObjectNode>set("configuration", JacksonUtil.newObjectNode()
                        .put("utils", TENANT_MODULE_LINK + "utils.js")
                        .put("shared", TENANT_MODULE_LINK + "shared.js")
                        .put("embedded", "tb-resource;/api/resource/js_module/system/embedded.js"))
                .set("resources", JacksonUtil.valueToTree(List.of(Map.of(
                        "type", "JS_MODULE",
                        "subType", "MODULE",
                        "title", "embedded.js",
                        "fileName", "embedded.js",
                        "resourceKey", "embedded.js",
                        "link", "/api/resource/js_module/system/embedded.js",
                        "data", base64("export const embedded = 1;")))))));
        return files;
    }

    private TbResourceInfo saveModule(String fileName, String source) throws Exception {
        TbResource resource = new TbResource();
        resource.setTenantId(tenantId);
        resource.setResourceType(ResourceType.JS_MODULE);
        resource.setResourceSubType(ResourceSubType.MODULE);
        resource.setTitle(fileName);
        resource.setFileName(fileName);
        resource.setData(source.getBytes(StandardCharsets.UTF_8));
        return tbResourceService.save(resource);
    }

    private List<TbResourceInfo> tenantJsModules() {
        TbResourceInfoFilter filter = TbResourceInfoFilter.builder()
                .tenantId(tenantId)
                .resourceTypes(Set.of(ResourceType.JS_MODULE))
                .build();
        return resourceService.findTenantResourcesByTenantId(filter, new PageLink(100)).getData();
    }

    private static TbResourceInfo findOtherThan(List<TbResourceInfo> modules, String keyPrefix, TbResourceInfo excluded) {
        return modules.stream()
                .filter(module -> module.getResourceKey().startsWith(keyPrefix))
                .filter(module -> excluded == null || !module.getId().equals(excluded.getId()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("No module " + keyPrefix + " in " + modules));
    }

    private SecurityUser securityUser() {
        return new SecurityUser(tenantAdminUser, true, new UserPrincipal(UserPrincipal.Type.USER_NAME, tenantAdminUser.getEmail()),
                new MergedUserPermissions(Map.of(Resource.ALL, Set.of(Operation.ALL)), Collections.emptyMap()));
    }

    private static String base64(String source) {
        return Base64.getEncoder().encodeToString(source.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] zip(Map<String, String> files) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            for (Map.Entry<String, String> file : files.entrySet()) {
                zip.putNextEntry(new ZipEntry(file.getKey()));
                zip.write(file.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

}
