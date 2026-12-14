// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
package org.thingsboard.server.service.install;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.id.RuleChainId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.rule.RuleChain;
import org.thingsboard.server.common.data.rule.RuleChainMetaData;
import org.thingsboard.server.dao.dashboard.DashboardService;
import org.thingsboard.server.dao.encryptionkey.EncryptionService;
import org.thingsboard.server.dao.group.EntityGroupService;
import org.thingsboard.server.dao.notification.NotificationSettingsService;
import org.thingsboard.server.dao.notification.NotificationTemplateService;
import org.thingsboard.server.dao.oauth2.OAuth2ConfigTemplateService;
import org.thingsboard.server.dao.resource.ImageService;
import org.thingsboard.server.dao.resource.ResourceService;
import org.thingsboard.server.dao.rule.RuleChainService;
import org.thingsboard.server.dao.service.validator.RuleChainDataValidator;
import org.thingsboard.server.dao.settings.AdminSettingsService;
import org.thingsboard.server.dao.tenant.TenantService;
import org.thingsboard.server.dao.usagerecord.ApiLimitService;
import org.thingsboard.server.dao.widget.WidgetTypeService;
import org.thingsboard.server.dao.widget.WidgetsBundleService;
import org.thingsboard.server.dao.wl.WhiteLabelingService;
import org.thingsboard.server.service.install.update.ResourcesUpdater;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.willReturn;

@Slf4j
@SpringBootTest(classes = {InstallScripts.class, RuleChainDataValidator.class})
class InstallScriptsTest {

    private static final String SYSTEM_IMAGE_LINK_PREFIX = "/api/images/system/";
    private static final Pattern SYSTEM_IMAGE_REF_PATTERN = Pattern.compile("tb-image;" + Pattern.quote(SYSTEM_IMAGE_LINK_PREFIX) + "([^\"\\\\]+)");

    @MockitoBean
    RuleChainService ruleChainService;
    @MockitoBean
    DashboardService dashboardService;
    @MockitoBean
    WidgetTypeService widgetTypeService;
    @MockitoBean
    WidgetsBundleService widgetsBundleService;
    @MockitoBean
    AdminSettingsService adminSettingsService;
    @MockitoBean
    EntityGroupService entityGroupService;
    @MockitoBean
    OAuth2ConfigTemplateService oAuth2TemplateService;
    @MockitoBean
    ResourceService resourceService;
    @MockitoBean
    WhiteLabelingService whiteLabelingService;
    @MockitoBean
    ImageService imageService;
    @MockitoBean
    NotificationSettingsService notificationSettingsService;
    @MockitoBean
    NotificationTemplateService notificationTemplateService;
    @MockitoBean
    ResourcesUpdater resourcesUpdater;
    @MockitoBean
    EncryptionService encryptionService;
    @MockitoSpyBean
    InstallScripts installScripts;

    @MockitoBean
    TenantService tenantService;
    @MockitoBean
    ApiLimitService apiLimitService;
    @MockitoSpyBean
    RuleChainDataValidator ruleChainValidator;
    TenantId tenantId = TenantId.fromUUID(UUID.fromString("9ef79cdf-37a8-4119-b682-2e7ed4e018da"));

    @BeforeEach
    void setUp() {
        willReturn(true).given(tenantService).tenantExists(tenantId);
        willReturn(true).given(apiLimitService).checkEntitiesLimit(any(), any());
    }

    @Test
    void testDefaultRuleChainsTemplates() {
        Path dir = installScripts.getTenantRuleChainsDir();
        installScripts.findRuleChainsFromPath(dir)
                .forEach(this::validateRuleChainTemplate);
    }

    @Test
    void testRootTenantRuleChainTemplate() {
        validateRuleChainTemplate(installScripts.getRootTenantRuleChainFile());
    }

    @Test
    void testDefaultEdgeRuleChainsTemplates() {
        Path dir = installScripts.getEdgeRuleChainsDir();
        installScripts.findRuleChainsFromPath(dir)
                .forEach(this::validateRuleChainTemplate);
    }

