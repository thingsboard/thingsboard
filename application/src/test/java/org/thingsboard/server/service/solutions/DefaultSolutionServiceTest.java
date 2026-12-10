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
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.thingsboard.server.common.data.Customer;
import org.thingsboard.server.common.data.DashboardInfo;
import org.thingsboard.server.common.data.Device;
import org.thingsboard.server.common.data.DeviceProfile;
import org.thingsboard.server.common.data.EntityType;
import org.thingsboard.server.common.data.asset.Asset;
import org.thingsboard.server.common.data.asset.AssetProfile;
import org.thingsboard.server.common.data.edge.Edge;
import org.thingsboard.server.common.data.group.EntityGroup;
import org.thingsboard.server.common.data.id.EntityGroupId;
import org.thingsboard.server.common.data.User;
import org.thingsboard.server.common.data.edge.EdgeProfile;
import org.thingsboard.server.common.data.id.EdgeProfileId;
import org.thingsboard.server.common.data.id.RuleChainId;
import org.thingsboard.server.common.data.id.TenantId;
import org.springframework.test.util.ReflectionTestUtils;
import org.thingsboard.server.dao.edge.EdgeProfileService;
import org.thingsboard.server.service.entitiy.edge.profile.TbEdgeProfileService;
import org.thingsboard.server.service.solutions.data.SolutionInstallContext;
import org.thingsboard.server.service.solutions.data.definition.EdgeDefinition;
import org.thingsboard.server.common.data.role.Role;
import org.thingsboard.server.common.data.rule.RuleChain;
import org.thingsboard.server.common.data.rule.RuleChainType;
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
import org.thingsboard.server.service.solutions.data.SolutionValidationResult;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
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
    private static final int LISTED_NAMES_PER_TYPE = 10;
    private static final String TRUNCATION_NOTE = "Only the first " + LISTED_NAMES_PER_TYPE
            + " names of each type are listed. The rest are reported the next time the template is installed.";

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
    private EdgeProfileService edgeProfileService;
    @Mock
    private TbEdgeProfileService tbEdgeProfileService;
    @Mock
    private SubscriptionService subscriptionService;

    @InjectMocks
    private DefaultSolutionService service;

    @TempDir
    private Path tempDir;

    @Test
    void testSolutionEdgeNamedAfterAProfileInUseGetsAProfileOfItsOwn() throws Exception {
        User user = new User();
        RuleChainId newRoot = new RuleChainId(UUID.randomUUID());
        EdgeProfile inUse = edgeProfile("default", new RuleChainId(UUID.randomUUID()));
        EdgeProfile ownProfile = edgeProfile("default (2)", null);
        when(edgeProfileService.findEdgeProfileByName(tenantId, "default")).thenReturn(inUse);
        when(edgeProfileService.findEdgeProfileByName(tenantId, "default (2)")).thenReturn(null);
        when(edgeProfileService.findOrCreateEdgeProfile(tenantId, "default (2)")).thenReturn(ownProfile);
        when(tbEdgeProfileService.setRootRuleChain(ownProfile, newRoot, user)).thenReturn(ownProfile);
        // no type at all: the edge name alone decides the profile, and it happens to name the tenant default
        EdgeDefinition definition = new EdgeDefinition();
        definition.setName("default");

        SolutionInstallContext ctx = installContext(user);

        EdgeProfile result = ReflectionTestUtils.invokeMethod(service, "getEdgeProfileWithRootRuleChain",
                ctx, definition, newRoot, user);

        assertThat(result).isEqualTo(ownProfile);
        verify(tbEdgeProfileService, never()).setRootRuleChain(eq(inUse), any(), any());
        assertThat(ctx.getCreatedEntitiesList()).containsExactly(ownProfile.getId());
    }

    @Test
    void testSolutionEdgeWhoseTypeAndNameAreBothInUseGetsASuffixedProfile() throws Exception {
        User user = new User();
        RuleChainId newRoot = new RuleChainId(UUID.randomUUID());
        EdgeProfile typeProfile = edgeProfile("gateway", new RuleChainId(UUID.randomUUID()));
        EdgeProfile nameProfile = edgeProfile("default", new RuleChainId(UUID.randomUUID()));
        EdgeProfile ownProfile = edgeProfile("default (2)", null);
        when(edgeProfileService.findEdgeProfileByName(tenantId, "gateway")).thenReturn(typeProfile);
        when(edgeProfileService.findEdgeProfileByName(tenantId, "default")).thenReturn(nameProfile);
        when(edgeProfileService.findEdgeProfileByName(tenantId, "default (2)")).thenReturn(null);
        when(edgeProfileService.findOrCreateEdgeProfile(tenantId, "default (2)")).thenReturn(ownProfile);
        when(tbEdgeProfileService.setRootRuleChain(ownProfile, newRoot, user)).thenReturn(ownProfile);
        EdgeDefinition definition = new EdgeDefinition();
        definition.setName("default");
        definition.setType("gateway");

        EdgeProfile result = ReflectionTestUtils.invokeMethod(service, "getEdgeProfileWithRootRuleChain",
                installContext(user), definition, newRoot, user);

        assertThat(result).isEqualTo(ownProfile);
        verify(tbEdgeProfileService, never()).setRootRuleChain(eq(typeProfile), any(), any());
        verify(tbEdgeProfileService, never()).setRootRuleChain(eq(nameProfile), any(), any());
    }

    @Test
    void testSolutionEdgeOnAnExistingProfileLeavesThatProfileToTheUser() throws Exception {
        User user = new User();
        RuleChainId root = new RuleChainId(UUID.randomUUID());
        EdgeProfile existing = edgeProfile("gateway", root);
        when(edgeProfileService.findEdgeProfileByName(tenantId, "gateway")).thenReturn(existing);
        when(edgeProfileService.findOrCreateEdgeProfile(tenantId, "gateway")).thenReturn(existing);
        EdgeDefinition definition = new EdgeDefinition();
        definition.setName("Main edge");
        definition.setType("gateway");
        SolutionInstallContext ctx = installContext(user);

        EdgeProfile result = ReflectionTestUtils.invokeMethod(service, "getEdgeProfileWithRootRuleChain",
                ctx, definition, root, user);

        assertThat(result).isEqualTo(existing);
        assertThat(ctx.getCreatedEntitiesList()).isEmpty();
    }

    @Test
    void testUninstallDeletesTheEdgeProfileTheSolutionCreated() {
        EdgeProfileId profileId = new EdgeProfileId(UUID.randomUUID());

        ReflectionTestUtils.invokeMethod(service, "deleteEntity", tenantId, profileId, new User());

        verify(edgeProfileService).deleteEdgeProfile(tenantId, profileId);
    }

    private SolutionInstallContext installContext(User user) {
        return new SolutionInstallContext(tenantId, "solution", tempDir, user, null);
    }

    private EdgeProfile edgeProfile(String name, RuleChainId root) {
        EdgeProfile profile = new EdgeProfile(new EdgeProfileId(UUID.randomUUID()));
        profile.setName(name);
        profile.setRootRuleChainId(root);
        return profile;
    }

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

        SolutionValidationResult result = service.validateSolution(tenantId, tempDir);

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

        SolutionValidationResult result = service.validateSolution(tenantId, tempDir);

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

        SolutionValidationResult result = service.validateSolution(tenantId, tempDir);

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

        SolutionValidationResult result = service.validateSolution(tenantId, tempDir);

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

        SolutionValidationResult result = service.validateSolution(tenantId, tempDir);

        assertThat(result.getConflictReport().lines().toList()).contains("- **Device**: 'Sensor'");
        verify(deviceService, times(1)).findDeviceByTenantIdAndName(tenantId, "Sensor");
    }

    @Test
    void testValidateSolutionSkipsRuleChainsWithoutAResolvableName() throws IOException {
        writeEntitiesFile("rule_chains.json", "[{\"name\": \"No file\", \"file\": \"missing.json\"}," +
                "{\"name\": \"No name inside\", \"file\": \"nameless.json\"}]");
        writeFile("rule_chains/nameless.json", "{\"ruleChain\": {}}");

        assertThat(service.validateSolution(tenantId, tempDir).isPassed()).isTrue();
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

        SolutionValidationResult result = service.validateSolution(tenantId, tempDir);

        assertThat(result.getConflictReport().lines().toList()).contains("- **Rule chain**: 'Edge chain'");
    }

    @Test
    void testValidateSolutionTreatsAJsonNullFileAsEmpty() throws IOException {
        writeEntitiesFile("devices.json", "null");

        assertThat(service.validateSolution(tenantId, tempDir).isPassed()).isTrue();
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

        SolutionValidationResult result = service.validateSolution(tenantId, tempDir);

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

        SolutionValidationResult result = service.validateSolution(tenantId, tempDir);

        assertThat(result.getConflictReport().lines().toList()).contains("- **Device profile**: 'Sensor profile'");
        verify(deviceProfileService, times(1)).findDeviceProfileByName(tenantId, "Sensor profile");
    }

    @Test
    void testValidateSolutionWithoutConflicts() throws IOException {
        writeEntitiesFile("devices.json", "[{\"name\": \"New device\"}]");
        when(deviceService.findDeviceByTenantIdAndName(tenantId, "New device")).thenReturn(null);

        assertThat(service.validateSolution(tenantId, tempDir).isPassed()).isTrue();
    }

    @Test
    void testValidateSolutionWithoutEntityFiles() {
        assertThat(service.validateSolution(tenantId, tempDir).isPassed()).isTrue();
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

        SolutionValidationResult result = service.validateSolution(tenantId, tempDir);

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

        SolutionValidationResult result = service.validateSolution(tenantId, tempDir);

        assertThat(result.isPassed()).isFalse();
        assertThat(result.getConflictReport().lines().toList())
                .contains("- **Entity Group**: 'Tenant group' (Type: " + groupType.getNormalName() + ", Owner: Tenant)");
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
