// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
package org.thingsboard.server.service.solutions;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.thingsboard.server.common.data.Customer;
import org.thingsboard.server.common.data.Dashboard;
import org.thingsboard.server.common.data.DashboardInfo;
import org.thingsboard.server.common.data.Device;
import org.thingsboard.server.common.data.DeviceProfile;
import org.thingsboard.server.common.data.EntityType;
import org.thingsboard.server.common.data.asset.Asset;
import org.thingsboard.server.common.data.asset.AssetProfile;
import org.thingsboard.server.common.data.edge.Edge;
import org.thingsboard.server.common.data.group.EntityGroup;
import org.thingsboard.server.common.data.id.DashboardId;
import org.thingsboard.server.common.data.id.EntityGroupId;
import org.thingsboard.server.common.data.id.TbResourceId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.id.UserId;
import org.thingsboard.server.common.data.iot_hub.SolutionTemplateInstalledItemDescriptor;
import org.thingsboard.server.common.data.role.Role;
import org.thingsboard.server.common.data.rule.RuleChain;
import org.thingsboard.server.common.data.rule.RuleChainType;
import org.thingsboard.server.common.data.subscription.SubscriptionEntry;
import org.thingsboard.server.common.data.subscription.SubscriptionErrorCode;
import org.thingsboard.server.common.data.subscription.SubscriptionException;
import org.thingsboard.server.dao.asset.AssetProfileService;
import org.thingsboard.server.dao.asset.AssetService;
import org.thingsboard.server.dao.customer.CustomerService;
import org.thingsboard.server.dao.dashboard.DashboardService;
import org.thingsboard.server.dao.device.DeviceProfileService;
import org.thingsboard.server.dao.device.DeviceService;
import org.thingsboard.server.dao.edge.EdgeService;
import org.thingsboard.server.dao.group.EntityGroupService;
import org.thingsboard.server.dao.role.RoleService;
import org.thingsboard.server.dao.rule.RuleChainService;
import org.thingsboard.server.dao.subscription.SubscriptionService;
import org.thingsboard.server.exception.TrendzUnavailableException;
import org.thingsboard.server.exception.TrendzUnavailableReason;
import org.thingsboard.server.service.security.model.SecurityUser;
import org.thingsboard.server.service.solutions.data.SolutionInstallContext;
import org.thingsboard.server.service.solutions.data.SolutionValidationResult;
import org.thingsboard.server.service.solutions.data.solution.SolutionInstallResponse;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DefaultSolutionServiceTest {

    private static final String CONFLICTS_INTRO =
            "Some entities of the solution template already exist. Rename or delete them and install the template again:";
    // mirrors DefaultSolutionService.MAX_LISTED_NAMES_PER_TYPE and the note that goes with it
    private static final UUID ITEM_ID = UUID.fromString("5b1a3c2e-1111-4a6b-9c1d-000000000001");
    private static final int LISTED_NAMES_PER_TYPE = 10;
    private static final String TRUNCATION_NOTE = "Only the first " + LISTED_NAMES_PER_TYPE
            + " names of each type are listed. The rest are reported the next time the template is installed.";
    private static final TrendzUnavailableException TRENDZ_PROBLEM = new TrendzUnavailableException(
            "Trendz Analytics is not reachable right now.", TrendzUnavailableReason.UNREACHABLE, "1.16.2");

    private final TenantId tenantId = TenantId.fromUUID(UUID.randomUUID());

    @Mock
    private CustomerService customerService;
    @Mock
    private DeviceService deviceService;
    @Mock
    private AssetService assetService;
    @Mock
    private DashboardService dashboardService;
    @Mock
    private EntityGroupService entityGroupService;
    @Mock
    private RoleService roleService;
    @Mock
    private RuleChainService ruleChainService;
    @Mock
    private EdgeService edgeService;
    @Mock
    private DeviceProfileService deviceProfileService;
    @Mock
    private AssetProfileService assetProfileService;
    @Mock
    private SubscriptionService subscriptionService;
    @Mock
    private TrendzSolutionService trendzSolutionService;
    @Mock
    private JsModuleSolutionService jsModuleSolutionService;

    @InjectMocks
    private DefaultSolutionService service;

    @TempDir
    private Path tempDir;

    @Test
    void testValidateSolutionNamesEveryConflictingEntity() throws IOException {
        writeEntitiesFile("roles.json", "[{\"name\": \"Existing role\"}]");
        writeEntitiesFile("customers.json", "[{\"name\": \"Existing customer\"}, {\"name\": \"Customer $random\"}]");
        writeEntitiesFile("devices.json", "[{\"name\": \"Existing device\"}, {\"name\": \"New device\"}]");
        writeEntitiesFile("assets.json", "[{\"name\": \"Existing asset\"}, {\"name\": \"New asset\"}]");

        Role role = new Role();
        role.setName("Existing role");
        Customer customer = new Customer();
        customer.setTitle("Existing customer");

        when(roleService.findRoleByTenantIdAndName(tenantId, "Existing role")).thenReturn(Optional.of(role));
        when(customerService.findCustomerByTenantIdAndTitle(tenantId, "Existing customer")).thenReturn(Optional.of(customer));
        Asset asset = new Asset();
        asset.setName("Existing asset");
        when(assetService.findAssetByTenantIdAndName(tenantId, "Existing asset")).thenReturn(asset);
        when(assetService.findAssetByTenantIdAndName(tenantId, "New asset")).thenReturn(null);
        when(deviceService.findDeviceByTenantIdAndName(tenantId, "Existing device"))
                .thenReturn(existingDevice("Existing device"));
        when(deviceService.findDeviceByTenantIdAndName(tenantId, "New device")).thenReturn(null);

        SolutionValidationResult result = service.validateSolution(installingUser(), tenantId, tempDir);

        assertThat(result.isPassed()).isFalse();
        assertThat(result.getConflictReport().lines().toList())
                .containsSubsequence(
                        CONFLICTS_INTRO,
                        "- **Role**: 'Existing role'",
                        "- **Customer**: 'Existing customer'",
                        "- **Asset**: 'Existing asset'",
                        "- **Device**: 'Existing device'");
        // the randomized customer title and the entities that do not exist yet are not reported
        assertThat(result.getConflictReport())
                .doesNotContain("Customer $random")
                .doesNotContain("New device")
                .doesNotContain("New asset");
    }

    @Test
    void testValidateSolutionReportsConflictingDashboard() throws IOException {
        writeEntitiesFile("dashboards.json", "[{\"name\": \"Overview\", \"file\": \"overview.json\"}]");

        DashboardInfo dashboard = new DashboardInfo();
        dashboard.setTitle("Overview");
        when(dashboardService.findFirstDashboardInfoByTenantIdAndName(tenantId, "Overview")).thenReturn(dashboard);

        SolutionValidationResult result = service.validateSolution(installingUser(), tenantId, tempDir);

        assertThat(result.isPassed()).isFalse();
        assertThat(result.getConflictReport().lines().toList())
                .containsSubsequence(CONFLICTS_INTRO, "- **Dashboard**: 'Overview'");
    }

    @Test
    void testValidateSolutionUsesTheRuleChainNameFromTheRuleChainFile() throws IOException {
        writeEntitiesFile("rule_chains.json", "[{\"name\": \"Name in the definition\", \"file\": \"rc.json\"}]");
        writeFile("rule_chains/rc.json", "{\"ruleChain\": {\"name\": \"Name the install creates\"}}");

        RuleChain ruleChain = new RuleChain();
        ruleChain.setName("Name the install creates");
        when(ruleChainService.findTenantRuleChainsByTypeAndName(tenantId, RuleChainType.CORE, "Name the install creates"))
                .thenReturn(List.of(ruleChain));

        SolutionValidationResult result = service.validateSolution(installingUser(), tenantId, tempDir);

        assertThat(result.isPassed()).isFalse();
        assertThat(result.getConflictReport().lines().toList())
                .containsSubsequence(CONFLICTS_INTRO, "- **Rule chain**: 'Name the install creates'");
    }

    @Test
    void testValidateSolutionReportsConflictingProfilesAndEdge() throws IOException {
        writeEntitiesFile("device_profiles.json", "[{\"name\": \"thermostat\"}]");
        writeEntitiesFile("asset_profiles.json", "[{\"name\": \"building\"}]");
        writeEntitiesFile("edges.json", "[{\"name\": \"Main edge\"}]");

        DeviceProfile deviceProfile = new DeviceProfile();
        deviceProfile.setName("thermostat");
        AssetProfile assetProfile = new AssetProfile();
        assetProfile.setName("building");
        Edge edge = new Edge();
        edge.setName("Main edge");
        when(deviceProfileService.findDeviceProfileByName(tenantId, "thermostat")).thenReturn(deviceProfile);
        when(assetProfileService.findAssetProfileByName(tenantId, "building")).thenReturn(assetProfile);
        when(edgeService.findEdgeByTenantIdAndName(tenantId, "Main edge")).thenReturn(edge);

        SolutionValidationResult result = service.validateSolution(installingUser(), tenantId, tempDir);

        assertThat(result.isPassed()).isFalse();
        assertThat(result.getConflictReport().lines().toList()).containsSubsequence(
                "- **Device profile**: 'thermostat'",
                "- **Asset profile**: 'building'",
                "- **Edge**: 'Main edge'");
    }

    @Test
    void testValidateSolutionLooksTheSameNameUpOnce() throws IOException {
        writeEntitiesFile("devices.json", "[{\"name\": \"Sensor\"}, {\"name\": \"Sensor\"}]");

        when(deviceService.findDeviceByTenantIdAndName(tenantId, "Sensor")).thenReturn(existingDevice("Sensor"));

        SolutionValidationResult result = service.validateSolution(installingUser(), tenantId, tempDir);

        assertThat(result.getConflictReport().lines().toList()).contains("- **Device**: 'Sensor'");
        verify(deviceService, times(1)).findDeviceByTenantIdAndName(tenantId, "Sensor");
    }

    @Test
    void testValidateSolutionSkipsRuleChainsWithoutAResolvableName() throws IOException {
        writeEntitiesFile("rule_chains.json", "[{\"name\": \"No file\", \"file\": \"missing.json\"}," +
                "{\"name\": \"No name inside\", \"file\": \"nameless.json\"}]");
        writeFile("rule_chains/nameless.json", "{\"ruleChain\": {}}");

        assertThat(service.validateSolution(installingUser(), tenantId, tempDir).isPassed()).isTrue();
        verifyNoInteractions(ruleChainService);
    }

    @Test
    void testValidateSolutionUsesTheRuleChainTypeFromTheRuleChainFile() throws IOException {
        writeEntitiesFile("rule_chains.json", "[{\"name\": \"Edge chain\", \"file\": \"rc.json\"}]");
        writeFile("rule_chains/rc.json", "{\"ruleChain\": {\"name\": \"Edge chain\", \"type\": \"EDGE\"}}");

        RuleChain ruleChain = new RuleChain();
        ruleChain.setName("Edge chain");
        when(ruleChainService.findTenantRuleChainsByTypeAndName(tenantId, RuleChainType.EDGE, "Edge chain"))
                .thenReturn(List.of(ruleChain));

        SolutionValidationResult result = service.validateSolution(installingUser(), tenantId, tempDir);

        assertThat(result.getConflictReport().lines().toList()).contains("- **Rule chain**: 'Edge chain'");
    }

    @Test
    void testValidateSolutionTreatsAJsonNullFileAsEmpty() throws IOException {
        writeEntitiesFile("devices.json", "null");

        assertThat(service.validateSolution(installingUser(), tenantId, tempDir).isPassed()).isTrue();
        verifyNoInteractions(deviceService);
    }

    @ParameterizedTest
    @ValueSource(ints = {LISTED_NAMES_PER_TYPE, LISTED_NAMES_PER_TYPE + 1, LISTED_NAMES_PER_TYPE + 2})
    void testValidateSolutionListsAtMostTenNamesOfAType(int conflictCount) throws IOException {
        List<String> names = IntStream.rangeClosed(1, conflictCount).mapToObj(i -> "Sensor " + i).toList();
        writeEntitiesFile("devices.json", names.stream()
                .map(name -> "{\"name\": \"" + name + "\"}")
                .collect(Collectors.joining(",", "[", "]")));
        names.forEach(name -> when(deviceService.findDeviceByTenantIdAndName(tenantId, name))
                .thenReturn(existingDevice(name)));

        SolutionValidationResult result = service.validateSolution(installingUser(), tenantId, tempDir);

        int hidden = conflictCount - LISTED_NAMES_PER_TYPE;
        String listed = names.stream().limit(LISTED_NAMES_PER_TYPE)
                .map(name -> "'" + name + "'").collect(Collectors.joining(", "));
        assertThat(result.getConflictReport().lines().toList()).contains("- **Device**: " + listed
                + (hidden > 0 ? " and " + hidden + " more (" + conflictCount + " in total)" : ""));
        if (hidden > 0) {
            assertThat(result.getConflictReport()).contains(TRUNCATION_NOTE);
        } else {
            assertThat(result.getConflictReport()).doesNotContain(TRUNCATION_NOTE);
        }
    }

    /**
     * The profile lists are the json file plus every file in the directory of the same name merged into one list, so
     * this is where the same name genuinely can appear twice.
     */
    @Test
    void testValidateSolutionChecksAProfileFromBothSourcesOnce() throws IOException {
        writeEntitiesFile("device_profiles.json", "[{\"name\": \"Sensor profile\"}]");
        writeFile("device_profiles/sensor_profile.json", "{\"name\": \"Sensor profile\"}");

        DeviceProfile profile = new DeviceProfile();
        profile.setName("Sensor profile");
        when(deviceProfileService.findDeviceProfileByName(tenantId, "Sensor profile")).thenReturn(profile);

        SolutionValidationResult result = service.validateSolution(installingUser(), tenantId, tempDir);

        assertThat(result.getConflictReport().lines().toList()).contains("- **Device profile**: 'Sensor profile'");
        verify(deviceProfileService, times(1)).findDeviceProfileByName(tenantId, "Sensor profile");
    }

    @Test
    void testValidateSolutionWithoutConflicts() throws IOException {
        writeEntitiesFile("devices.json", "[{\"name\": \"New device\"}]");
        when(deviceService.findDeviceByTenantIdAndName(tenantId, "New device")).thenReturn(null);

        assertThat(service.validateSolution(installingUser(), tenantId, tempDir).isPassed()).isTrue();
    }

    @Test
    void testValidateSolutionWithoutEntityFiles() {
        assertThat(service.validateSolution(installingUser(), tenantId, tempDir).isPassed()).isTrue();
        verifyNoInteractions(customerService, deviceService, assetService, dashboardService, entityGroupService,
                roleService, ruleChainService, deviceProfileService, assetProfileService, edgeService);
    }

    @Test
    void testValidateSolutionNamesConflictingTenantGroupAndSkipsCustomerGroups() throws IOException {
        writeEntitiesFile("customers.json", "[{\"name\": \"Customer A\"}]");
        writeEntitiesFile("dashboards.json", "[" +
                "{\"name\": \"Tenant dashboard\", \"file\": \"a.json\", \"group\": \"Tenant dashboards\"}," +
                "{\"name\": \"Customer dashboard\", \"file\": \"b.json\", \"customer\": \"Customer A\", \"group\": \"Customer A dashboards\"}," +
                "{\"name\": \"Dashboard without a group\", \"file\": \"c.json\"}]");

        DashboardInfo dashboard = new DashboardInfo();
        dashboard.setTitle("Tenant dashboard");

        when(customerService.findCustomerByTenantIdAndTitle(tenantId, "Customer A")).thenReturn(Optional.empty());
        when(dashboardService.findFirstDashboardInfoByTenantIdAndName(tenantId, "Tenant dashboard")).thenReturn(dashboard);
        when(entityGroupService.findEntityGroupByTypeAndName(tenantId, tenantId, EntityType.DASHBOARD, "Tenant dashboards", false))
                .thenReturn(Optional.of(entityGroup("Tenant dashboards", EntityType.DASHBOARD)));

        SolutionValidationResult result = service.validateSolution(installingUser(), tenantId, tempDir);

        assertThat(result.isPassed()).isFalse();
        assertThat(result.getConflictReport().lines().toList())
                .containsSubsequence(CONFLICTS_INTRO,
                        "- **Dashboard**: 'Tenant dashboard'",
                        // the groups of every type are collected in one pass, so their section comes last
                        "- **Entity Group**: 'Tenant dashboards' (Type: Dashboard, Owner: Tenant)");
        // groups of the customers created by the template are always new, as well as the customers themselves
        verify(entityGroupService, never()).findEntityGroupByTypeAndName(any(), any(), any(), eq("Customer A dashboards"), anyBoolean());
    }

    /**
     * The group type is read from the definition, so every type of entity whose install creates a group has to end up
     * looked up under its own group type - a pairing done by hand would compile just as well.
     */
    @ParameterizedTest
    @CsvSource({"dashboards.json, DASHBOARD", "assets.json, ASSET", "devices.json, DEVICE", "edges.json, EDGE"})
    void testValidateSolutionNamesAConflictingGroupOfEveryTypeItCreates(String fileName, EntityType groupType)
            throws IOException {
        writeEntitiesFile(fileName, "[{\"name\": \"Entity\", \"group\": \"Tenant group\"}]");

        when(entityGroupService.findEntityGroupByTypeAndName(tenantId, tenantId, groupType, "Tenant group", false))
                .thenReturn(Optional.of(entityGroup("Tenant group", groupType)));

        SolutionValidationResult result = service.validateSolution(installingUser(), tenantId, tempDir);

        assertThat(result.isPassed()).isFalse();
        assertThat(result.getConflictReport().lines().toList())
                .contains("- **Entity Group**: 'Tenant group' (Type: " + groupType.getNormalName() + ", Owner: Tenant)");
    }

    @Test
    void testValidateSolutionRefusesWhenTrendzSolutionServiceRefuses() throws IOException {
        writeFile("solution.json", "{\"title\": \"Smart Office\", \"requiresTrendz\": true}");
        doThrow(TRENDZ_PROBLEM).when(trendzSolutionService).validateTrendz(eq(tempDir), any());

        assertThatThrownBy(() -> service.validateSolution(installingUser(), tenantId, tempDir)).isSameAs(TRENDZ_PROBLEM);
    }

    @Test
    void testInstallSolutionProvisionsTrendzBeforeDashboardsAndRunsTasksLast() throws Exception {
        UUID viewOldId = UUID.randomUUID();
        UUID viewNewId = UUID.randomUUID();
        byte[] zip = zip(dashboardSolutionFiles(viewOldId));
        doAnswer(invocation -> {
            SolutionInstallContext ctx = invocation.getArgument(0);
            ctx.getRealIds().put(viewOldId.toString(), viewNewId.toString());
            ctx.setTrendzInstalled(true);
            return null;
        }).when(trendzSolutionService).provisionTrendz(any());
        when(dashboardService.saveDashboard(any(Dashboard.class))).thenAnswer(invocation -> {
            Dashboard dashboard = invocation.getArgument(0);
            dashboard.setId(new DashboardId(UUID.randomUUID()));
            return dashboard;
        });
        when(entityGroupService.findEntityGroupByTypeAndName(eq(tenantId), any(), eq(EntityType.DASHBOARD), eq(EntityGroup.GROUP_ALL_NAME)))
                .thenReturn(Optional.of(entityGroup(EntityGroup.GROUP_ALL_NAME, EntityType.DASHBOARD)));

        SolutionInstallResponse response = service.installSolution(installingUser(), tenantId, ITEM_ID, zip, null);

        assertThat(response.isSuccess()).isTrue();
        assertThat(response.isTrendzInstalled()).isTrue();
        ArgumentCaptor<Dashboard> dashboardCaptor = ArgumentCaptor.forClass(Dashboard.class);
        InOrder inOrder = inOrder(trendzSolutionService, dashboardService);
        inOrder.verify(trendzSolutionService).provisionTrendz(any());
        inOrder.verify(dashboardService).saveDashboard(dashboardCaptor.capture());
        inOrder.verify(trendzSolutionService).runTasks(any());
        assertThat(dashboardCaptor.getValue().getConfiguration().get("trendzViewId").asText()).isEqualTo(viewNewId.toString());
        verify(trendzSolutionService, never()).rollback(any());
    }

    @Test
    void testInstallSolutionFailureRollsTrendzBackAndDoesNotRunTasks() throws Exception {
        byte[] zip = zip(dashboardSolutionFiles(UUID.randomUUID()));
        doAnswer(invocation -> {
            SolutionInstallContext ctx = invocation.getArgument(0);
            ctx.setTrendzInstalled(true);
            return null;
        }).when(trendzSolutionService).provisionTrendz(any());
        when(dashboardService.saveDashboard(any(Dashboard.class))).thenThrow(new IllegalStateException("Dashboard save failed"));

        SolutionInstallResponse response = service.installSolution(installingUser(), tenantId, ITEM_ID, zip, null);

        assertThat(response.isSuccess()).isFalse();
        assertThat(response.getDetails()).isEqualTo("Dashboard save failed");
        ArgumentCaptor<SolutionInstallContext> ctxCaptor = ArgumentCaptor.forClass(SolutionInstallContext.class);
        InOrder inOrder = inOrder(trendzSolutionService);
        inOrder.verify(trendzSolutionService).provisionTrendz(any());
        inOrder.verify(trendzSolutionService).rollback(ctxCaptor.capture());
        assertThat(ctxCaptor.getValue().getItemId()).isEqualTo(ITEM_ID);
        assertThat(ctxCaptor.getValue().isTrendzInstalled()).isTrue();
        verify(trendzSolutionService, never()).runTasks(any());
    }

    @Test
    void testDeleteSolutionDeletesTrendzEntities() throws Exception {
        SecurityUser user = installingUser();
        SolutionTemplateInstalledItemDescriptor descriptor = new SolutionTemplateInstalledItemDescriptor();
        descriptor.setTrendzInstalled(true);

        service.deleteSolution(tenantId, ITEM_ID, descriptor, user);

        verify(trendzSolutionService).delete(user, ITEM_ID);
    }

    @Test
    void testDeleteSolutionLeavesTrendzAloneWhenNothingWasInstalledThere() throws Exception {
        SolutionTemplateInstalledItemDescriptor descriptor = new SolutionTemplateInstalledItemDescriptor();

        service.deleteSolution(tenantId, ITEM_ID, descriptor, installingUser());

        verify(trendzSolutionService, never()).delete(any(), any());
    }

    @Test
    void testDeleteSolutionDeletesItsJsModules() throws Exception {
        TbResourceId moduleId = new TbResourceId(UUID.randomUUID());
        SolutionTemplateInstalledItemDescriptor descriptor = new SolutionTemplateInstalledItemDescriptor();
        descriptor.setCreatedEntityIds(List.of(moduleId));

        service.deleteSolution(tenantId, ITEM_ID, descriptor, installingUser());

        verify(jsModuleSolutionService).deleteJsModule(tenantId, moduleId);
    }

    @Test
    void testUpgradeSolutionRefusedByTrendzDeletesNothing() throws Exception {
        assertUpgradeRefusedBeforeAnythingIsDeleted(
                new TrendzUnavailableException("Trendz is down", TrendzUnavailableReason.UNREACHABLE, "1.16.2"));
    }

    @Test
    void testUpgradeSolutionRefusedByThePlanDeletesNothing() throws Exception {
        assertUpgradeRefusedBeforeAnythingIsDeleted(
                new SubscriptionException("Trendz feature is disabled!", SubscriptionErrorCode.FEATURE_DISABLED, SubscriptionEntry.TRENDZ, 0));
    }

    @Test
    void testUpgradeSolutionDeletesTheInstalledVersionAndThenInstallsTheNewOne() throws Exception {
        SecurityUser user = installingUser();
        TbResourceId oldModuleId = new TbResourceId(UUID.randomUUID());
        SolutionTemplateInstalledItemDescriptor descriptor = new SolutionTemplateInstalledItemDescriptor();
        descriptor.setTrendzInstalled(true);
        descriptor.setCreatedEntityIds(List.of(oldModuleId));
        when(dashboardService.saveDashboard(any(Dashboard.class))).thenAnswer(invocation -> {
            Dashboard dashboard = invocation.getArgument(0);
            dashboard.setId(new DashboardId(UUID.randomUUID()));
            return dashboard;
        });
        when(entityGroupService.findEntityGroupByTypeAndName(eq(tenantId), any(), eq(EntityType.DASHBOARD), eq(EntityGroup.GROUP_ALL_NAME)))
                .thenReturn(Optional.of(entityGroup(EntityGroup.GROUP_ALL_NAME, EntityType.DASHBOARD)));

        SolutionInstallResponse response = service.upgradeSolution(user, tenantId, ITEM_ID, descriptor, zip(dashboardSolutionFiles(UUID.randomUUID())), null);

        assertThat(response.isSuccess()).isTrue();
        InOrder inOrder = inOrder(trendzSolutionService, jsModuleSolutionService, dashboardService);
        inOrder.verify(trendzSolutionService).validateTrendz(any(), eq(user));
        inOrder.verify(trendzSolutionService).delete(user, ITEM_ID);
        inOrder.verify(jsModuleSolutionService).deleteJsModule(tenantId, oldModuleId);
        inOrder.verify(trendzSolutionService).provisionTrendz(any());
        inOrder.verify(dashboardService).saveDashboard(any(Dashboard.class));
    }

    private void assertUpgradeRefusedBeforeAnythingIsDeleted(RuntimeException refusal) throws Exception {
        SecurityUser user = installingUser();
        SolutionTemplateInstalledItemDescriptor descriptor = new SolutionTemplateInstalledItemDescriptor();
        descriptor.setTrendzInstalled(true);
        descriptor.setCreatedEntityIds(List.of(new TbResourceId(UUID.randomUUID())));
        doThrow(refusal).when(trendzSolutionService).validateTrendz(any(), eq(user));
        byte[] zip = zip(dashboardSolutionFiles(UUID.randomUUID()));

        assertThatThrownBy(() -> service.upgradeSolution(user, tenantId, ITEM_ID, descriptor, zip, null)).isSameAs(refusal);

        verify(trendzSolutionService, never()).delete(any(), any());
        verify(trendzSolutionService, never()).provisionTrendz(any());
        verifyNoInteractions(jsModuleSolutionService, dashboardService);
    }

    @Test
    void testCheckInstallAllowedRefusesWhenTrendzSolutionServiceRefuses() throws Exception {
        SecurityUser user = installingUser();
        doThrow(TRENDZ_PROBLEM).when(trendzSolutionService).validateTrendz(any(), eq(user));
        byte[] zip = zip(dashboardSolutionFiles(UUID.randomUUID()));

        assertThatThrownBy(() -> service.checkInstallAllowed(user, tenantId, zip)).isSameAs(TRENDZ_PROBLEM);
        verifyNoInteractions(dashboardService, jsModuleSolutionService);
    }

    private Map<String, String> dashboardSolutionFiles(UUID trendzViewId) {
        Map<String, String> files = new LinkedHashMap<>();
        files.put("solution.json", "{\"title\": \"Smart Office\"}");
        files.put("trendz/template.json", "{}");
        files.put("entities/dashboards.json", "[{\"name\": \"Overview\", \"file\": \"overview.json\", \"main\": true}]");
        files.put("dashboards/overview.json", "{\"configuration\": {\"trendzViewId\": \"" + trendzViewId + "\"}}");
        return files;
    }

    private SecurityUser installingUser() {
        SecurityUser user = new SecurityUser(new UserId(UUID.randomUUID()));
        user.setTenantId(tenantId);
        return user;
    }

    private byte[] zip(Map<String, String> files) throws IOException {
        ReflectionTestUtils.setField(service, "maxArchiveEntryCount", 100);
        ReflectionTestUtils.setField(service, "maxUncompressedEntryBytes", 1024 * 1024L);
        ReflectionTestUtils.setField(service, "maxUncompressedArchiveBytes", 1024 * 1024L);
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

    private EntityGroup entityGroup(String name, EntityType type) {
        EntityGroup entityGroup = new EntityGroup(new EntityGroupId(UUID.randomUUID()));
        entityGroup.setName(name);
        entityGroup.setType(type);
        entityGroup.setOwnerId(tenantId);
        return entityGroup;
    }

    private static Device existingDevice(String name) {
        Device device = new Device();
        device.setName(name);
        return device;
    }

    private void writeFile(String relativePath, String content) throws IOException {
        Path file = tempDir.resolve(relativePath);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }

    private void writeEntitiesFile(String fileName, String content) throws IOException {
        Path entitiesDir = Files.createDirectories(tempDir.resolve("entities"));
        Files.writeString(entitiesDir.resolve(fileName), content);
    }

}
