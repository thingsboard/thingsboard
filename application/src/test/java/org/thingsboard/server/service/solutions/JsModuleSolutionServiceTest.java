// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.solutions;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.thingsboard.server.common.data.ResourceExportData;
import org.thingsboard.server.common.data.ResourceType;
import org.thingsboard.server.common.data.TbResource;
import org.thingsboard.server.common.data.TbResourceDeleteResult;
import org.thingsboard.server.common.data.User;
import org.thingsboard.server.common.data.id.TbResourceId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.id.UserId;
import org.thingsboard.server.dao.resource.ResourceService;
import org.thingsboard.server.service.solutions.data.SolutionInstallContext;
import org.thingsboard.server.service.solutions.data.solution.TenantSolutionTemplateInstructions;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class JsModuleSolutionServiceTest {

    private static final String MODULE = "export const answer = 42;";

    private final TenantId tenantId = TenantId.fromUUID(UUID.randomUUID());

    @Mock
    private ResourceService resourceService;

    @InjectMocks
    private JsModuleSolutionService service;

    @TempDir
    private Path tempDir;

    private SolutionInstallContext ctx;

    @BeforeEach
    void setUp() throws IOException {
        User user = new User(new UserId(UUID.randomUUID()));
        user.setTenantId(tenantId);
        ctx = new SolutionInstallContext(tenantId, "vibration", UUID.randomUUID(), tempDir, user, new TenantSolutionTemplateInstructions());
        Files.createDirectories(tempDir.resolve("js_modules"));
        Files.writeString(tempDir.resolve("js_modules/vib50.js"), MODULE);
    }

    @Test
    void testProvisionJsModulesCreatesRegistersAndLinksTheModule() throws IOException {
        TbResource created = module(null, "vib50_1.js");
        when(resourceService.toResource(eq(tenantId), any())).thenReturn(module(null, "vib50.js"));
        when(resourceService.saveResource(any())).thenAnswer(invocation -> {
            created.setId(new TbResourceId(UUID.randomUUID()));
            return created;
        });

        service.provisionJsModules(ctx);

        ArgumentCaptor<ResourceExportData> captor = ArgumentCaptor.forClass(ResourceExportData.class);
        verify(resourceService).toResource(eq(tenantId), captor.capture());
        assertThat(captor.getValue().getResourceKey()).isEqualTo("vib50.js");
        assertThat(new String(Base64.getDecoder().decode(captor.getValue().getData()), StandardCharsets.UTF_8)).isEqualTo(MODULE);
        assertThat(ctx.getCreatedEntitiesList()).containsExactly(created.getId());
        assertThat(ctx.getRealIds()).containsEntry("tb-resource;/api/resource/js_module/tenant/vib50.js", "tb-resource;/api/resource/js_module/tenant/vib50_1.js");
    }

    @Test
    void testProvisionJsModulesReusesAnIdenticalModuleWithoutRegisteringIt() throws IOException {
        TbResource existing = module(new TbResourceId(UUID.randomUUID()), "shared.js");
        when(resourceService.toResource(eq(tenantId), any())).thenReturn(existing);

        service.provisionJsModules(ctx);

        verify(resourceService, never()).saveResource(any());
        assertThat(ctx.getCreatedEntitiesList()).isEmpty();
        assertThat(ctx.getRealIds()).containsEntry("tb-resource;/api/resource/js_module/tenant/vib50.js", "tb-resource;/api/resource/js_module/tenant/shared.js");
    }

    @Test
    void testProvisionEmbeddedJsModulesCreatesRegistersAndLinksAModuleEmbeddedInTheDashboard() {
        TbResource created = module(null, "utils.js");
        when(resourceService.toResource(eq(tenantId), any())).thenReturn(created);
        when(resourceService.saveResource(any())).thenAnswer(invocation -> {
            created.setId(new TbResourceId(UUID.randomUUID()));
            return created;
        });
        ResourceExportData embedded = ResourceExportData.builder()
                .type(ResourceType.JS_MODULE)
                .link("/api/resource/js_module/system/utils.js")
                .data(Base64.getEncoder().encodeToString(MODULE.getBytes(StandardCharsets.UTF_8)))
                .build();

        service.provisionEmbeddedJsModules(ctx, List.of(embedded));

        assertThat(embedded.getNewLink()).isEqualTo("/api/resource/js_module/tenant/utils.js");
        assertThat(ctx.getCreatedEntitiesList()).containsExactly(created.getId());
        assertThat(ctx.getRealIds()).containsEntry("tb-resource;/api/resource/js_module/system/utils.js", "tb-resource;/api/resource/js_module/tenant/utils.js");
    }

    @Test
    void testProvisionJsModulesDoesNothingWithoutAJsModulesDirectory() throws IOException {
        Files.delete(tempDir.resolve("js_modules/vib50.js"));
        Files.delete(tempDir.resolve("js_modules"));

        service.provisionJsModules(ctx);

        verifyNoInteractions(resourceService);
        assertThat(ctx.getRealIds()).isEmpty();
    }

    @Test
    void testProvisionEmbeddedJsModulesReusesAnIdenticalModuleWithoutRegisteringIt() {
        TbResource existing = module(new TbResourceId(UUID.randomUUID()), "shared.js");
        when(resourceService.toResource(eq(tenantId), any())).thenReturn(existing);
        ResourceExportData embedded = embedded("/api/resource/js_module/system/utils.js");

        service.provisionEmbeddedJsModules(ctx, List.of(embedded));

        verify(resourceService, never()).saveResource(any());
        assertThat(ctx.getCreatedEntitiesList()).isEmpty();
        assertThat(embedded.getNewLink()).isEqualTo("/api/resource/js_module/tenant/shared.js");
        assertThat(ctx.getRealIds()).containsEntry("tb-resource;/api/resource/js_module/system/utils.js", "tb-resource;/api/resource/js_module/tenant/shared.js");
    }

    @Test
    void testProvisionEmbeddedJsModulesSkipsWhatIsNotAnEmbeddedJsModule() {
        ResourceExportData image = embedded("/api/images/tenant/logo.png");
        image.setType(ResourceType.IMAGE);
        ResourceExportData alreadyImported = embedded("/api/resource/js_module/system/imported.js");
        alreadyImported.setNewLink("/api/resource/js_module/tenant/imported.js");
        ResourceExportData withoutData = embedded("/api/resource/js_module/system/referenced.js");
        withoutData.setData(null);

        service.provisionEmbeddedJsModules(ctx, null);
        service.provisionEmbeddedJsModules(ctx, List.of(image, alreadyImported, withoutData));

        verifyNoInteractions(resourceService);
        assertThat(ctx.getCreatedEntitiesList()).isEmpty();
        assertThat(ctx.getRealIds()).isEmpty();
    }

    @Test
    void testDeleteJsModuleDoesNotForceTheDelete() {
        TbResourceId resourceId = new TbResourceId(UUID.randomUUID());
        when(resourceService.deleteResource(tenantId, resourceId, false)).thenReturn(TbResourceDeleteResult.builder().success(false).build());

        service.deleteJsModule(tenantId, resourceId);

        verify(resourceService).deleteResource(tenantId, resourceId, false);
    }

    private static ResourceExportData embedded(String link) {
        return ResourceExportData.builder()
                .type(ResourceType.JS_MODULE)
                .link(link)
                .data(Base64.getEncoder().encodeToString(MODULE.getBytes(StandardCharsets.UTF_8)))
                .build();
    }

    private TbResource module(TbResourceId id, String key) {
        TbResource resource = new TbResource();
        resource.setId(id);
        resource.setTenantId(tenantId);
        resource.setResourceType(ResourceType.JS_MODULE);
        resource.setResourceKey(key);
        return resource;
    }

}