    @Test
    void testDeviceProfileDefaultRuleChainTemplate() {
        validateRuleChainTemplate(installScripts.getDeviceProfileDefaultRuleChainTemplateFilePath());
    }

    @Test
    void testSystemWidgetImageReferencesHaveResources() throws IOException {
        List<Path> files = Stream.concat(listJsonFiles(installScripts.getWidgetTypesDir()), listJsonFiles(installScripts.getWidgetBundlesDir())).toList();
        assertThat(files).isNotEmpty();

        Set<String> shippedKeys = new HashSet<>();
        for (Path file : files) {
            collectImageResourceKeys(JacksonUtil.toJsonNode(file.toFile()), shippedKeys);
        }
        Path dataDir = Path.of(installScripts.getDataDir());
        shippedKeys.addAll(listFileNames(dataDir.resolve(InstallScripts.RESOURCES_DIR).resolve("images")));
        shippedKeys.addAll(listFileNames(dataDir.resolve(InstallScripts.JSON_DIR).resolve(InstallScripts.SYSTEM_DIR).resolve(InstallScripts.SCADA_SYMBOLS_DIR)));

        Set<String> missing = new TreeSet<>();
        for (Path file : files) {
            Matcher matcher = SYSTEM_IMAGE_REF_PATTERN.matcher(Files.readString(file));
            while (matcher.find()) {
                if (!shippedKeys.contains(matcher.group(1))) {
                    missing.add(file.getFileName() + ": " + SYSTEM_IMAGE_LINK_PREFIX + matcher.group(1));
                }
            }
        }
        assertThat(missing).as("system image references without a shipped image resource").isEmpty();
    }

    private static Stream<Path> listJsonFiles(Path dir) throws IOException {
        try (Stream<Path> files = Files.list(dir)) {
            return files.filter(path -> path.toString().endsWith(InstallScripts.JSON_EXT)).toList().stream();
        }
    }

    private static Set<String> listFileNames(Path dir) throws IOException {
        Set<String> names = new HashSet<>();
        if (Files.isDirectory(dir)) {
            try (Stream<Path> files = Files.list(dir)) {
                files.forEach(path -> names.add(path.getFileName().toString()));
            }
        }
        return names;
    }

    private static void collectImageResourceKeys(JsonNode node, Set<String> keys) {
        if (node.isObject()) {
            JsonNode resources = node.get("resources");
            if (resources != null && resources.isArray()) {
                for (JsonNode resource : resources) {
                    String link = resource.path("link").asText("");
                    if ("IMAGE".equals(resource.path("type").asText()) && link.startsWith(SYSTEM_IMAGE_LINK_PREFIX)) {
                        keys.add(link.substring(SYSTEM_IMAGE_LINK_PREFIX.length()));
                    }
                }
            }
        }
        if (node.isContainerNode()) {
            node.forEach(child -> collectImageResourceKeys(child, keys));
        }
    }

    private void validateRuleChainTemplate(Path templateFilePath) {
        log.warn("validateRuleChainTemplate {}", templateFilePath);
        JsonNode ruleChainJson = JacksonUtil.toJsonNode(templateFilePath.toFile());

        RuleChain ruleChain = JacksonUtil.treeToValue(ruleChainJson.get("ruleChain"), RuleChain.class);
        ruleChain.setTenantId(tenantId);
        ruleChainValidator.validate(ruleChain, RuleChain::getTenantId);
        ruleChain.setId(new RuleChainId(UUID.randomUUID()));

        RuleChainMetaData ruleChainMetaData = JacksonUtil.treeToValue(ruleChainJson.get("metadata"), RuleChainMetaData.class);
        ruleChainMetaData.setRuleChainId(ruleChain.getId());
        List<Throwable> throwables = RuleChainDataValidator.validateMetaData(ruleChainMetaData);

        assertThat(throwables).as("templateFilePath " + templateFilePath)
                .containsExactlyInAnyOrderElementsOf(Collections.emptyList());
    }

}
