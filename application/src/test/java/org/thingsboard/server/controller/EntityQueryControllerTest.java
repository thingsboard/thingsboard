// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
package org.thingsboard.server.controller;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.BooleanNode;
import com.fasterxml.jackson.databind.node.DoubleNode;
import com.fasterxml.jackson.databind.node.IntNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.awaitility.core.ThrowingRunnable;
import org.junit.After;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.ResultActions;
import org.apache.commons.lang3.RandomStringUtils;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.AttributeScope;
import org.thingsboard.server.common.data.Dashboard;
import org.thingsboard.server.common.data.DataConstants;
import org.thingsboard.server.common.data.Device;
import org.thingsboard.server.common.data.EntityType;
import org.thingsboard.server.common.data.StringUtils;
import org.thingsboard.server.common.data.Tenant;
import org.thingsboard.server.common.data.TenantProfile;
import org.thingsboard.server.common.data.User;
import org.thingsboard.server.common.data.alarm.Alarm;
import org.thingsboard.server.common.data.alarm.AlarmSeverity;
import org.thingsboard.server.common.data.asset.Asset;
import org.thingsboard.server.common.data.group.EntityGroup;
import org.thingsboard.server.common.data.id.CustomerId;
import org.thingsboard.server.common.data.id.DeviceId;
import org.thingsboard.server.common.data.id.EntityId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.job.Job;
import org.thingsboard.server.common.data.kv.BaseAttributeKvEntry;
import org.thingsboard.server.common.data.kv.BasicTsKvEntry;
import org.thingsboard.server.common.data.kv.BooleanDataEntry;
import org.thingsboard.server.common.data.kv.DoubleDataEntry;
import org.thingsboard.server.common.data.kv.JsonDataEntry;
import org.thingsboard.server.common.data.kv.LongDataEntry;
import org.thingsboard.server.common.data.kv.StringDataEntry;
import org.thingsboard.server.common.data.page.PageData;
import org.thingsboard.server.common.data.page.PageLink;
import org.thingsboard.server.common.data.permission.GroupPermission;
import org.thingsboard.server.common.data.permission.GroupPermissionInfo;
import org.thingsboard.server.common.data.permission.ShareGroupRequest;
import org.thingsboard.server.common.data.query.AlarmCountQuery;
import org.thingsboard.server.common.data.query.AlarmData;
import org.thingsboard.server.common.data.query.AlarmDataPageLink;
import org.thingsboard.server.common.data.query.AlarmDataQuery;
import org.thingsboard.server.common.data.query.AliasEntityId;
import org.thingsboard.server.common.data.query.AliasEntityIdImpl;
import org.thingsboard.server.common.data.query.AliasEntityType;
import org.thingsboard.server.common.data.query.AvailableEntityKeysV2;
import org.thingsboard.server.common.data.query.AvailableEntityKeysV2.KeyInfo;
import org.thingsboard.server.common.data.query.ComplexFilterPredicate;
import org.thingsboard.server.common.data.query.ComplexOperation;
import org.thingsboard.server.common.data.query.DeviceTypeFilter;
import org.thingsboard.server.common.data.query.DynamicValue;
import org.thingsboard.server.common.data.query.DynamicValueSourceType;
import org.thingsboard.server.common.data.query.EntityCountQuery;
import org.thingsboard.server.common.data.query.EntityData;
import org.thingsboard.server.common.data.query.EntityDataPageLink;
import org.thingsboard.server.common.data.query.EntityDataQuery;
import org.thingsboard.server.common.data.query.EntityDataSortOrder;
import org.thingsboard.server.common.data.query.EntityGroupListFilter;
import org.thingsboard.server.common.data.query.EntityGroupNameFilter;
import org.thingsboard.server.common.data.query.EntityKey;
import org.thingsboard.server.common.data.query.EntityKeyType;
import org.thingsboard.server.common.data.query.EntityKeyValueType;
import org.thingsboard.server.common.data.query.EntityListFilter;
import org.thingsboard.server.common.data.query.EntityTypeFilter;
import org.thingsboard.server.common.data.query.FilterPredicateValue;
import org.thingsboard.server.common.data.query.KeyFilter;
import org.thingsboard.server.common.data.query.NumericFilterPredicate;
import org.thingsboard.server.common.data.query.RelationsQueryFilter;
import org.thingsboard.server.common.data.query.SchedulerEventFilter;
import org.thingsboard.server.common.data.query.SingleEntityFilter;
import org.thingsboard.server.common.data.query.StateEntityOwnerFilter;
import org.thingsboard.server.common.data.query.StringFilterPredicate;
import org.thingsboard.server.common.data.query.TsValue;
import org.thingsboard.server.common.data.queue.QueueStats;
import org.thingsboard.server.common.data.relation.EntityRelation;
import org.thingsboard.server.common.data.relation.EntitySearchDirection;
import org.thingsboard.server.common.data.relation.RelationEntityTypeFilter;
import org.thingsboard.server.common.data.report.ReportInfo;
import org.thingsboard.server.common.data.report.ReportRequest;
import org.thingsboard.server.common.data.report.ReportTemplate;
import org.thingsboard.server.common.data.report.ReportTemplateType;
import org.thingsboard.server.common.data.report.TbReportFormat;
import org.thingsboard.server.common.data.report.configuration.CsvReportTemplateConfig;
import org.thingsboard.server.common.data.report.configuration.PdfReportTemplateConfig;
import org.thingsboard.server.common.data.role.Role;
import org.thingsboard.server.common.data.role.RoleType;
import org.thingsboard.server.common.data.scheduler.MonthlyRepeat;
import org.thingsboard.server.common.data.scheduler.SchedulerEvent;
import org.thingsboard.server.common.data.scheduler.SchedulerRepeat;
import org.thingsboard.server.common.data.security.Authority;
import org.thingsboard.server.common.data.tenant.profile.DefaultTenantProfileConfiguration;
import org.thingsboard.server.common.data.tenant.profile.TenantProfileData;
import org.thingsboard.server.dao.entity.BaseEntityService;
import org.thingsboard.server.dao.queue.QueueStatsService;
import org.thingsboard.server.dao.service.DaoSqlTest;
import org.thingsboard.server.edqs.util.EdqsRocksDb;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DaoSqlTest
@TestPropertySource(properties = {
        "queue.edqs.sync.enabled=true", // only enabling sync
        "queue.edqs.api.supported=false",
})
public class EntityQueryControllerTest extends AbstractControllerTest {

    protected final String CUSTOMER_ADMIN_EMAIL = "testadmincustomer@thingsboard.org";
    protected final String CUSTOMER_ADMIN_PASSWORD = "admincustomer";
    protected final String TEST_CSV_NAME_PATTERN = "csv_report.csv";
    protected final String TEST_PDF_NAME_PATTERN = "pdf_report.pdf";

    private Tenant savedTenant;
    private User tenantAdmin;
    private User savedCustomerAdministrator;

    private Role role;
    private EntityGroup entityGroup;
    private GroupPermission groupPermission;

    @Autowired
    private QueueStatsService queueStatsService;
    @Autowired
    private BaseEntityService baseEntityService;

    @MockitoBean
    private EdqsRocksDb edqsRocksDb;

    @Before
    public void beforeTest() throws Exception {
        loginSysAdmin();

        Tenant tenant = new Tenant();
        tenant.setTitle("My tenant");
        savedTenant = saveTenant(tenant);
        Assert.assertNotNull(savedTenant);

        tenantAdmin = new User();
        tenantAdmin.setAuthority(Authority.TENANT_ADMIN);
        tenantAdmin.setTenantId(savedTenant.getId());
        tenantAdmin.setEmail("tenant2@thingsboard.org");
        tenantAdmin.setFirstName("Joe");
        tenantAdmin.setLastName("Downs");

        tenantAdmin = createUserAndLogin(tenantAdmin, "testPassword1");
    }

    @After
    public void afterTest() throws Exception {
        loginSysAdmin();
        deleteTenant(savedTenant.getId());
    }

    @Before
    public void setup() throws Exception {
        loginTenantAdmin();

        Role role = new Role();
        role.setTenantId(tenantId);
        role.setCustomerId(customerId);
        role.setType(RoleType.GENERIC);
        role.setName("Test customer administrator");
        role.setPermissions(JacksonUtil.toJsonNode("{\"ALL\":[\"ALL\"]}"));

        this.role = doPost("/api/role", role, Role.class);

        EntityGroup entityGroup = new EntityGroup();
        entityGroup.setName("Test customer administrators");
        entityGroup.setType(EntityType.USER);
        entityGroup.setOwnerId(customerId);
        this.entityGroup = doPost("/api/entityGroup", entityGroup, EntityGroup.class);

        GroupPermission groupPermission = new GroupPermission(
                tenantId,
                this.entityGroup.getId(),
                this.role.getId(),
                null,
                null,
                false
        );
        this.groupPermission =
                doPost("/api/groupPermission", groupPermission, GroupPermission.class);
    }

    @Test
    public void testTenantCountEntitiesByQuery() throws Exception {
        List<Device> devices = new ArrayList<>();
        for (int i = 0; i < 97; i++) {
            Device device = new Device();
            device.setName("Device" + i);
            device.setType("default");
            device.setLabel("testLabel" + (int) (Math.random() * 1000));
            devices.add(doPost("/api/device", device, Device.class));
            Thread.sleep(1);
        }
        DeviceTypeFilter filter = new DeviceTypeFilter();
        filter.setDeviceTypes(List.of("default"));
        filter.setDeviceNameFilter("");

        EntityCountQuery countQuery = new EntityCountQuery(filter);
        countByQueryAndCheck(countQuery, 97);

        filter.setDeviceTypes(List.of("unknown"));
        countByQueryAndCheck(countQuery, 0);

        filter.setDeviceTypes(List.of("default"));
        filter.setDeviceNameFilter("Device1");
        countByQueryAndCheck(countQuery, 11);

        EntityListFilter entityListFilter = new EntityListFilter();
        entityListFilter.setEntityType(EntityType.DEVICE);
        entityListFilter.setEntityList(devices.stream().map(Device::getId).map(DeviceId::toString).collect(Collectors.toList()));
        countQuery = new EntityCountQuery(entityListFilter);
        countByQueryAndCheck(countQuery, 97);

        EntityTypeFilter filter2 = new EntityTypeFilter();
        filter2.setEntityType(EntityType.DEVICE);
        countQuery = new EntityCountQuery(filter2);
        countByQueryAndCheck(countQuery, 97);
    }

    @Test
    public void testSysAdminCountEntitiesByQuery() throws Exception {
        loginSysAdmin();

        EntityTypeFilter allDeviceFilter = new EntityTypeFilter();
        allDeviceFilter.setEntityType(EntityType.DEVICE);
        EntityCountQuery query = new EntityCountQuery(allDeviceFilter);
        countByQueryAndCheck(query, 0);

        loginTenantAdmin();

        List<Device> devices = new ArrayList<>();
        String devicePrefix = "Device" + RandomStringUtils.secure().nextAlphabetic(5);
        for (int i = 0; i < 97; i++) {
            Device device = new Device();
            device.setName(devicePrefix + i);
            device.setType("default");
            device.setLabel("testLabel" + (int) (Math.random() * 1000));
            devices.add(doPost("/api/device", device, Device.class));
            Thread.sleep(1);
        }
        DeviceTypeFilter filter = new DeviceTypeFilter();
        filter.setDeviceType("default");
        filter.setDeviceNameFilter("");

        loginSysAdmin();

        EntityCountQuery countQuery = new EntityCountQuery(filter);
        countByQueryAndCheck(countQuery, 97);

        filter.setDeviceType("unknown");
        countByQueryAndCheck(countQuery, 0);

        filter.setDeviceType("default");
        filter.setDeviceNameFilter(devicePrefix + "1");
        countByQueryAndCheck(countQuery, 11);

        EntityListFilter entityListFilter = new EntityListFilter();
        entityListFilter.setEntityType(EntityType.DEVICE);
        entityListFilter.setEntityList(devices.stream().map(Device::getId).map(DeviceId::toString).collect(Collectors.toList()));

        countQuery = new EntityCountQuery(entityListFilter);
        countByQueryAndCheck(countQuery, 97);

        countByQueryAndCheck(query, 97);
    }

    @Test
    public void testEDQForSysAdmin() throws Exception {
        loginSysAdmin();

        ObjectNode tenantAttr = JacksonUtil.newObjectNode();
        tenantAttr.put("attr", "tenantAttrValue");
        doPost("/api/plugins/telemetry/TENANT/" + tenantId + "/attributes/" + AttributeScope.SERVER_SCOPE, tenantAttr);

        loginTenantAdmin();
        Device tenantDevice = new Device();
        tenantDevice.setName("device " + StringUtils.randomAlphanumeric(10));
        tenantDevice.setType("default");
        tenantDevice = doPost("/api/device", tenantDevice, Device.class);

        loginSysAdmin();
        TenantProfile tenantProfile = doPost("/api/tenantProfile", createTenantProfile("Test tenant profile"), TenantProfile.class);

        ObjectNode tenantProfileAttr = JacksonUtil.newObjectNode();
        tenantProfileAttr.put("attr", "tenantProfileAttrValue");
        doPost("/api/plugins/telemetry/TENANT_PROFILE/" + tenantProfile.getId() + "/attributes/" + AttributeScope.SERVER_SCOPE, tenantProfileAttr);

        // check tenant telemetry is accessible for sysadmin
        SingleEntityFilter filter = new SingleEntityFilter();
        filter.setSingleEntity(AliasEntityId.fromEntityId(tenantId));
        EntityDataSortOrder sortOrder = new EntityDataSortOrder(new EntityKey(EntityKeyType.ENTITY_FIELD, "createdTime"), EntityDataSortOrder.Direction.ASC);
        EntityDataPageLink pageLink = new EntityDataPageLink(10, 0, null, sortOrder);
        List<EntityKey> entityFields = List.of(new EntityKey(EntityKeyType.ENTITY_FIELD, "name"));
        List<EntityKey> latestValues = List.of(new EntityKey(EntityKeyType.ATTRIBUTE, "attr"));
        EntityDataQuery dataQuery = new EntityDataQuery(filter, pageLink, entityFields, latestValues, null);

        PageData<EntityData> loadedTenants = findByQueryAndCheck(dataQuery, 1);
        String retrievedTenantAttr = loadedTenants.getData().get(0).getLatest().get(EntityKeyType.ATTRIBUTE).get("attr").getValue();
        assertThat(retrievedTenantAttr).isEqualTo("tenantAttrValue");

        // check tenant profile telemetry is accessible for sysadmin
        filter.setSingleEntity(AliasEntityId.fromEntityId(tenantProfile.getId()));

        PageData<EntityData> loadedTenantProfiles = findByQueryAndCheck(dataQuery, 1);
        String retrievedProfileAttr = loadedTenantProfiles.getData().get(0).getLatest().get(EntityKeyType.ATTRIBUTE).get("attr").getValue();
        assertThat(retrievedProfileAttr).isEqualTo("tenantProfileAttrValue");

        // check other tenant entities are prohibited
        filter.setSingleEntity(AliasEntityId.fromEntityId(tenantDevice.getId()));
        findByQueryAndCheck(dataQuery, 0);
    }

    private TenantProfile createTenantProfile(String name) {
        TenantProfile tenantProfile = new TenantProfile();
        tenantProfile.setName(name);
        tenantProfile.setDescription(name + " Test");
        TenantProfileData tenantProfileData = new TenantProfileData();
        tenantProfileData.setConfiguration(new DefaultTenantProfileConfiguration());
        tenantProfile.setProfileData(tenantProfileData);
        tenantProfile.setDefault(false);
        tenantProfile.setIsolatedTbRuleEngine(false);
        return tenantProfile;
    }

    @Test
    public void testTenantCountAlarmsByQuery() throws Exception {
        loginTenantAdmin();
        List<Device> devices = new ArrayList<>();
        List<Alarm> alarms = new ArrayList<>();
        for (int i = 0; i < 97; i++) {
            Device device = new Device();
            device.setName("Device" + i);
            device.setType("default");
            device.setLabel("testLabel" + (int) (Math.random() * 1000));
            devices.add(doPost("/api/device", device, Device.class));
            Thread.sleep(1);
        }

        for (int i = 0; i < devices.size(); i++) {
            Alarm alarm = new Alarm();
            alarm.setOriginator(devices.get(i).getId());
            alarm.setType("alarm" + i);
            alarm.setSeverity(AlarmSeverity.WARNING);
            alarms.add(doPost("/api/alarm", alarm, Alarm.class));
            Thread.sleep(1);
        }
        testCountAlarmsByQuery(alarms);
    }

    @Test
    public void testTenantCountAlarmsWithEntityFilter() throws Exception {
        loginTenantAdmin();
        List<Device> devices = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            Device device = new Device();
            device.setName("Device" + i);
            device.setType("default");
            device.setLabel("testLabel" + (int) (Math.random() * 1000));
            Device savedDevice = doPost("/api/device", device, Device.class);
            devices.add(savedDevice);
            Thread.sleep(1);

            Alarm alarm = new Alarm();
            alarm.setOriginator(savedDevice.getId());
            alarm.setType("alarm" + i);
            alarm.setSeverity(AlarmSeverity.WARNING);
            doPost("/api/alarm", alarm, Alarm.class);
            Thread.sleep(1);
        }

        List<Asset> assets = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            Asset asset = new Asset();
            asset.setName("Asset" + i);
            asset.setType("default");
            asset.setLabel("testLabel" + (int) (Math.random() * 1000));
            Asset savedAsset = doPost("/api/asset", asset, Asset.class);
            assets.add(savedAsset);
            Thread.sleep(1);

            Alarm alarm = new Alarm();
            alarm.setOriginator(savedAsset.getId());
            alarm.setType("alarm" + i);
            alarm.setSeverity(AlarmSeverity.WARNING);
            doPost("/api/alarm", alarm, Alarm.class);
            Thread.sleep(1);
        }

        EntityTypeFilter assetTypeFilter = new EntityTypeFilter();
        assetTypeFilter.setEntityType(EntityType.ASSET);
        AlarmCountQuery assetAlarmQuery = new AlarmCountQuery(assetTypeFilter);

        countAlarmsByQueryAndCheck(assetAlarmQuery, assets.size());

        KeyFilter nameFilter = buildStringKeyFilter(EntityKeyType.ENTITY_FIELD, "name", StringFilterPredicate.StringOperation.STARTS_WITH, "Asset1");
        List<KeyFilter> keyFilters = Collections.singletonList(nameFilter);
        AlarmCountQuery filteredAssetAlarmQuery = new AlarmCountQuery(assetTypeFilter, keyFilters);

        Long filteredAssetAlamCount = doPostWithResponse("/api/alarmsQuery/count", filteredAssetAlarmQuery, Long.class);
        Assert.assertEquals(1, filteredAssetAlamCount.longValue());
    }

    @Test
    public void testCustomerCountAlarmsByQuery() throws Exception {
        loginTenantAdmin();
        List<Device> devices = new ArrayList<>();
        List<Alarm> alarms = new ArrayList<>();
        for (int i = 0; i < 97; i++) {
            Device device = new Device();
            device.setCustomerId(customerId);
            device.setName("Device" + i);
            device.setType("default");
            device.setLabel("testLabel" + (int) (Math.random() * 1000));
            devices.add(doPost("/api/device", device, Device.class));
            Thread.sleep(1);
        }

        loginCustomerAdministrator();

        for (int i = 0; i < devices.size(); i++) {
            Alarm alarm = new Alarm();
            alarm.setCustomerId(customerId);
            alarm.setOriginator(devices.get(i).getId());
            alarm.setType("alarm" + i);
            alarm.setSeverity(AlarmSeverity.WARNING);
            alarms.add(doPost("/api/alarm", alarm, Alarm.class));
            Thread.sleep(1);
        }
        testCountAlarmsByQuery(alarms);
    }

    @Test
    public void testCustomerCountAlarmsWithEntityFilter() throws Exception {
        loginCustomerAdminUser();
        List<Device> devices = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            Device device = new Device();
            device.setCustomerId(customerId);
            device.setName("Device" + i);
            device.setType("default");
            device.setLabel("testLabel" + (int) (Math.random() * 1000));
            devices.add(doPost("/api/device", device, Device.class));
            Thread.sleep(1);
        }

        List<Asset> assets = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            Asset asset = new Asset();
            asset.setCustomerId(customerId);
            asset.setName("Asset" + i);
            asset.setType("default");
            asset.setLabel("testLabel" + (int) (Math.random() * 1000));
            assets.add(doPost("/api/asset", asset, Asset.class));
            Thread.sleep(1);
        }

        for (int i = 0; i < devices.size(); i++) {
            Alarm alarm = new Alarm();
            alarm.setCustomerId(customerId);
            alarm.setOriginator(devices.get(i).getId());
            alarm.setType("alarm" + i);
            alarm.setSeverity(AlarmSeverity.WARNING);
            doPost("/api/alarm", alarm, Alarm.class);
            Thread.sleep(1);
        }

        for (int i = 0; i < assets.size(); i++) {
            Alarm alarm = new Alarm();
            alarm.setCustomerId(customerId);
            alarm.setOriginator(assets.get(i).getId());
            alarm.setType("alarm" + i);
            alarm.setSeverity(AlarmSeverity.WARNING);
            doPost("/api/alarm", alarm, Alarm.class);
            Thread.sleep(1);
        }

        EntityTypeFilter assetTypeFilter = new EntityTypeFilter();
        assetTypeFilter.setEntityType(EntityType.ASSET);
        AlarmCountQuery assetAlarmQuery = new AlarmCountQuery(assetTypeFilter);

        countAlarmsByQueryAndCheck(assetAlarmQuery, 10);

        KeyFilter nameFilter = buildStringKeyFilter(EntityKeyType.ENTITY_FIELD, "name", StringFilterPredicate.StringOperation.STARTS_WITH, "Asset1");
        List<KeyFilter> keyFilters = Collections.singletonList(nameFilter);
        AlarmCountQuery filteredAssetAlarmQuery = new AlarmCountQuery(assetTypeFilter, keyFilters);

        Long filteredAssetAlamCount = doPostWithResponse("/api/alarmsQuery/count", filteredAssetAlarmQuery, Long.class);
        Assert.assertEquals(1, filteredAssetAlamCount.longValue());
    }

    @Test
    public void testFindTenantAlarmsWithEntityFilter() throws Exception {
        loginTenantAdmin();
        List<Device> devices = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            Device device = new Device();
            device.setCustomerId(customerId);
            device.setName("Device" + i);
            device.setType("default");
            device.setLabel("testLabel" + (int) (Math.random() * 1000));
            devices.add(doPost("/api/device", device, Device.class));
            Thread.sleep(1);
        }

        List<Asset> assets = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            Asset asset = new Asset();
            asset.setCustomerId(customerId);
            asset.setName("Asset" + i);
            asset.setType("default");
            asset.setLabel("testLabel" + (int) (Math.random() * 1000));
            assets.add(doPost("/api/asset", asset, Asset.class));
            Thread.sleep(1);
        }

        for (int i = 0; i < devices.size(); i++) {
            Alarm alarm = new Alarm();
            alarm.setOriginator(devices.get(i).getId());
            alarm.setType("alarm" + i);
            alarm.setSeverity(AlarmSeverity.WARNING);
            doPost("/api/alarm", alarm, Alarm.class);
            Thread.sleep(1);
        }

        List<String> assetAlarmTypes = new ArrayList<>();
        for (int i = 0; i < assets.size(); i++) {
            Alarm alarm = new Alarm();
            alarm.setOriginator(assets.get(i).getId());
            String type = "asset alarm" + i;
            alarm.setType(type);
            assetAlarmTypes.add(type);
            alarm.setSeverity(AlarmSeverity.WARNING);
            doPost("/api/alarm", alarm, Alarm.class);
            Thread.sleep(1);
        }

        AlarmDataPageLink pageLink = new AlarmDataPageLink();
        pageLink.setPage(0);
        pageLink.setPageSize(100);
        pageLink.setSortOrder(new EntityDataSortOrder(new EntityKey(EntityKeyType.ALARM_FIELD, "assignee")));

        List<EntityKey> alarmFields = new ArrayList<>();
        alarmFields.add(new EntityKey(EntityKeyType.ALARM_FIELD, "type"));
        alarmFields.add(new EntityKey(EntityKeyType.ALARM_FIELD, "originatorDisplayName"));

        EntityTypeFilter assetTypeFilter = new EntityTypeFilter();
        assetTypeFilter.setEntityType(EntityType.ASSET);
        AlarmDataQuery assetAlarmQuery = new AlarmDataQuery(assetTypeFilter, pageLink, null, null, null, alarmFields);

        PageData<AlarmData> alarmPageData = findAlarmsByQueryAndCheck(assetAlarmQuery, 10);
        List<String> retrievedAlarmTypes = alarmPageData.getData().stream().map(AlarmData::getType).toList();
        assertThat(retrievedAlarmTypes).containsExactlyInAnyOrderElementsOf(assetAlarmTypes);
        List<String> retrievedAlarmDisplayName = alarmPageData.getData().stream().map(AlarmData::getOriginatorDisplayName).toList();
        assertThat(retrievedAlarmDisplayName).containsExactlyInAnyOrderElementsOf(assets.stream().map(Asset::getLabel).toList());

        KeyFilter nameFilter = buildStringKeyFilter(EntityKeyType.ENTITY_FIELD, "name", StringFilterPredicate.StringOperation.STARTS_WITH, "Asset1");
        List<KeyFilter> keyFilters = Collections.singletonList(nameFilter);
        AlarmDataQuery filteredAssetAlarmQuery = new AlarmDataQuery(assetTypeFilter, pageLink, null, null, keyFilters, alarmFields);
        PageData<AlarmData> filteredAssetAlamData = doPostWithTypedResponse("/api/alarmsQuery/find", filteredAssetAlarmQuery, new TypeReference<>() {
        });
        Assert.assertEquals(1, filteredAssetAlamData.getTotalElements());
    }

    @Test
    public void testFindCustomerAlarmsWithEntityFilter() throws Exception {
        loginCustomerAdminUser();
        List<Device> devices = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            Device device = new Device();
            device.setCustomerId(customerId);
            device.setName("Device" + i);
            device.setType("default");
            device.setLabel("testLabel" + (int) (Math.random() * 1000));
            devices.add(doPost("/api/device", device, Device.class));
            Thread.sleep(1);
        }

        List<Asset> assets = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            Asset asset = new Asset();
            asset.setCustomerId(customerId);
            asset.setName("Asset" + i);
            asset.setType("default");
            asset.setLabel("testLabel" + (int) (Math.random() * 1000));
            assets.add(doPost("/api/asset", asset, Asset.class));
            Thread.sleep(1);
        }

        for (int i = 0; i < devices.size(); i++) {
            Alarm alarm = new Alarm();
            alarm.setCustomerId(customerId);
            alarm.setOriginator(devices.get(i).getId());
            alarm.setType("alarm" + i);
            alarm.setSeverity(AlarmSeverity.WARNING);
            doPost("/api/alarm", alarm, Alarm.class);
            Thread.sleep(1);
        }

        List<String> assetAlarmTypes = new ArrayList<>();
        for (int i = 0; i < assets.size(); i++) {
            Alarm alarm = new Alarm();
            alarm.setCustomerId(customerId);
            alarm.setOriginator(assets.get(i).getId());
            String type = "asset alarm" + i;
            alarm.setType(type);
            assetAlarmTypes.add(type);
            alarm.setSeverity(AlarmSeverity.WARNING);
            doPost("/api/alarm", alarm, Alarm.class);
            Thread.sleep(1);
        }

        AlarmDataPageLink pageLink = new AlarmDataPageLink();
        pageLink.setPage(0);
        pageLink.setPageSize(100);
        pageLink.setSortOrder(new EntityDataSortOrder(new EntityKey(EntityKeyType.ALARM_FIELD, "assignee")));

        EntityTypeFilter assetTypeFilter = new EntityTypeFilter();
        assetTypeFilter.setEntityType(EntityType.ASSET);
        AlarmDataQuery assetAlarmQuery = new AlarmDataQuery(assetTypeFilter, pageLink, null, null, null, Collections.emptyList());

        PageData<AlarmData> alarmPageData = findAlarmsByQueryAndCheck(assetAlarmQuery, 10);
        List<String> retrievedAlarmTypes = alarmPageData.getData().stream().map(Alarm::getType).toList();
        assertThat(retrievedAlarmTypes).containsExactlyInAnyOrderElementsOf(assetAlarmTypes);

        KeyFilter nameFilter = buildStringKeyFilter(EntityKeyType.ENTITY_FIELD, "name", StringFilterPredicate.StringOperation.STARTS_WITH, "Asset1");
        List<KeyFilter> keyFilters = Collections.singletonList(nameFilter);
        AlarmDataQuery filteredAssetAlarmQuery = new AlarmDataQuery(assetTypeFilter, pageLink, null, null, keyFilters, Collections.emptyList());
        PageData<AlarmData> filteredAssetAlamData = doPostWithTypedResponse("/api/alarmsQuery/find", filteredAssetAlarmQuery, new TypeReference<>() {
        });
        Assert.assertEquals(1, filteredAssetAlamData.getTotalElements());
    }

    @Test
    public void testFindAlarmsWithEntityFilterAndLatestValues() throws Exception {
        loginTenantAdmin();
        List<Device> devices = new ArrayList<>();
        List<String> temps = new ArrayList<>();
        List<String> deviceNames = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            Device device = new Device();
            device.setCustomerId(customerId);
            device.setName("Device" + i);
            device.setType("default");
            device.setLabel("testLabel" + (int) (Math.random() * 1000));
            device = doPost("/api/device", device, Device.class);
            devices.add(device);
            deviceNames.add(device.getName());

            int temp = i * 10;
            temps.add(String.valueOf(temp));
            JsonNode content = JacksonUtil.toJsonNode("{\"temperature\": " + temp + "}");
            doPost("/api/plugins/telemetry/" + EntityType.DEVICE.name() + "/" + device.getUuidId() + "/timeseries/SERVER_SCOPE", content)
                    .andExpect(status().isOk());
            Thread.sleep(1);
        }

        for (int i = 0; i < devices.size(); i++) {
            Alarm alarm = new Alarm();
            alarm.setCustomerId(customerId);
            alarm.setOriginator(devices.get(i).getId());
            String type = "device alarm" + i;
            alarm.setType(type);
            alarm.setSeverity(AlarmSeverity.WARNING);
            doPost("/api/alarm", alarm, Alarm.class);
            Thread.sleep(1);
        }

        AlarmDataPageLink pageLink = new AlarmDataPageLink();
        pageLink.setPage(0);
        pageLink.setPageSize(100);
        pageLink.setSortOrder(new EntityDataSortOrder(new EntityKey(EntityKeyType.ALARM_FIELD, "created_time")));

        List<EntityKey> alarmFields = new ArrayList<>();
        alarmFields.add(new EntityKey(EntityKeyType.ALARM_FIELD, "type"));

        List<EntityKey> entityFields = new ArrayList<>();
        entityFields.add(new EntityKey(EntityKeyType.ENTITY_FIELD, "name"));

        List<EntityKey> latestValues = new ArrayList<>();
        latestValues.add(new EntityKey(EntityKeyType.TIME_SERIES, "temperature"));

        EntityTypeFilter deviceTypeFilter = new EntityTypeFilter();
        deviceTypeFilter.setEntityType(EntityType.DEVICE);
        AlarmDataQuery deviceAlarmQuery = new AlarmDataQuery(deviceTypeFilter, pageLink, entityFields, latestValues, null, alarmFields);

        PageData<AlarmData> alarmPageData = findAlarmsByQueryAndCheck(deviceAlarmQuery, 10);
        List<String> retrievedAlarmTemps = alarmPageData.getData().stream().map(alarmData -> alarmData.getLatest().get(EntityKeyType.TIME_SERIES).get("temperature").getValue()).toList();
        assertThat(retrievedAlarmTemps).containsExactlyInAnyOrderElementsOf(temps);

        List<String> retrievedDeviceNames = alarmPageData.getData().stream().map(alarmData -> alarmData.getLatest().get(EntityKeyType.ENTITY_FIELD).get("name").getValue()).toList();
        assertThat(retrievedDeviceNames).containsExactlyInAnyOrderElementsOf(deviceNames);
    }

    private void testCountAlarmsByQuery(List<Alarm> alarms) throws Exception {
        AlarmCountQuery countQuery = new AlarmCountQuery();

        Long count = doPostWithResponse("/api/alarmsQuery/count", countQuery, Long.class);
        Assert.assertEquals(97, count.longValue());

        countQuery = AlarmCountQuery.builder()
                .typeList(List.of("unknown"))
                .build();

        count = doPostWithResponse("/api/alarmsQuery/count", countQuery, Long.class);
        Assert.assertEquals(0, count.longValue());

        countQuery = AlarmCountQuery.builder()
                .typeList(List.of("alarm1", "alarm2", "alarm3"))
                .build();

        count = doPostWithResponse("/api/alarmsQuery/count", countQuery, Long.class);
        Assert.assertEquals(3, count.longValue());

        countQuery = AlarmCountQuery.builder()
                .typeList(alarms.stream().map(Alarm::getType).collect(Collectors.toList()))
                .build();

        count = doPostWithResponse("/api/alarmsQuery/count", countQuery, Long.class);
        Assert.assertEquals(97, count.longValue());

        countQuery = AlarmCountQuery.builder()
                .severityList(List.of(AlarmSeverity.CRITICAL))
                .build();

        count = doPostWithResponse("/api/alarmsQuery/count", countQuery, Long.class);
        Assert.assertEquals(0, count.longValue());

        countQuery = AlarmCountQuery.builder()
                .severityList(List.of(AlarmSeverity.WARNING))
                .build();

        count = doPostWithResponse("/api/alarmsQuery/count", countQuery, Long.class);
        Assert.assertEquals(97, count.longValue());

        long startTs = alarms.stream().map(Alarm::getCreatedTime).min(Long::compareTo).get();
        long endTs = alarms.stream().map(Alarm::getCreatedTime).max(Long::compareTo).get();

        countQuery = AlarmCountQuery.builder()
                .startTs(startTs - 1)
                .endTs(endTs + 1)
                .build();

        count = doPostWithResponse("/api/alarmsQuery/count", countQuery, Long.class);
        Assert.assertEquals(97, count.longValue());

        countQuery = AlarmCountQuery.builder()
                .startTs(0)
                .endTs(endTs + 1)
                .build();

        count = doPostWithResponse("/api/alarmsQuery/count", countQuery, Long.class);
        Assert.assertEquals(97, count.longValue());

        countQuery = AlarmCountQuery.builder()
                .startTs(0)
                .endTs(System.currentTimeMillis())
                .build();

        count = doPostWithResponse("/api/alarmsQuery/count", countQuery, Long.class);
        Assert.assertEquals(97, count.longValue());

        countQuery = AlarmCountQuery.builder()
                .startTs(endTs + 1)
                .endTs(System.currentTimeMillis())
                .build();

        count = doPostWithResponse("/api/alarmsQuery/count", countQuery, Long.class);
        Assert.assertEquals(0, count.longValue());
    }

    @Test
    public void testSimpleFindEntityDataByQuery() throws Exception {
        List<Device> devices = new ArrayList<>();
        for (int i = 0; i < 97; i++) {
            Device device = new Device();
            device.setName("Device" + i);
            device.setType("default");
            device.setLabel("testLabel" + (int) (Math.random() * 1000));
            devices.add(doPost("/api/device", device, Device.class));
            Thread.sleep(1);
        }

        DeviceTypeFilter filter = new DeviceTypeFilter();
        filter.setDeviceTypes(List.of("default"));
        filter.setDeviceNameFilter("");

        EntityDataSortOrder sortOrder = new EntityDataSortOrder(
                new EntityKey(EntityKeyType.ENTITY_FIELD, "createdTime"), EntityDataSortOrder.Direction.ASC
        );
        EntityDataPageLink pageLink = new EntityDataPageLink(10, 0, null, sortOrder);
        List<EntityKey> entityFields = Collections.singletonList(new EntityKey(EntityKeyType.ENTITY_FIELD, "name"));

        EntityDataQuery query = new EntityDataQuery(filter, pageLink, entityFields, null, null);

        PageData<EntityData> data = findByQueryAndCheck(query, 97);
        Assert.assertEquals(10, data.getTotalPages());
        Assert.assertTrue(data.hasNext());
        Assert.assertEquals(10, data.getData().size());

        List<EntityData> loadedEntities = new ArrayList<>(data.getData());
        while (data.hasNext()) {
            query = query.next();
            data = findByQuery(query);
            loadedEntities.addAll(data.getData());
        }
        Assert.assertEquals(97, loadedEntities.size());

        List<EntityId> loadedIds = loadedEntities.stream().map(EntityData::getEntityId).collect(Collectors.toList());
        List<EntityId> deviceIds = devices.stream().map(Device::getId).collect(Collectors.toList());

        Assert.assertEquals(deviceIds, loadedIds);

        List<String> loadedNames = loadedEntities.stream().map(entityData ->
                entityData.getLatest().get(EntityKeyType.ENTITY_FIELD).get("name").getValue()).collect(Collectors.toList());
        List<String> deviceNames = devices.stream().map(Device::getName).collect(Collectors.toList());

        Assert.assertEquals(deviceNames, loadedNames);

        sortOrder = new EntityDataSortOrder(
                new EntityKey(EntityKeyType.ENTITY_FIELD, "name"), EntityDataSortOrder.Direction.DESC
        );

        pageLink = new EntityDataPageLink(10, 0, "device1", sortOrder);
        query = new EntityDataQuery(filter, pageLink, entityFields, null, null);
        data = findByQuery(query);
        Assert.assertEquals(11, data.getTotalElements());
        Assert.assertEquals("Device19", data.getData().get(0).getLatest().get(EntityKeyType.ENTITY_FIELD).get("name").getValue());


        EntityTypeFilter filter2 = new EntityTypeFilter();
        filter2.setEntityType(EntityType.DEVICE);

        EntityDataSortOrder sortOrder2 = new EntityDataSortOrder(
                new EntityKey(EntityKeyType.ENTITY_FIELD, "createdTime"), EntityDataSortOrder.Direction.ASC
        );
        EntityDataPageLink pageLink2 = new EntityDataPageLink(10, 0, null, sortOrder2);
        List<EntityKey> entityFields2 = Collections.singletonList(new EntityKey(EntityKeyType.ENTITY_FIELD, "name"));

        EntityDataQuery query2 = new EntityDataQuery(filter2, pageLink2, entityFields2, null, null);

        PageData<EntityData> data2 = findByQuery(query2);

        Assert.assertEquals(97, data2.getTotalElements());
        Assert.assertEquals(10, data2.getTotalPages());
        Assert.assertTrue(data2.hasNext());
        Assert.assertEquals(10, data2.getData().size());
    }

    @Test
    public void testFindEntityDataByQueryWithNegateParam() throws Exception {
        List<Device> devices = new ArrayList<>();
        for (int i = 0; i < 97; i++) {
            Device device = new Device();
            device.setName("Device" + i);
            device.setType("default");
            device.setLabel("testLabel" + (int) (Math.random() * 1000));
            devices.add(doPost("/api/device", device, Device.class));
            Thread.sleep(1);
        }

        Device mainDevice = new Device();
        mainDevice.setName("Main device");
        mainDevice = doPost("/api/device", mainDevice, Device.class);

        for (int i = 0; i < 10; i++) {
            EntityRelation relation = createFromRelation(mainDevice, devices.get(i), "CONTAINS");
            doPost("/api/relation", relation).andExpect(status().isOk());
        }

        for (int i = 10; i < 97; i++) {
            EntityRelation relation = createFromRelation(mainDevice, devices.get(i), "NOT_CONTAINS");
            doPost("/api/relation", relation).andExpect(status().isOk());
        }

        RelationsQueryFilter filter = new RelationsQueryFilter();
        filter.setRootEntity(AliasEntityId.fromEntityId(mainDevice.getId()));
        filter.setDirection(EntitySearchDirection.FROM);
        filter.setNegate(true);
        filter.setFilters(List.of(new RelationEntityTypeFilter("CONTAINS", List.of(EntityType.DEVICE), false)));

        EntityDataSortOrder sortOrder = new EntityDataSortOrder(
                new EntityKey(EntityKeyType.ENTITY_FIELD, "createdTime"), EntityDataSortOrder.Direction.ASC
        );
        EntityDataPageLink pageLink = new EntityDataPageLink(10, 0, null, sortOrder);
        List<EntityKey> entityFields = Collections.singletonList(new EntityKey(EntityKeyType.ENTITY_FIELD, "name"));

        EntityDataQuery query = new EntityDataQuery(filter, pageLink, entityFields, null, null);
        findByQueryAndCheck(query, 87);

        filter.setFilters(List.of(new RelationEntityTypeFilter("NOT_CONTAINS", List.of(EntityType.DEVICE), false)));
        query = new EntityDataQuery(filter, pageLink, entityFields, null, null);
        findByQueryAndCheck(query, 10);

        filter.setFilters(List.of(new RelationEntityTypeFilter("NOT_CONTAINS", List.of(EntityType.DEVICE), true)));
        query = new EntityDataQuery(filter, pageLink, entityFields, null, null);
        findByQueryAndCheck(query, 87);
    }

    private EntityRelation createFromRelation(Device mainDevice, Device device, String relationType) {
        return new EntityRelation(mainDevice.getId(), device.getId(), relationType);
    }

    @Test
    public void testFindEntityDataByQueryWithAttributes() throws Exception {
        List<Device> devices = new ArrayList<>();
        List<Long> temperatures = new ArrayList<>();
        List<Long> highTemperatures = new ArrayList<>();
        for (int i = 0; i < 67; i++) {
            Device device = new Device();
            String name = "Device" + i;
            device.setName(name);
            device.setType("default");
            device.setLabel("testLabel" + (int) (Math.random() * 1000));
            devices.add(doPost("/api/device?accessToken=" + name, device, Device.class));
            Thread.sleep(1);
            long temperature = (long) (Math.random() * 100);
            temperatures.add(temperature);
            if (temperature > 45) {
                highTemperatures.add(temperature);
            }
        }
        for (int i = 0; i < devices.size(); i++) {
            Device device = devices.get(i);
            String payload = "{\"temperature\":" + temperatures.get(i) + "}";
            doPost("/api/plugins/telemetry/" + device.getId() + "/" + DataConstants.SHARED_SCOPE, payload, String.class, status().isOk());
        }
        Thread.sleep(1000);

        DeviceTypeFilter filter = new DeviceTypeFilter();
        filter.setDeviceTypes(List.of("default"));
        filter.setDeviceNameFilter("");

        EntityDataSortOrder sortOrder = new EntityDataSortOrder(
                new EntityKey(EntityKeyType.ENTITY_FIELD, "createdTime"), EntityDataSortOrder.Direction.ASC
        );
        EntityDataPageLink pageLink = new EntityDataPageLink(10, 0, null, sortOrder);
        List<EntityKey> entityFields = Collections.singletonList(new EntityKey(EntityKeyType.ENTITY_FIELD, "name"));
        List<EntityKey> latestValues = List.of(new EntityKey(EntityKeyType.ATTRIBUTE, "temperature"),
                new EntityKey(EntityKeyType.ATTRIBUTE, "non-existing-attribute"));

        EntityDataQuery query = new EntityDataQuery(filter, pageLink, entityFields, latestValues, null);
        PageData<EntityData> data = findByQueryAndCheck(query, 67);

        List<EntityData> loadedEntities = new ArrayList<>(data.getData());
        while (data.hasNext()) {
            query = query.next();
            data = findByQuery(query);
            loadedEntities.addAll(data.getData());
        }
        Assert.assertEquals(67, loadedEntities.size());

        List<String> loadedTemperatures = loadedEntities.stream().map(entityData ->
                entityData.getLatest().get(EntityKeyType.ATTRIBUTE).get("temperature").getValue()).collect(Collectors.toList());
        List<String> deviceTemperatures = temperatures.stream().map(aLong -> Long.toString(aLong)).collect(Collectors.toList());
        Assert.assertEquals(deviceTemperatures, loadedTemperatures);

        // check ts value == 0, value is empty string for non-existing data points
        List<TsValue> loadedNonExistingAttributes = loadedEntities.stream().map(entityData ->
                entityData.getLatest().get(EntityKeyType.ATTRIBUTE).get("non-existing-attribute")).toList();
        loadedNonExistingAttributes.forEach(tsValue -> {
            assertThat(tsValue.getTs()).isEqualTo(0L);
            assertThat(tsValue.getValue()).isEqualTo("");
        });

        pageLink = new EntityDataPageLink(10, 0, null, sortOrder);
        KeyFilter highTemperatureFilter = new KeyFilter();
        highTemperatureFilter.setKey(new EntityKey(EntityKeyType.ATTRIBUTE, "temperature"));
        highTemperatureFilter.setValueType(EntityKeyValueType.NUMERIC);
        NumericFilterPredicate predicate = new NumericFilterPredicate();
        predicate.setValue(FilterPredicateValue.fromDouble(45));
        predicate.setOperation(NumericFilterPredicate.NumericOperation.GREATER);
        highTemperatureFilter.setPredicate(predicate);
        List<KeyFilter> keyFilters = Collections.singletonList(highTemperatureFilter);

        query = new EntityDataQuery(filter, pageLink, entityFields, latestValues, keyFilters);

        data = findByQuery(query);
        loadedEntities = new ArrayList<>(data.getData());
        while (data.hasNext()) {
            query = query.next();
            data = findByQuery(query);
            loadedEntities.addAll(data.getData());
        }
        Assert.assertEquals(highTemperatures.size(), loadedEntities.size());

        List<String> loadedHighTemperatures = loadedEntities.stream().map(entityData ->
                entityData.getLatest().get(EntityKeyType.ATTRIBUTE).get("temperature").getValue()).collect(Collectors.toList());
        List<String> deviceHighTemperatures = highTemperatures.stream().map(aLong -> Long.toString(aLong)).collect(Collectors.toList());

        Assert.assertEquals(deviceHighTemperatures, loadedHighTemperatures);
    }

    @Test
    public void testFindEntityDataByEntityGroupNameFilterQuery() throws Exception {
        List<EntityGroup> groups = new ArrayList<>();
        for (int i = 0; i < 97; i++) {
            EntityGroup entityGroup = new EntityGroup();
            entityGroup.setName("TestGroup" + i);
            entityGroup.setType(EntityType.DEVICE);
            groups.add(doPost("/api/entityGroup", entityGroup, EntityGroup.class));
            Thread.sleep(1);
        }

        EntityGroupNameFilter filter = new EntityGroupNameFilter();
        filter.setGroupType(EntityType.DEVICE);
        filter.setEntityGroupNameFilter("TEST");

        EntityDataSortOrder sortOrder = new EntityDataSortOrder(
                new EntityKey(EntityKeyType.ENTITY_FIELD, "createdTime"), EntityDataSortOrder.Direction.ASC
        );
        EntityDataPageLink pageLink = new EntityDataPageLink(10, 0, null, sortOrder);
        List<EntityKey> entityFields = Collections.singletonList(new EntityKey(EntityKeyType.ENTITY_FIELD, "name"));

        EntityDataQuery query = new EntityDataQuery(filter, pageLink, entityFields, null, null);

        PageData<EntityData> data = findByQueryAndCheck(query, 97);
        Assert.assertEquals(10, data.getTotalPages());
        Assert.assertTrue(data.hasNext());
        Assert.assertEquals(10, data.getData().size());

        List<EntityData> loadedEntities = new ArrayList<>(data.getData());
        while (data.hasNext()) {
            query = query.next();
            data = findByQuery(query);
            loadedEntities.addAll(data.getData());
        }
        Assert.assertEquals(97, loadedEntities.size());

        List<EntityId> loadedIds = loadedEntities.stream().map(EntityData::getEntityId).collect(Collectors.toList());
        List<EntityId> deviceIds = groups.stream().map(EntityGroup::getId).collect(Collectors.toList());

        Assert.assertEquals(deviceIds, loadedIds);

        List<String> loadedNames = loadedEntities.stream().map(entityData ->
                entityData.getLatest().get(EntityKeyType.ENTITY_FIELD).get("name").getValue()).collect(Collectors.toList());
        List<String> deviceNames = groups.stream().map(EntityGroup::getName).collect(Collectors.toList());

        Assert.assertEquals(deviceNames, loadedNames);

        sortOrder = new EntityDataSortOrder(
                new EntityKey(EntityKeyType.ENTITY_FIELD, "name"), EntityDataSortOrder.Direction.DESC
        );

        pageLink = new EntityDataPageLink(10, 0, "testGroup1", sortOrder);
        query = new EntityDataQuery(filter, pageLink, entityFields, null, null);
        data = findByQuery(query);
        Assert.assertEquals(11, data.getTotalElements());
        Assert.assertEquals("TestGroup19",
                data.getData().get(0).getLatest().get(EntityKeyType.ENTITY_FIELD).get("name").getValue());

        EntityGroupNameFilter filter2 = new EntityGroupNameFilter();
        filter2.setGroupType(EntityType.DEVICE);
        filter2.setEntityGroupNameFilter("test");

        EntityDataSortOrder sortOrder2 = new EntityDataSortOrder(
                new EntityKey(EntityKeyType.ENTITY_FIELD, "createdTime"), EntityDataSortOrder.Direction.ASC);
        EntityDataPageLink pageLink2 = new EntityDataPageLink(10, 0, null, sortOrder2);
        List<EntityKey> entityFields2 = Collections.singletonList(new EntityKey(EntityKeyType.ENTITY_FIELD, "name"));

        EntityDataQuery query2 = new EntityDataQuery(filter2, pageLink2, entityFields2, null, null);

        PageData<EntityData> data2 =
                findByQuery(query2);

        Assert.assertEquals(97, data2.getTotalElements());
        Assert.assertEquals(10, data2.getTotalPages());
        Assert.assertTrue(data2.hasNext());
        Assert.assertEquals(10, data2.getData().size());
    }

    @Test
    public void testFindEntityDataByEntityGroupListFilterQueryByTenant() throws Exception {
        List<EntityGroup> groups = new ArrayList<>();
        for (int i = 0; i < 97; i++) {
            EntityGroup entityGroup = new EntityGroup();
            entityGroup.setName("TestGroup" + i);
            entityGroup.setType(EntityType.DEVICE);
            groups.add(doPost("/api/entityGroup", entityGroup, EntityGroup.class));
            Thread.sleep(1);
        }

        EntityGroupListFilter filter = new EntityGroupListFilter();
        filter.setGroupType(EntityType.DEVICE);
        filter.setEntityGroupList(groups.stream().map(EntityGroup::getId).map(Objects::toString).collect(Collectors.toList()));

        EntityDataSortOrder sortOrder = new EntityDataSortOrder(
                new EntityKey(EntityKeyType.ENTITY_FIELD, "createdTime"), EntityDataSortOrder.Direction.ASC
        );
        EntityDataPageLink pageLink = new EntityDataPageLink(10, 0, null, sortOrder);
        List<EntityKey> entityFields = Collections.singletonList(new EntityKey(EntityKeyType.ENTITY_FIELD, "name"));

        EntityDataQuery query = new EntityDataQuery(filter, pageLink, entityFields, null, null);

        PageData<EntityData> data = findByQueryAndCheck(query, 97);
        Assert.assertEquals(10, data.getTotalPages());
        Assert.assertTrue(data.hasNext());
        Assert.assertEquals(10, data.getData().size());

        List<EntityData> loadedEntities = new ArrayList<>(data.getData());
        while (data.hasNext()) {
            query = query.next();
            data = findByQuery(query);
            loadedEntities.addAll(data.getData());
        }
        Assert.assertEquals(97, loadedEntities.size());

        List<EntityId> loadedIds = loadedEntities.stream().map(EntityData::getEntityId).collect(Collectors.toList());
        List<EntityId> deviceIds = groups.stream().map(EntityGroup::getId).collect(Collectors.toList());

        Assert.assertEquals(deviceIds, loadedIds);

        List<String> loadedNames = loadedEntities.stream().map(entityData ->
                entityData.getLatest().get(EntityKeyType.ENTITY_FIELD).get("name").getValue()).collect(Collectors.toList());
        List<String> deviceNames = groups.stream().map(EntityGroup::getName).collect(Collectors.toList());

        Assert.assertEquals(deviceNames, loadedNames);

        sortOrder = new EntityDataSortOrder(
                new EntityKey(EntityKeyType.ENTITY_FIELD, "name"), EntityDataSortOrder.Direction.DESC
        );

        pageLink = new EntityDataPageLink(10, 0, "testGroup1", sortOrder);
        query = new EntityDataQuery(filter, pageLink, entityFields, null, null);
        data = findByQueryAndCheck(query, 11);
        Assert.assertEquals("TestGroup19",
                data.getData().get(0).getLatest().get(EntityKeyType.ENTITY_FIELD).get("name").getValue());
    }

    @Test
    public void testFindEntityDataByEntityGroupListFilterQueryByCustomerWithSharedGroups() throws Exception {
        List<EntityGroup> groups = new ArrayList<>();
        for (int i = 0; i < 97; i++) {
            EntityGroup entityGroup = new EntityGroup();
            entityGroup.setName("TestGroup" + i);
            entityGroup.setType(EntityType.DEVICE);
            groups.add(entityGroup = doPost("/api/entityGroup", entityGroup, EntityGroup.class));
            Thread.sleep(1);
            var shareGroupRequest = new ShareGroupRequest(customerId, true, null, false, Collections.emptyList());
            doPost("/api/entityGroup/{entityGroupId}/share", shareGroupRequest, entityGroup.getId().toString());
        }

        loginCustomerAdministrator();

        for (int i = 0; i < 97; i++) {
            EntityGroup entityGroup = new EntityGroup();
            entityGroup.setName("TestCustomerGroup" + i);
            entityGroup.setType(EntityType.DEVICE);
            groups.add(doPost("/api/entityGroup", entityGroup, EntityGroup.class));
            Thread.sleep(1);
        }

        EntityGroupListFilter filter = new EntityGroupListFilter();
        filter.setGroupType(EntityType.DEVICE);
        filter.setEntityGroupList(groups.stream().map(EntityGroup::getId).map(Objects::toString).collect(Collectors.toList()));

        EntityDataSortOrder sortOrder = new EntityDataSortOrder(
                new EntityKey(EntityKeyType.ENTITY_FIELD, "createdTime"), EntityDataSortOrder.Direction.ASC
        );
        EntityDataPageLink pageLink = new EntityDataPageLink(10, 0, null, sortOrder);
        List<EntityKey> entityFields = Collections.singletonList(new EntityKey(EntityKeyType.ENTITY_FIELD, "name"));

        EntityDataQuery query = new EntityDataQuery(filter, pageLink, entityFields, null, null);

        PageData<EntityData> data = findByQueryAndCheck(query, groups.size());
        Assert.assertTrue(data.hasNext());

        List<EntityData> loadedEntities = new ArrayList<>(data.getData());
        while (data.hasNext()) {
            query = query.next();
            data = findByQuery(query);
            loadedEntities.addAll(data.getData());
        }
        Assert.assertEquals(groups.size(), loadedEntities.size());

        List<EntityId> loadedIds = loadedEntities.stream().map(EntityData::getEntityId).collect(Collectors.toList());
        List<EntityId> deviceIds = groups.stream().map(EntityGroup::getId).collect(Collectors.toList());

        Assert.assertEquals(deviceIds, loadedIds);

        List<String> loadedNames = loadedEntities.stream().map(entityData ->
                entityData.getLatest().get(EntityKeyType.ENTITY_FIELD).get("name").getValue()).collect(Collectors.toList());
        List<String> deviceNames = groups.stream().map(EntityGroup::getName).collect(Collectors.toList());

        Assert.assertEquals(deviceNames, loadedNames);
    }

    @Test
    public void testFindEntityDataAfterEntityGroupIsUnshared() throws Exception {
        EntityGroup entityGroup = new EntityGroup();
        entityGroup.setName("TestGroup");
        entityGroup.setType(EntityType.DEVICE);
        entityGroup = doPost("/api/entityGroup", entityGroup, EntityGroup.class);

        List<Device> devices = new ArrayList<>();
        for (int i = 0; i < 15; i++) {
            Device device = new Device();
            String name = "Device" + i;
            device.setName(name);
            device.setType("default");
            device.setLabel("testLabel" + (int) (Math.random() * 1000));
            Device savedDevice = doPost("/api/device?accessToken=" + name, device, Device.class);
            devices.add(savedDevice);
            Thread.sleep(1);
            long temperature = (long) (Math.random() * 100);
            doPost("/api/entityGroup/" + entityGroup.getId() + "/addEntities", Collections.singletonList(savedDevice.getId().getId()))
                    .andExpect(status().isOk());
        }

        //share group for customer
        var shareGroupRequest = new ShareGroupRequest(customerId, true, null, false, Collections.emptyList());
        doPost("/api/entityGroup/{entityGroupId}/share", shareGroupRequest, entityGroup.getId().toString());

        loginCustomerAdministrator();

        EntityDataSortOrder sortOrder = new EntityDataSortOrder(
                new EntityKey(EntityKeyType.ENTITY_FIELD, "createdTime"), EntityDataSortOrder.Direction.ASC
        );
        EntityDataPageLink pageLink = new EntityDataPageLink(20, 0, null, sortOrder);
        List<EntityKey> entityFields = Collections.singletonList(new EntityKey(EntityKeyType.ENTITY_FIELD, "name"));
        List<EntityKey> latestValues = Collections.singletonList(new EntityKey(EntityKeyType.ATTRIBUTE, "temperature"));
        DeviceTypeFilter filter = new DeviceTypeFilter();
        filter.setDeviceTypes(List.of("default"));
        filter.setDeviceNameFilter("");

        EntityDataQuery query = new EntityDataQuery(filter, pageLink, entityFields, latestValues, null);
        PageData<EntityData> data = doPostWithTypedResponse("/api/entitiesQuery/find", query, new TypeReference<PageData<EntityData>>() {
        });
        List<String> loadedNames = data.getData().stream().map(entityData ->
                entityData.getLatest().get(EntityKeyType.ENTITY_FIELD).get("name").getValue()).collect(Collectors.toList());
        assertThat(loadedNames).containsExactlyInAnyOrderElementsOf(devices.stream().map(Device::getName).collect(Collectors.toList()));

        //unshare group
        loginTenantAdmin();
        List<GroupPermissionInfo> loadedGroupPermissionsInfo = doGetTyped("/api/entityGroup/" + entityGroup.getId().getId() + "/groupPermissions",
                new TypeReference<>() {});
        doDelete("/api/groupPermission/" + loadedGroupPermissionsInfo.get(0).getUuidId())
                .andExpect(status().isOk());

        //check no more devices are visible
        loginCustomerAdministrator();
        PageData<EntityData> dataAfterGroupIsUnshared = doPostWithTypedResponse("/api/entitiesQuery/find", query, new TypeReference<PageData<EntityData>>() {
        });
        assertThat(dataAfterGroupIsUnshared.getData()).isEmpty();
    }

    @Test
    public void testFindEntityDataByQueryWithDynamicValue() throws Exception {
        int numOfDevices = 2;

        for (int i = 0; i < numOfDevices; i++) {
            Device device = new Device();
            String name = "Device" + i;
            device.setName(name);
            device.setType("default");
            device.setLabel("testLabel" + (int) (Math.random() * 1000));

            Device savedDevice1 = doPost("/api/device?accessToken=" + name, device, Device.class);
            JsonNode content = JacksonUtil.toJsonNode("{\"alarmActiveTime\": 1" + i + "}");
            doPost("/api/plugins/telemetry/" + EntityType.DEVICE.name() + "/" + savedDevice1.getUuidId() + "/SERVER_SCOPE", content)
                    .andExpect(status().isOk());
        }
        JsonNode content = JacksonUtil.toJsonNode("{\"dynamicValue\": 0}");
        doPost("/api/plugins/telemetry/" + EntityType.TENANT.name() + "/" + tenantId.getId() + "/SERVER_SCOPE", content)
                .andExpect(status().isOk());


        DeviceTypeFilter filter = new DeviceTypeFilter();
        filter.setDeviceTypes(List.of("default"));
        filter.setDeviceNameFilter("");

        KeyFilter highTemperatureFilter = new KeyFilter();
        highTemperatureFilter.setKey(new EntityKey(EntityKeyType.SERVER_ATTRIBUTE, "alarmActiveTime"));
        highTemperatureFilter.setValueType(EntityKeyValueType.NUMERIC);
        NumericFilterPredicate predicate = new NumericFilterPredicate();

        DynamicValue<Double> dynamicValue =
                new DynamicValue<>(DynamicValueSourceType.CURRENT_TENANT, "dynamicValue");
        FilterPredicateValue<Double> predicateValue = new FilterPredicateValue<>(0.0, null, dynamicValue);

        predicate.setValue(predicateValue);
        predicate.setOperation(NumericFilterPredicate.NumericOperation.GREATER);
        highTemperatureFilter.setPredicate(predicate);

        List<KeyFilter> keyFilters = Collections.singletonList(highTemperatureFilter);


        EntityDataSortOrder sortOrder = new EntityDataSortOrder(
                new EntityKey(EntityKeyType.ENTITY_FIELD, "createdTime"), EntityDataSortOrder.Direction.ASC
        );
        EntityDataPageLink pageLink = new EntityDataPageLink(10, 0, null, sortOrder);

        List<EntityKey> entityFields = Collections.singletonList(new EntityKey(EntityKeyType.ENTITY_FIELD, "name"));
        List<EntityKey> latestValues = Collections.singletonList(new EntityKey(EntityKeyType.ATTRIBUTE, "alarmActiveTime"));

        EntityDataQuery query = new EntityDataQuery(filter, pageLink, entityFields, latestValues, keyFilters);

        await()
                .alias("data by query")
                .atMost(TIMEOUT, TimeUnit.SECONDS)
                .until(() -> {
                    var data = findByQuery(query);
                    var loadedEntities = new ArrayList<>(data.getData());
                    return loadedEntities.size() == numOfDevices;
                });

        var data = findByQuery(query);
        var loadedEntities = new ArrayList<>(data.getData());

        Assert.assertEquals(numOfDevices, loadedEntities.size());

        for (int i = 0; i < numOfDevices; i++) {
            var entity = loadedEntities.get(i);
            String name = entity.getLatest().get(EntityKeyType.ENTITY_FIELD).getOrDefault("name", new TsValue(0, "Invalid")).getValue();
            String alarmActiveTime = entity.getLatest().get(EntityKeyType.ATTRIBUTE).getOrDefault("alarmActiveTime", new TsValue(0, "-1")).getValue();

            Assert.assertEquals("Device" + i, name);
            Assert.assertEquals("1" + i, alarmActiveTime);
        }
    }

    @Test
    public void testCountSchedulerEventsByQuery() throws Exception {
        List<SchedulerEvent> schedulerEvents = new ArrayList<>();
        EntityId originator = new DeviceId(UUID.randomUUID());
        for (int i = 0; i < 97; i++) {
            schedulerEvents.add(doPost("/api/schedulerEvent", createSchedulerEvent(originator, "CUSTOM", "Name " + i), SchedulerEvent.class));
            Thread.sleep(1);
        }
        SchedulerEventFilter filter = new SchedulerEventFilter();

        EntityCountQuery countQuery = new EntityCountQuery(filter);
        countByQueryAndCheck(countQuery, 97);

        filter.setOriginator(AliasEntityId.fromEntityId(originator));
        countByQueryAndCheck(countQuery, 97);

        filter.setEventType("CUSTOM");
        countByQueryAndCheck(countQuery, 97);

        filter.setEventType("NOT_CUSTOM");
        countByQueryAndCheck(countQuery, 0);

        filter.setEventType("CUSTOM");
        filter.setOriginator(AliasEntityId.fromEntityId(new DeviceId(UUID.randomUUID())));
        countByQueryAndCheck(countQuery, 0);
    }

    @Test
    public void testFindSchedulerEventsByQuery() throws Exception {
        List<SchedulerEvent> schedulerEvents = new ArrayList<>();
        EntityId originator = new DeviceId(UUID.randomUUID());
        for (int i = 0; i < 97; i++) {
            schedulerEvents.add(doPost("/api/schedulerEvent", createSchedulerEvent(originator, "CUSTOM", "Name " + i), SchedulerEvent.class));
            Thread.sleep(1);
        }

        SchedulerEventFilter filter = new SchedulerEventFilter();

        EntityDataSortOrder sortOrder = new EntityDataSortOrder(
                new EntityKey(EntityKeyType.ENTITY_FIELD, "createdTime"), EntityDataSortOrder.Direction.ASC
        );
        EntityDataPageLink pageLink = new EntityDataPageLink(10, 0, null, sortOrder);
        List<EntityKey> entityFields = Collections.singletonList(new EntityKey(EntityKeyType.ENTITY_FIELD, "name"));

        EntityDataQuery query = new EntityDataQuery(filter, pageLink, entityFields, null, null);

        PageData<EntityData> data = findByQueryAndCheck(query, 97);
        Assert.assertEquals(10, data.getTotalPages());
        Assert.assertTrue(data.hasNext());
        Assert.assertEquals(10, data.getData().size());

        List<EntityData> loadedEntities = new ArrayList<>(data.getData());
        while (data.hasNext()) {
            query = query.next();
            data = findByQuery(query);
            loadedEntities.addAll(data.getData());
        }
        Assert.assertEquals(97, loadedEntities.size());

        List<EntityId> loadedIds = loadedEntities.stream().map(EntityData::getEntityId).collect(Collectors.toList());
        List<EntityId> originalIds = schedulerEvents.stream().map(SchedulerEvent::getId).collect(Collectors.toList());

        Assert.assertEquals(originalIds, loadedIds);

        List<String> loadedNames = loadedEntities.stream().map(entityData ->
                entityData.getLatest().get(EntityKeyType.ENTITY_FIELD).get("name").getValue()).collect(Collectors.toList());
        List<String> originalNames = schedulerEvents.stream().map(SchedulerEvent::getName).collect(Collectors.toList());

        Assert.assertEquals(originalNames, loadedNames);

        sortOrder = new EntityDataSortOrder(
                new EntityKey(EntityKeyType.ENTITY_FIELD, "name"), EntityDataSortOrder.Direction.DESC
        );

        pageLink = new EntityDataPageLink(10, 0, "Name 1", sortOrder);
        query = new EntityDataQuery(filter, pageLink, entityFields, null, null);
        data = findByQuery(query);
        Assert.assertEquals(11, data.getTotalElements());
        Assert.assertEquals("Name 19", data.getData().get(0).getLatest().get(EntityKeyType.ENTITY_FIELD).get("name").getValue());


        SchedulerEventFilter filter2 = new SchedulerEventFilter();
        filter2.setOriginator(AliasEntityId.fromEntityId(originator));

        EntityDataSortOrder sortOrder2 = new EntityDataSortOrder(
                new EntityKey(EntityKeyType.ENTITY_FIELD, "createdTime"), EntityDataSortOrder.Direction.ASC
        );
        EntityDataPageLink pageLink2 = new EntityDataPageLink(10, 0, null, sortOrder2);
        List<EntityKey> entityFields2 = Collections.singletonList(new EntityKey(EntityKeyType.ENTITY_FIELD, "name"));

        EntityDataQuery query2 = new EntityDataQuery(filter2, pageLink2, entityFields2, null, null);

        PageData<EntityData> data2 =
                findByQuery(query2);

        Assert.assertEquals(97, data2.getTotalElements());
        Assert.assertEquals(10, data2.getTotalPages());
        Assert.assertTrue(data2.hasNext());
        Assert.assertEquals(10, data2.getData().size());
    }


    private SchedulerEvent createSchedulerEvent(EntityId originator, String type, String name) {
        SchedulerEvent schedulerEvent = new SchedulerEvent();
        schedulerEvent.setTenantId(tenantId);
        schedulerEvent.setOriginatorId(originator);
        schedulerEvent.setName(name);
        schedulerEvent.setType(type);
        ObjectNode schedule = JacksonUtil.newObjectNode();
        schedule.put("startTime", System.currentTimeMillis());
        schedule.put("timezone", "UTC");
        SchedulerRepeat schedulerRepeat = new MonthlyRepeat();
        schedule.set("repeat", JacksonUtil.valueToTree(schedulerRepeat));
        schedulerEvent.setSchedule(schedule);
        return schedulerEvent;
    }

    @Test
    public void givenInvalidEntityDataPageLink_thenReturnError() throws Exception {
        DeviceTypeFilter filter = new DeviceTypeFilter();
        filter.setDeviceTypes(List.of("default"));
        filter.setDeviceNameFilter("");

        String invalidSortProperty = "created(Time)";
        EntityDataSortOrder sortOrder = new EntityDataSortOrder(
                new EntityKey(EntityKeyType.ENTITY_FIELD, invalidSortProperty), EntityDataSortOrder.Direction.ASC
        );
        EntityDataPageLink pageLink = new EntityDataPageLink(10, 0, null, sortOrder);
        List<EntityKey> entityFields = Collections.singletonList(new EntityKey(EntityKeyType.ENTITY_FIELD, "name"));
        List<EntityKey> latestValues = Collections.singletonList(new EntityKey(EntityKeyType.ATTRIBUTE, "temperature"));
        EntityDataQuery query = new EntityDataQuery(filter, pageLink, entityFields, latestValues, null);

        ResultActions result = doPost("/api/entitiesQuery/find", query).andExpect(status().isBadRequest());
        assertThat(getErrorMessage(result)).contains("Invalid").contains("sort property");
    }

    @Test
    public void testFindQueueStatsEntitiesByQuery() throws Exception {
        List<QueueStats> queueStatsList = new ArrayList<>();
        for (int i = 0; i < 97; i++) {
            QueueStats queueStats = new QueueStats();
            queueStats.setQueueName("test" + StringUtils.randomAlphabetic(5));
            queueStats.setServiceId(StringUtils.randomAlphabetic(5));
            queueStats.setTenantId(tenantId);
            queueStatsList.add(queueStatsService.save(tenantId, queueStats));
            Thread.sleep(1);
        }

        EntityTypeFilter entityTypeFilter = new EntityTypeFilter();
        entityTypeFilter.setEntityType(EntityType.QUEUE_STATS);

        EntityDataSortOrder sortOrder = new EntityDataSortOrder(
                new EntityKey(EntityKeyType.ENTITY_FIELD, "queueName"), EntityDataSortOrder.Direction.ASC
        );
        EntityDataPageLink pageLink = new EntityDataPageLink(10, 0, null, sortOrder);
        List<EntityKey> entityFields = Arrays.asList(new EntityKey(EntityKeyType.ENTITY_FIELD, "name"), new EntityKey(EntityKeyType.ENTITY_FIELD, "queueName"),
                new EntityKey(EntityKeyType.ENTITY_FIELD, "serviceId"));
        List<KeyFilter> keyFilters = Collections.singletonList(
                getEntityFieldStartsWithFilter("queueName", "test")
        );

        EntityDataQuery query = new EntityDataQuery(entityTypeFilter, pageLink, entityFields, null, keyFilters);

        PageData<EntityData> data = findByQueryAndCheck(query, 97);
        Assert.assertEquals(10, data.getTotalPages());
        Assert.assertTrue(data.hasNext());
        Assert.assertEquals(10, data.getData().size());
        data.getData().forEach(entityData -> {
            String queueName = entityData.getLatest().get(EntityKeyType.ENTITY_FIELD).get("queueName").getValue();
            String serviceId = entityData.getLatest().get(EntityKeyType.ENTITY_FIELD).get("serviceId").getValue();
            assertThat(queueName).isNotBlank();
            assertThat(serviceId).isNotBlank();
            assertThat(entityData.getLatest().get(EntityKeyType.ENTITY_FIELD).get("name").getValue()).isEqualTo(queueName + "_" + serviceId);

        });

        EntityCountQuery countQuery = new EntityCountQuery(entityTypeFilter, keyFilters);
        countByQueryAndCheck(countQuery, 97);
    }

    @Test
    public void testFindDevicesCountByOwnerNameAndOwnerType() throws Exception {
        loginTenantAdmin();
        int numOfDevices = 8;

        for (int i = 0; i < numOfDevices; i++) {
            Device device = new Device();
            String name = "Device" + i;
            device.setName(name);
            device.setType("default");

            Device savedDevice = doPost("/api/device?accessToken=" + name, device, Device.class);
            JsonNode content = JacksonUtil.toJsonNode("{\"alarmActiveTime\": 1" + i + "}");
            doPost("/api/plugins/telemetry/" + EntityType.DEVICE.name() + "/" + savedDevice.getUuidId() + "/SERVER_SCOPE", content)
                    .andExpect(status().isOk());
        }

        DeviceTypeFilter filter = new DeviceTypeFilter();
        filter.setDeviceTypes(List.of("default"));
        filter.setDeviceNameFilter("");

        KeyFilter activeAlarmTimeFilter = getServerAttributeNumericGreaterThanKeyFilter("alarmActiveTime", 5);
        KeyFilter activeAlarmTimeToLongFilter = getServerAttributeNumericGreaterThanKeyFilter("alarmActiveTime", 30);
        KeyFilter tenantOwnerNameFilter = getEntityFieldEqualFilter("ownerName", TEST_TENANT_NAME);
        KeyFilter wrongOwnerNameFilter = getEntityFieldEqualFilter("ownerName", "wrongName");
        KeyFilter tenantOwnerTypeFilter = getEntityFieldEqualFilter("ownerType", "TENANT");
        KeyFilter customerOwnerTypeFilter = getEntityFieldEqualFilter("ownerType", "CUSTOMER");

        // all devices with ownerName = TEST TENANT
        EntityCountQuery query = new EntityCountQuery(filter, List.of(activeAlarmTimeFilter, tenantOwnerNameFilter));
        await().atMost(TIMEOUT, TimeUnit.SECONDS).until(() -> countByQuery(query),
                result -> result == numOfDevices);

        // all devices with ownerName = TEST TENANT
        EntityCountQuery activeAlarmTimeToLongQuery = new EntityCountQuery(filter, List.of(activeAlarmTimeToLongFilter, tenantOwnerNameFilter));
        countByQueryAndCheck(activeAlarmTimeToLongQuery, 0);

        // all devices with wrong ownerName
        EntityCountQuery wrongTenantNameQuery = new EntityCountQuery(filter, List.of(activeAlarmTimeFilter, wrongOwnerNameFilter));
        countByQueryAndCheck(wrongTenantNameQuery, 0);

        // all devices with owner type = TENANT
        EntityCountQuery tenantEntitiesQuery = new EntityCountQuery(filter, List.of(activeAlarmTimeFilter, tenantOwnerTypeFilter));
        countByQueryAndCheck(tenantEntitiesQuery, numOfDevices);

        // all devices with owner type = CUSTOMER
        EntityCountQuery customerEntitiesQuery = new EntityCountQuery(filter, List.of(activeAlarmTimeFilter, customerOwnerTypeFilter));
        countByQueryAndCheck(customerEntitiesQuery, 0);
    }

    @Test
    public void testFindDevicesByDisplayName() throws Exception {
        loginTenantAdmin();
        int numOfDevices = 3;

        for (int i = 0; i < numOfDevices; i++) {
            Device device = new Device();
            String name = "Device" + i;
            device.setName(name);
            device.setLabel("Device Label " + i);
            device.setType("testFindDevicesByDisplayName");

            Device savedDevice = doPost("/api/device?accessToken=" + name, device, Device.class);
        }

        DeviceTypeFilter filter = new DeviceTypeFilter();
        filter.setDeviceTypes(List.of("testFindDevicesByDisplayName"));
        filter.setDeviceNameFilter("");

        KeyFilter displayNameFilter = getEntityFieldEqualFilter("displayName", "Device Label " + 0);

        EntityDataSortOrder sortOrder = new EntityDataSortOrder(
                new EntityKey(EntityKeyType.ENTITY_FIELD, "displayName"), EntityDataSortOrder.Direction.ASC
        );
        EntityDataPageLink pageLink = new EntityDataPageLink(10, 0, null, sortOrder);
        List<EntityKey> entityFields = List.of(new EntityKey(EntityKeyType.ENTITY_FIELD, "name"), new EntityKey(EntityKeyType.ENTITY_FIELD, "displayName"));

        // all devices with ownerName = TEST TENANT
        EntityDataQuery query = new EntityDataQuery(filter, pageLink, entityFields, Collections.emptyList(), Collections.emptyList());
        checkEntitiesByQuery(query, numOfDevices, (i, entity) -> {
            String name = entity.getLatest().get(EntityKeyType.ENTITY_FIELD).getOrDefault("name", new TsValue(0, "Invalid")).getValue();
            String displayName = entity.getLatest().get(EntityKeyType.ENTITY_FIELD).getOrDefault("displayName", new TsValue(0, "Invalid")).getValue();
            Assert.assertEquals("Device" + i, name);
            Assert.assertEquals("Device Label " + i, displayName);
        });

        // all devices with ownerName = TEST TENANT
        EntityDataQuery displayNameFilterQuery = new EntityDataQuery(filter, pageLink, entityFields, Collections.emptyList(), List.of(displayNameFilter));
        checkEntitiesByQuery(displayNameFilterQuery, 1, (i, entity) -> {
            String name = entity.getLatest().get(EntityKeyType.ENTITY_FIELD).getOrDefault("name", new TsValue(0, "Invalid")).getValue();
            String displayName = entity.getLatest().get(EntityKeyType.ENTITY_FIELD).getOrDefault("displayName", new TsValue(0, "Invalid")).getValue();
            Assert.assertEquals("Device" + i, name);
            Assert.assertEquals("Device Label " + i, displayName);
        });
    }

    @Test
    public void testFindUsersByDisplayName() throws Exception {
        loginTenantAdmin();

        User userA = new User();
        userA.setAuthority(Authority.TENANT_ADMIN);
        userA.setFirstName("John");
        userA.setLastName("Doe");
        userA.setEmail("john.doe@tb.org");
        userA = doPost("/api/user", userA, User.class);
        var aId = userA.getId();

        User userB = new User();
        userB.setAuthority(Authority.TENANT_ADMIN);
        userB.setFirstName("John");
        userB.setEmail("john@tb.org");
        userB = doPost("/api/user", userB, User.class);
        var bId = userB.getId();

        User userC = new User();
        userC.setAuthority(Authority.TENANT_ADMIN);
        userC.setLastName("Doe");
        userC.setEmail("doe@tb.org");
        userC = doPost("/api/user", userC, User.class);
        var cId = userC.getId();

        User userD = new User();
        userD.setAuthority(Authority.TENANT_ADMIN);
        userD.setEmail("noname@tb.org");
        userD = doPost("/api/user", userD, User.class);
        var dId = userD.getId();

        EntityTypeFilter filter = new EntityTypeFilter();
        filter.setEntityType(EntityType.USER);

        EntityDataSortOrder sortOrder = new EntityDataSortOrder(
                new EntityKey(EntityKeyType.ENTITY_FIELD, "displayName"), EntityDataSortOrder.Direction.ASC
        );
        EntityDataPageLink pageLink = new EntityDataPageLink(10, 0, null, sortOrder);
        List<EntityKey> entityFields = List.of(new EntityKey(EntityKeyType.ENTITY_FIELD, "displayName"));

        EntityDataQuery query = new EntityDataQuery(filter, pageLink, entityFields, Collections.emptyList(), List.of(getEntityFieldEqualFilter("displayName", "John Doe")));
        checkEntitiesByQuery(query, 1, (i, entity) -> {
            Assert.assertEquals(aId, entity.getEntityId());
            String displayName = entity.getLatest().get(EntityKeyType.ENTITY_FIELD).getOrDefault("displayName", new TsValue(0, "Invalid")).getValue();
            Assert.assertEquals("John Doe", displayName);
        });
        query = new EntityDataQuery(filter, pageLink, entityFields, Collections.emptyList(), List.of(getEntityFieldEqualFilter("displayName", "John")));
        checkEntitiesByQuery(query, 1, (i, entity) -> {
            Assert.assertEquals(bId, entity.getEntityId());
            String displayName = entity.getLatest().get(EntityKeyType.ENTITY_FIELD).getOrDefault("displayName", new TsValue(0, "Invalid")).getValue();
            Assert.assertEquals("John", displayName);
        });
        query = new EntityDataQuery(filter, pageLink, entityFields, Collections.emptyList(), List.of(getEntityFieldEqualFilter("displayName", "Doe")));
        checkEntitiesByQuery(query, 1, (i, entity) -> {
            Assert.assertEquals(cId, entity.getEntityId());
            String displayName = entity.getLatest().get(EntityKeyType.ENTITY_FIELD).getOrDefault("displayName", new TsValue(0, "Invalid")).getValue();
            Assert.assertEquals("Doe", displayName);
        });
        query = new EntityDataQuery(filter, pageLink, entityFields, Collections.emptyList(), List.of(getEntityFieldEqualFilter("displayName", "noname@tb.org")));
        checkEntitiesByQuery(query, 1, (i, entity) -> {
            Assert.assertEquals(dId, entity.getEntityId());
            String displayName = entity.getLatest().get(EntityKeyType.ENTITY_FIELD).getOrDefault("displayName", new TsValue(0, "Invalid")).getValue();
            Assert.assertEquals("noname@tb.org", displayName);
        });
    }

    @Test
    public void testFindDevicesByOwnerNameAndOwnerType() throws Exception {
        loginTenantAdmin();
        int numOfDevices = 3;

        for (int i = 0; i < numOfDevices; i++) {
            Device device = new Device();
            String name = "Device" + i;
            device.setName(name);
            device.setType("default");

            Device savedDevice = doPost("/api/device?accessToken=" + name, device, Device.class);
            JsonNode content = JacksonUtil.toJsonNode("{\"alarmActiveTime\": 1" + i + "}");
            doPost("/api/plugins/telemetry/" + EntityType.DEVICE.name() + "/" + savedDevice.getUuidId() + "/SERVER_SCOPE", content)
                    .andExpect(status().isOk());
        }

        DeviceTypeFilter filter = new DeviceTypeFilter();
        filter.setDeviceTypes(List.of("default"));
        filter.setDeviceNameFilter("");

        KeyFilter activeAlarmTimeFilter = getServerAttributeNumericGreaterThanKeyFilter("alarmActiveTime", 5);
        KeyFilter tenantOwnerNameFilter = getEntityFieldEqualFilter("ownerName", TEST_TENANT_NAME);
        KeyFilter wrongOwnerNameFilter = getEntityFieldEqualFilter("ownerName", "wrongName");
        KeyFilter tenantOwnerTypeFilter = getEntityFieldEqualFilter("ownerType", "TENANT");
        KeyFilter customerOwnerTypeFilter = getEntityFieldEqualFilter("ownerType", "CUSTOMER");

        EntityDataSortOrder sortOrder = new EntityDataSortOrder(
                new EntityKey(EntityKeyType.ENTITY_FIELD, "createdTime"), EntityDataSortOrder.Direction.ASC
        );
        EntityDataPageLink pageLink = new EntityDataPageLink(10, 0, null, sortOrder);
        List<EntityKey> entityFields = List.of(new EntityKey(EntityKeyType.ENTITY_FIELD, "name"), new EntityKey(EntityKeyType.ENTITY_FIELD, "ownerName"),
                new EntityKey(EntityKeyType.ENTITY_FIELD, "ownerType"));
        List<EntityKey> latestValues = Collections.singletonList(new EntityKey(EntityKeyType.ATTRIBUTE, "alarmActiveTime"));

        // all devices with ownerName = TEST TENANT
        EntityDataQuery query = new EntityDataQuery(filter, pageLink, entityFields, latestValues, List.of(activeAlarmTimeFilter, tenantOwnerNameFilter));
        BiConsumer<Integer, EntityData> checkFunction = (i, entity) -> {
            String name = entity.getLatest().get(EntityKeyType.ENTITY_FIELD).getOrDefault("name", new TsValue(0, "Invalid")).getValue();
            String ownerName = entity.getLatest().get(EntityKeyType.ENTITY_FIELD).getOrDefault("ownerName", new TsValue(0, "Invalid")).getValue();
            String ownerType = entity.getLatest().get(EntityKeyType.ENTITY_FIELD).getOrDefault("ownerType", new TsValue(0, "Invalid")).getValue();
            String alarmActiveTime = entity.getLatest().get(EntityKeyType.ATTRIBUTE).getOrDefault("alarmActiveTime", new TsValue(0, "-1")).getValue();

            Assert.assertEquals("Device" + i, name);
            Assert.assertEquals(TEST_TENANT_NAME, ownerName);
            Assert.assertEquals("TENANT", ownerType);
            Assert.assertEquals("1" + i, alarmActiveTime);
        };
        checkEntitiesByQuery(query, numOfDevices, checkFunction);

        // all devices with wrong ownerName
        EntityDataQuery wrongTenantNameQuery = new EntityDataQuery(filter, pageLink, entityFields, latestValues, List.of(activeAlarmTimeFilter, wrongOwnerNameFilter));
        checkEntitiesByQuery(wrongTenantNameQuery, 0, null);

        // all devices with owner type = TENANT
        EntityDataQuery tenantEntitiesQuery = new EntityDataQuery(filter, pageLink, entityFields, latestValues, List.of(activeAlarmTimeFilter, tenantOwnerTypeFilter));
        checkEntitiesByQuery(tenantEntitiesQuery, numOfDevices, checkFunction);

        // all devices with owner type = CUSTOMER
        EntityDataQuery customerEntitiesQuery = new EntityDataQuery(filter, pageLink, entityFields, latestValues, List.of(activeAlarmTimeFilter, customerOwnerTypeFilter));
        checkEntitiesByQuery(customerEntitiesQuery, 0, null);
    }

    @Test
    public void testFindDashboardsByOwnerNameAndOwnerType() throws Exception {
        loginTenantAdmin();
        Dashboard tenantDashboard = new Dashboard();
        tenantDashboard.setTitle("Tenant dashboard");
        doPost("/api/dashboard", tenantDashboard, Dashboard.class);

        Dashboard legacyTenantDashboard = new Dashboard();
        legacyTenantDashboard.setTitle("Legacy tenant dashboard");
        legacyTenantDashboard = doPost("/api/dashboard", legacyTenantDashboard, Dashboard.class);
        jdbcTemplate.update("UPDATE dashboard SET customer_id = NULL WHERE id = ?", legacyTenantDashboard.getUuidId());

        Dashboard customerDashboard = new Dashboard();
        customerDashboard.setTitle("Customer dashboard");
        customerDashboard.setCustomerId(customerId);
        doPost("/api/dashboard", customerDashboard, Dashboard.class);

        EntityTypeFilter filter = new EntityTypeFilter();
        filter.setEntityType(EntityType.DASHBOARD);
        EntityDataSortOrder sortOrder = new EntityDataSortOrder(
                new EntityKey(EntityKeyType.ENTITY_FIELD, "title"), EntityDataSortOrder.Direction.ASC
        );
        EntityDataPageLink pageLink = new EntityDataPageLink(10, 0, null, sortOrder);
        List<EntityKey> entityFields = List.of(new EntityKey(EntityKeyType.ENTITY_FIELD, "title"),
                new EntityKey(EntityKeyType.ENTITY_FIELD, "ownerName"), new EntityKey(EntityKeyType.ENTITY_FIELD, "ownerType"));
        EntityDataQuery query = new EntityDataQuery(filter, pageLink, entityFields, null, null);

        PageData<EntityData> result = findByQueryAndCheck(query, 3);
        List<List<String>> owners = result.getData().stream()
                .map(entity -> entity.getLatest().get(EntityKeyType.ENTITY_FIELD))
                .map(fields -> List.of(fields.get("title").getValue(), fields.get("ownerName").getValue(), fields.get("ownerType").getValue()))
                .toList();
        assertThat(owners).containsExactly(
                List.of("Customer dashboard", "Customer", "CUSTOMER"),
                List.of("Legacy tenant dashboard", TEST_TENANT_NAME, "TENANT"),
                List.of("Tenant dashboard", TEST_TENANT_NAME, "TENANT"));
    }

    @Test
    public void testCountByQueryWithUnsuitableEntityType() throws Exception {
        EntityTypeFilter entityTypeFilter = new EntityTypeFilter();
        EntityCountQuery entityTypeQuery = new EntityCountQuery(entityTypeFilter);
        doPost("/api/entitiesQuery/count", entityTypeQuery).andExpect(status().isBadRequest());

        entityTypeFilter.setEntityType(EntityType.NOTIFICATION);
        countByQueryAndCheck(entityTypeQuery, 0);

        EntityGroupNameFilter groupNameFilter = new EntityGroupNameFilter();
        EntityCountQuery groupNameQuery = new EntityCountQuery(groupNameFilter);
        doPost("/api/entitiesQuery/count", groupNameQuery).andExpect(status().isBadRequest());

        groupNameFilter.setGroupType(EntityType.ALARM);
        countByQueryAndCheck(groupNameQuery, 0);
    }

    @Test
    public void testStateEntityOwnerFilterWithEntityTypeCurrentUser() throws Exception {
        loginSubCustomerAdminUser();
        Asset asset = new Asset();
        asset.setName("Tenant Asset");
        asset.setType("default");
        asset = doPost("/api/asset", asset, Asset.class);

        loginCustomerAdminUser();
        Device device = new Device();
        String name = "Device" + RandomStringUtils.randomAlphabetic(5);
        device.setName(name);
        device.setType("default");

        Device customerDevice = doPost("/api/device?accessToken=" + name, device, Device.class);

        StateEntityOwnerFilter stateEntityOwnerFilter = new StateEntityOwnerFilter();
        stateEntityOwnerFilter.setSingleEntity(AliasEntityId.fromEntityId(customerDevice.getId()));

        List<EntityKey> entityFields = List.of(
                new EntityKey(EntityKeyType.ENTITY_FIELD, "name")
        );

        EntityDataPageLink pageLink = new EntityDataPageLink(1000, 0, null, null);
        EntityDataQuery query = new EntityDataQuery(stateEntityOwnerFilter, pageLink, entityFields, null, null);

        PageData<EntityData> result = findByQueryAndCheck(query, 1);
        String ownerName = result.getData().get(0).getLatest().get(EntityKeyType.ENTITY_FIELD).get("name").getValue();
        assertThat(ownerName).isEqualTo("Customer");

        StateEntityOwnerFilter assetOwnerFilter = new StateEntityOwnerFilter();
        assetOwnerFilter.setSingleEntity(AliasEntityId.fromEntityId(asset.getId()));

        query = new EntityDataQuery(assetOwnerFilter, pageLink, entityFields, null, null);
        PageData<EntityData> assetOwnerQuery = findByQueryAndCheck(query, 1);
        String assetOwner = assetOwnerQuery.getData().get(0).getLatest().get(EntityKeyType.ENTITY_FIELD).get("name").getValue();
        assertThat(assetOwner).isEqualTo("SubCustomer");

        // check filter with singleEntityId having type CURRENT_USER
        StateEntityOwnerFilter currentUserFilter = new StateEntityOwnerFilter();
        currentUserFilter.setSingleEntity(new AliasEntityIdImpl(AliasEntityType.CURRENT_USER, null));
        EntityDataQuery currentUserQuery = new EntityDataQuery(currentUserFilter, pageLink, entityFields, null, null);

        PageData<EntityData> result2 = findByQueryAndCheck(currentUserQuery, 1);
        String ownerName2 = result2.getData().get(0).getLatest().get(EntityKeyType.ENTITY_FIELD).get("name").getValue();
        assertThat(ownerName2).isEqualTo("Customer");

        loginTenantAdmin();
        PageData<EntityData> result3 = findByQueryAndCheck(currentUserQuery, 1);
        String ownerName3 = result3.getData().get(0).getLatest().get(EntityKeyType.ENTITY_FIELD).get("name").getValue();
        assertThat(ownerName3).isEqualTo(TEST_TENANT_NAME);
    }

    @Test
    public void testGetReportInfos() throws Exception {
        loginTenantAdmin();
        ReportTemplate csvTemplate = buildReportTemplate(TbReportFormat.CSV);
        csvTemplate = doPost("/api/reportTemplate", csvTemplate, ReportTemplate.class);

        ReportTemplate pdfTemplate = buildReportTemplate(TbReportFormat.PDF);
        pdfTemplate = doPost("/api/reportTemplate", pdfTemplate, ReportTemplate.class);

        for (int i = 0; i < 5; i++) {
            ReportRequest csvRequest = new ReportRequest();
            csvRequest.setReportTemplateId(csvTemplate.getId());
            doPost("/api/v2/report/request", csvRequest, Job.class);

            ReportRequest pdfRequest = new ReportRequest();
            pdfRequest.setReportTemplateId(pdfTemplate.getId());
            doPost("/api/v2/report/request", pdfRequest, Job.class);
        }
        await().atMost(TIMEOUT, TimeUnit.SECONDS).until(() ->
                        doGetTypedWithPageLink("/api/v2/reportInfos/all?", new TypeReference<PageData<ReportInfo>>() {
                        }, new PageLink(30)),
                result -> result.getData().size() == 10);

        EntityTypeFilter entityTypeFilter = new EntityTypeFilter();
        entityTypeFilter.setEntityType(EntityType.REPORT_TEMPLATE);
        List<EntityKey> entityFields = List.of(
                new EntityKey(EntityKeyType.ENTITY_FIELD, "displayName"),
                new EntityKey(EntityKeyType.ENTITY_FIELD, "name"),
                new EntityKey(EntityKeyType.ENTITY_FIELD, "format")
        );
        EntityDataPageLink pageLink = new EntityDataPageLink(1000, 0, null, null);

        EntityDataQuery query = new EntityDataQuery(entityTypeFilter, pageLink, entityFields, null, null);
        PageData<EntityData> reportTemplates = findByQueryAndCheck(query, 2);
        List<String> reportTemplateNames = reportTemplates.getData().stream().map(entityData -> entityData.getLatest().get(EntityKeyType.ENTITY_FIELD).get("name").getValue()).toList();
        assertThat(reportTemplateNames).containsOnly(csvTemplate.getName(), pdfTemplate.getName());

        List<String> reportTemplateDisplayNames = reportTemplates.getData().stream().map(entityData -> entityData.getLatest().get(EntityKeyType.ENTITY_FIELD).get("displayName").getValue()).toList();
        assertThat(reportTemplateDisplayNames).isEqualTo(reportTemplateNames);

        entityTypeFilter.setEntityType(EntityType.REPORT);
        PageData<EntityData> reports = findByQueryAndCheck(query, 10);
        List<String> reportFormats = reports.getData().stream().map(entityData -> entityData.getLatest().get(EntityKeyType.ENTITY_FIELD).get("format").getValue()).toList();
        assertThat(reportFormats).containsOnly(TbReportFormat.CSV.name(), TbReportFormat.PDF.name());

        List<String> reportDisplayNames = reports.getData().stream().map(entityData -> entityData.getLatest().get(EntityKeyType.ENTITY_FIELD).get("displayName").getValue()).toList();
        assertThat(reportDisplayNames).containsOnly(TEST_PDF_NAME_PATTERN, TEST_CSV_NAME_PATTERN);
    }

    private ReportTemplate buildReportTemplate(TbReportFormat format) {
        ReportTemplate template = new ReportTemplate();
        template.setName(StringUtils.randomAlphabetic(10));
        template.setType(ReportTemplateType.REPORT);
        template.setFormat(format);
        switch (format) {
            case CSV -> {
                CsvReportTemplateConfig configuration = new CsvReportTemplateConfig();
                configuration.setNamePattern(TEST_CSV_NAME_PATTERN);
                configuration.setComponents(new ArrayList<>());
                template.setConfiguration(configuration);
            }
            case PDF -> {
                PdfReportTemplateConfig configuration = new PdfReportTemplateConfig();
                configuration.setComponents(new ArrayList<>());
                configuration.setNamePattern(TEST_PDF_NAME_PATTERN);
                template.setConfiguration(configuration);
            }
        }
        return template;
    }

    private void clearCustomerAdminPermissionGroup() throws Exception {
        loginTenantAdmin();
        doDelete("/api/groupPermission/" + groupPermission.getUuidId())
                .andExpect(status().isOk());
        doDelete("/api/entityGroup/" + entityGroup.getUuidId())
                .andExpect(status().isOk());
        doDelete("/api/role/" + role.getUuidId())
                .andExpect(status().isOk());
    }

    private void loginCustomerAdministrator() throws Exception {
        if (savedCustomerAdministrator == null) {
            savedCustomerAdministrator = createCustomerAdministrator(
                    tenantId,
                    customerId,
                    CUSTOMER_ADMIN_EMAIL,
                    CUSTOMER_ADMIN_PASSWORD
            );
        }
        login(savedCustomerAdministrator.getEmail(), CUSTOMER_ADMIN_PASSWORD);
    }

    private User createCustomerAdministrator(TenantId tenantId, CustomerId customerId, String email, String pass) throws Exception {
        loginTenantAdmin();

        User user = new User();
        user.setEmail(email);
        user.setTenantId(tenantId);
        user.setCustomerId(customerId);
        user.setFirstName("customer");
        user.setLastName("admin");
        user.setAuthority(Authority.CUSTOMER_USER);

        user = createUser(user, pass, entityGroup.getId());
        customerAdminUserId = user.getId();
        resetTokens();

        return user;
    }

    private void checkEntitiesByQuery(EntityDataQuery query, int expectedNumOfDevices, BiConsumer<Integer, EntityData> checkFunction) throws Exception {
        await()
                .alias("data by query")
                .atMost(30, TimeUnit.SECONDS)
                .until(() -> {
                    var data = findByQuery(query);
                    var loadedEntities = new ArrayList<>(data.getData());
                    return loadedEntities.size() == expectedNumOfDevices;
                });
        if (expectedNumOfDevices == 0) {
            return;
        }
        var data = findByQuery(query);
        var loadedEntities = new ArrayList<>(data.getData());

        Assert.assertEquals(expectedNumOfDevices, loadedEntities.size());

        for (int i = 0; i < expectedNumOfDevices; i++) {
            checkFunction.accept(i, loadedEntities.get(i));
        }
    }

    private void checkEntitiesByQuery(EntityDataQuery query, int expectedNumOfDevices, String expectedOwnerName, String expectedOwnerType) throws Exception {
        await()
                .alias("data by query")
                .atMost(30, TimeUnit.SECONDS)
                .until(() -> {
                    var data = findByQuery(query);
                    var loadedEntities = new ArrayList<>(data.getData());
                    return loadedEntities.size() == expectedNumOfDevices;
                });
        if (expectedNumOfDevices == 0) {
            return;
        }
        var data = findByQuery(query);
        var loadedEntities = new ArrayList<>(data.getData());

        Assert.assertEquals(expectedNumOfDevices, loadedEntities.size());

        for (int i = 0; i < expectedNumOfDevices; i++) {
            var entity = loadedEntities.get(i);
            String name = entity.getLatest().get(EntityKeyType.ENTITY_FIELD).getOrDefault("name", new TsValue(0, "Invalid")).getValue();
            String ownerName = entity.getLatest().get(EntityKeyType.ENTITY_FIELD).getOrDefault("ownerName", new TsValue(0, "Invalid")).getValue();
            String ownerType = entity.getLatest().get(EntityKeyType.ENTITY_FIELD).getOrDefault("ownerType", new TsValue(0, "Invalid")).getValue();
            String alarmActiveTime = entity.getLatest().get(EntityKeyType.ATTRIBUTE).getOrDefault("alarmActiveTime", new TsValue(0, "-1")).getValue();

            Assert.assertEquals("Device" + i, name);
            Assert.assertEquals(expectedOwnerName, ownerName);
            Assert.assertEquals(expectedOwnerType, ownerType);
            Assert.assertEquals("1" + i, alarmActiveTime);
        }
    }

    protected PageData<EntityData> findByQuery(EntityDataQuery query) throws Exception {
        return doPostWithTypedResponse("/api/entitiesQuery/find", query, new TypeReference<>() {});
    }

    protected PageData<AlarmData> findAlarmsByQuery(AlarmDataQuery query) throws Exception {
        return doPostWithTypedResponse("/api/alarmsQuery/find", query, new TypeReference<>() {});
    }

    protected PageData<EntityData> findByQueryAndCheck(EntityDataQuery query, int expectedResultSize) throws Exception {
        PageData<EntityData> result = findByQuery(query);
        assertThat(result.getTotalElements()).isEqualTo(expectedResultSize);
        return result;
    }

    protected PageData<AlarmData> findAlarmsByQueryAndCheck(AlarmDataQuery query, int expectedResultSize) throws Exception {
        PageData<AlarmData> result = findAlarmsByQuery(query);
        assertThat(result.getTotalElements()).isEqualTo(expectedResultSize);
        return result;
    }

    protected Long countByQuery(EntityCountQuery countQuery) throws Exception {
        return doPostWithResponse("/api/entitiesQuery/count", countQuery, Long.class);
    }

    protected Long countAlarmsByQuery(AlarmCountQuery countQuery) throws Exception {
        return doPostWithResponse("/api/alarmsQuery/count", countQuery, Long.class);
    }

    protected Long countByQueryAndCheck(EntityCountQuery query, long expectedResult) throws Exception {
        Long result = countByQuery(query);
        assertThat(result).isEqualTo(expectedResult);
        return result;
    }

    protected Long countAlarmsByQueryAndCheck(AlarmCountQuery query, long expectedResult) throws Exception {
        Long result = countAlarmsByQuery(query);
        assertThat(result).isEqualTo(expectedResult);
        return result;
    }

    protected void verifyAvailableKeysByQueryV2(ThrowingRunnable assertion) throws Throwable {
        assertion.run();
    }

    private KeyFilter getEntityFieldEqualFilter(String keyName, String value) {
        return getEntityFieldKeyFilter(keyName, value, StringFilterPredicate.StringOperation.EQUAL);
    }

    private KeyFilter getEntityFieldStartsWithFilter(String keyName, String value) {
        return getEntityFieldKeyFilter(keyName, value, StringFilterPredicate.StringOperation.STARTS_WITH);
    }

    private KeyFilter getEntityFieldKeyFilter(String keyName, String value, StringFilterPredicate.StringOperation operation) {
        KeyFilter filter = new KeyFilter();
        filter.setKey(new EntityKey(EntityKeyType.ENTITY_FIELD, keyName));
        filter.setValueType(EntityKeyValueType.STRING);
        StringFilterPredicate predicate = new StringFilterPredicate();
        predicate.setValue(FilterPredicateValue.fromString(value));
        predicate.setOperation(operation);
        filter.setPredicate(predicate);
        return filter;
    }

    private KeyFilter getServerAttributeNumericGreaterThanKeyFilter(String attribute, int value) {
        KeyFilter numericFilter = new KeyFilter();
        numericFilter.setKey(new EntityKey(EntityKeyType.SERVER_ATTRIBUTE, attribute));
        numericFilter.setValueType(EntityKeyValueType.NUMERIC);
        NumericFilterPredicate predicate = new NumericFilterPredicate();
        predicate.setValue(FilterPredicateValue.fromDouble(value));
        predicate.setOperation(NumericFilterPredicate.NumericOperation.GREATER);
        numericFilter.setPredicate(predicate);
        return numericFilter;
    }

    private KeyFilter buildStringKeyFilter(EntityKeyType entityKeyType, String name, StringFilterPredicate.StringOperation operation, String value) {
        KeyFilter nameFilter = new KeyFilter();
        nameFilter.setKey(new EntityKey(entityKeyType, name));
        StringFilterPredicate predicate = new StringFilterPredicate();
        predicate.setOperation(operation);
        predicate.setValue(FilterPredicateValue.fromString(value));
        nameFilter.setPredicate(predicate);
        return nameFilter;
    }

    // --- findAvailableEntityKeysV2 tests ---

    @Test
    public void testFindAvailableKeysByQueryV2() throws Throwable {
        // GIVEN — two devices matched by query; a third device should not be matched
        var device1 = createDevice("Test device 1");
        var device2 = createDevice("Test device 2");
        var unmatchedDevice = createDevice("Unmatched device");

        // unmatched device has unique keys that must NOT appear in the result
        postTelemetry(unmatchedDevice.getId(), new BasicTsKvEntry(9000, new DoubleDataEntry("unmatchedTs", 999.0)));
        postAttributes(unmatchedDevice.getId(), AttributeScope.SHARED_SCOPE, new StringDataEntry("unmatchedAttr", "nope"));

        // device1: timeseries1 (Double) with two data points, and timeseries2 older data point
        postTelemetry(device1.getId(), new BasicTsKvEntry(1000, new DoubleDataEntry("timeseries1", 10.0)));
        postTelemetry(device1.getId(), new BasicTsKvEntry(2000, new DoubleDataEntry("timeseries1", 20.5)));
        postTelemetry(device1.getId(), new BasicTsKvEntry(1000, new LongDataEntry("timeseries2", 100L)));

        // device2: timeseries2 (Long) with a newer data point, and timeseries3 only on this device
        postTelemetry(device2.getId(), new BasicTsKvEntry(3000, new LongDataEntry("timeseries2", 300L)));
        postTelemetry(device2.getId(), new BasicTsKvEntry(5000, new DoubleDataEntry("timeseries3", 99.9)));

        // device1: SHARED_SCOPE attributes
        postAttributes(device1.getId(), AttributeScope.SHARED_SCOPE,
                new BooleanDataEntry("sharedAttribute1", true), new DoubleDataEntry("sharedAttribute2", 3.14));

        // device2: CLIENT_SCOPE attributes (saved via service to bypass API restriction)
        attributesService.save(tenantId, device2.getId(), AttributeScope.CLIENT_SCOPE, List.of(
                new BaseAttributeKvEntry(new JsonDataEntry("clientAttribute1", "{\"key\":\"val\"}"), System.currentTimeMillis()),
                new BaseAttributeKvEntry(new BooleanDataEntry("clientAttribute2", false), System.currentTimeMillis())
        )).get();

        // device1 also has SERVER_SCOPE attributes (should be omitted by scope filter)
        postAttributes(device1.getId(), AttributeScope.SERVER_SCOPE,
                new StringDataEntry("serverAttribute1", "sv1"), new LongDataEntry("serverAttribute2", 42L));

        // WHEN — query matches both devices; request timeseries + only SHARED and CLIENT attribute scopes
        DeviceTypeFilter filter = new DeviceTypeFilter();
        filter.setDeviceTypes(List.of("default"));
        filter.setDeviceNameFilter("Test device");
        EntityDataPageLink pageLink = new EntityDataPageLink(100, 0, null, null);
        EntityDataQuery query = new EntityDataQuery(filter, pageLink, List.of(), null, null);

        // THEN
        verifyAvailableKeysByQueryV2(() -> {
            AvailableEntityKeysV2 result = findAvailableEntityKeysByQueryV2(query,
                    true, true, List.of(AttributeScope.SHARED_SCOPE, AttributeScope.CLIENT_SCOPE), true);

            assertThat(result.totalEntities()).isEqualTo(2);
            assertThat(result.entityTypes()).containsExactly(EntityType.DEVICE);

            // timeseries: keys collected from both devices, samples contain the freshest data points
            assertThat(result.timeseries()).extracting(KeyInfo::key)
                    .containsExactly("timeseries1", "timeseries2", "timeseries3");
            assertThat(result.timeseries()).allSatisfy(ki -> assertThat(ki.sample()).isNotNull());
            assertKeySample(result.timeseries(), "timeseries1", new DoubleNode(20.5), 2000);   // from device1
            assertKeySample(result.timeseries(), "timeseries2", new IntNode(300), 3000);        // from device2 (newer)
            assertKeySample(result.timeseries(), "timeseries3", new DoubleNode(99.9), 5000);    // only on device2

            // SERVER_SCOPE must be fully omitted from the response
            assertThat(result.attributes()).containsOnlyKeys(AttributeScope.SHARED_SCOPE, AttributeScope.CLIENT_SCOPE);

            // SHARED_SCOPE: from device1 (alphabetical order)
            assertThat(result.attributes().get(AttributeScope.SHARED_SCOPE))
                    .extracting(KeyInfo::key).containsExactly("sharedAttribute1", "sharedAttribute2");
            assertKeySample(result.attributes().get(AttributeScope.SHARED_SCOPE), "sharedAttribute1", BooleanNode.TRUE);
            assertKeySample(result.attributes().get(AttributeScope.SHARED_SCOPE), "sharedAttribute2", new DoubleNode(3.14));

            // CLIENT_SCOPE: from device2 (alphabetical order)
            assertThat(result.attributes().get(AttributeScope.CLIENT_SCOPE))
                    .extracting(KeyInfo::key).containsExactly("clientAttribute1", "clientAttribute2");
            assertKeySample(result.attributes().get(AttributeScope.CLIENT_SCOPE), "clientAttribute1", JacksonUtil.toJsonNode("{\"key\":\"val\"}"));
            assertKeySample(result.attributes().get(AttributeScope.CLIENT_SCOPE), "clientAttribute2", BooleanNode.FALSE);
        });
    }

    @Test
    public void testFindAvailableKeysByQueryV2_withoutSamples() throws Throwable {
        // GIVEN
        var device = createDevice("Test device");
        postTelemetry(device.getId(), new BasicTsKvEntry(System.currentTimeMillis(), new DoubleDataEntry("temperature", 10.0)));
        postAttributes(device.getId(), AttributeScope.SERVER_SCOPE, new StringDataEntry("firmware", "v1.0"));

        // THEN
        verifyAvailableKeysByQueryV2(() -> {
            AvailableEntityKeysV2 result = findAvailableEntityKeysByQueryV2(
                    buildDeviceQuery("Test device"), true, true, null, false);

            assertThat(result.totalEntities()).isEqualTo(1);
            assertThat(result.timeseries()).allSatisfy(ki -> assertThat(ki.sample()).isNull());
            assertThat(result.attributes().get(AttributeScope.SERVER_SCOPE))
                    .allSatisfy(ki -> assertThat(ki.sample()).isNull());
        });
    }

    @Test
    public void testFindAvailableKeysByQueryV2_timeseriesOnly() throws Throwable {
        // GIVEN
        var device = createDevice("Test device");
        postTelemetry(device.getId(), new BasicTsKvEntry(System.currentTimeMillis(), new DoubleDataEntry("temperature", 10.0)));
        postAttributes(device.getId(), AttributeScope.SERVER_SCOPE, new StringDataEntry("firmware", "v1.0"));

        // THEN
        verifyAvailableKeysByQueryV2(() -> {
            AvailableEntityKeysV2 result = findAvailableEntityKeysByQueryV2(
                    buildDeviceQuery("Test device"), true, false, null, false);

            assertThat(result.totalEntities()).isEqualTo(1);
            assertThat(result.timeseries()).extracting(KeyInfo::key).contains("temperature");
            assertThat(result.attributes()).isNull();
        });
    }

    @Test
    public void testFindAvailableKeysByQueryV2_attributesOnly() throws Throwable {
        // GIVEN
        var device = createDevice("Test device");
        postTelemetry(device.getId(), new BasicTsKvEntry(System.currentTimeMillis(), new DoubleDataEntry("temperature", 10.0)));
        postAttributes(device.getId(), AttributeScope.SERVER_SCOPE, new StringDataEntry("firmware", "v1.0"));

        // THEN
        verifyAvailableKeysByQueryV2(() -> {
            AvailableEntityKeysV2 result = findAvailableEntityKeysByQueryV2(
                    buildDeviceQuery("Test device"), false, true, null, false);

            assertThat(result.totalEntities()).isEqualTo(1);
            assertThat(result.timeseries()).isNull();
            assertThat(result.attributes().get(AttributeScope.SERVER_SCOPE))
                    .extracting(KeyInfo::key).contains("firmware");
        });
    }

    @Test
    public void testFindAvailableKeysByQueryV2_noMatchingEntities() throws Throwable {
        // THEN
        verifyAvailableKeysByQueryV2(() -> {
            AvailableEntityKeysV2 result = findAvailableEntityKeysByQueryV2(
                    buildDeviceQuery("NonExistentDevice_" + UUID.randomUUID()), true, true, null, true);

            assertThat(result.totalEntities()).isEqualTo(0);
            assertThat(result.entityTypes()).isEmpty();
            assertThat(result.timeseries()).isEmpty();
            assertThat(result.attributes()).isEmpty();
        });
    }

    @Test
    public void testFindAvailableKeysByQueryV2_assetUsesServerScopeOnly() throws Throwable {
        // GIVEN
        var asset = new Asset();
        asset.setName("Test asset");
        asset.setType("default");
        asset = doPost("/api/asset", asset, Asset.class);
        postAttributes(asset.getId(), AttributeScope.SERVER_SCOPE, new StringDataEntry("location", "warehouse"));

        // WHEN
        var filter = new SingleEntityFilter();
        filter.setSingleEntity(AliasEntityId.fromEntityId(asset.getId()));
        var query = new EntityDataQuery(filter, new EntityDataPageLink(1, 0, null, null), Collections.emptyList(), null, null);

        // THEN
        verifyAvailableKeysByQueryV2(() -> {
            AvailableEntityKeysV2 result = findAvailableEntityKeysByQueryV2(query, false, true, null, false);

            assertThat(result.totalEntities()).isEqualTo(1);
            assertThat(result.entityTypes()).containsExactly(EntityType.ASSET);
            assertThat(result.attributes()).containsOnlyKeys(AttributeScope.SERVER_SCOPE);
            assertThat(result.attributes().get(AttributeScope.SERVER_SCOPE))
                    .extracting(KeyInfo::key).containsExactly("location");
        });
    }

    @Test
    public void testFindAvailableKeysByQueryV2_rejectsWhenNoKeyTypeRequested() throws Exception {
        // WHEN / THEN
        EntityDataQuery query = buildDeviceQuery("NonExistent");

        doPostAsync("/api/v2/entitiesQuery/find/keys?includeTimeseries=false&includeAttributes=false",
                query, 30_000L).andExpect(status().isBadRequest());
    }

    protected AvailableEntityKeysV2 findAvailableEntityKeysByQueryV2(EntityDataQuery query,
                                                                     boolean includeTimeseries, boolean includeAttributes,
                                                                     List<AttributeScope> scopes, boolean includeSamples) throws Exception {
        StringBuilder url = new StringBuilder("/api/v2/entitiesQuery/find/keys?")
                .append("includeTimeseries=").append(includeTimeseries)
                .append("&includeAttributes=").append(includeAttributes)
                .append("&includeSamples=").append(includeSamples);
        if (scopes != null) {
            for (AttributeScope scope : scopes) {
                url.append("&scopes=").append(scope);
            }
        }
        return doPostAsyncWithTypedResponse(url.toString(), query,
                new TypeReference<>() {}, status().isOk());
    }

    private static void assertKeySample(List<KeyInfo> keys, String expectedKey, JsonNode expectedValue, long expectedTs) {
        KeyInfo keyInfo = findKeyInfo(keys, expectedKey);
        assertThat(keyInfo.sample()).isNotNull();
        assertThat(keyInfo.sample().value()).isEqualTo(expectedValue);
        assertThat(keyInfo.sample().ts()).isEqualTo(expectedTs);
    }

    private static void assertKeySample(List<KeyInfo> keys, String expectedKey, JsonNode expectedValue) {
        KeyInfo keyInfo = findKeyInfo(keys, expectedKey);
        assertThat(keyInfo.sample()).isNotNull();
        assertThat(keyInfo.sample().value()).isEqualTo(expectedValue);
        assertThat(keyInfo.sample().ts()).isGreaterThan(0);
    }

    private static KeyInfo findKeyInfo(List<KeyInfo> keys, String key) {
        return keys.stream()
                .filter(ki -> ki.key().equals(key)).findFirst().orElseThrow();
    }

    private static EntityDataQuery buildDeviceQuery(String deviceName) {
        var filter = new DeviceTypeFilter();
        filter.setDeviceTypes(Collections.singletonList("default"));
        filter.setDeviceNameFilter(deviceName);
        return new EntityDataQuery(filter, new EntityDataPageLink(1, 0, null, null), Collections.emptyList(), null, null);
    }

    // --- OR conditions tests ---

    private Device createDeviceWithSharedAttributes(String name, String type, String sharedAttributesPayload) throws Exception {
        Device device = new Device();
        device.setName(name);
        device.setType(type);
        device = doPost("/api/device", device, Device.class);
        if (sharedAttributesPayload != null) {
            doPost("/api/plugins/telemetry/" + device.getId() + "/" + DataConstants.SHARED_SCOPE,
                    sharedAttributesPayload, String.class, status().isOk());
        }
        return device;
    }

    private Device createDeviceWithTimeseries(String name, String type, String timeseriesPayload) throws Exception {
        Device device = new Device();
        device.setName(name);
        device.setType(type);
        device = doPost("/api/device", device, Device.class);
        JsonNode payload = JacksonUtil.toJsonNode(timeseriesPayload);
        doPost("/api/plugins/telemetry/" + EntityType.DEVICE.name() + "/" + device.getUuidId() + "/timeseries/SERVER_SCOPE", payload)
                .andExpect(status().isOk());
        return device;
    }

    private Alarm createAlarm(DeviceId originator, String type, AlarmSeverity severity) throws Exception {
        Alarm alarm = new Alarm();
        alarm.setOriginator(originator);
        alarm.setType(type);
        alarm.setSeverity(severity);
        return doPost("/api/alarm", alarm, Alarm.class);
    }

    private static DeviceTypeFilter deviceTypeFilter(String type) {
        DeviceTypeFilter filter = new DeviceTypeFilter();
        filter.setDeviceTypes(List.of(type));
        filter.setDeviceNameFilter("");
        return filter;
    }

    private static KeyFilter numericKeyFilter(EntityKeyType keyType, String key,
                                              NumericFilterPredicate.NumericOperation operation, double value) {
        KeyFilter keyFilter = new KeyFilter();
        keyFilter.setKey(new EntityKey(keyType, key));
        keyFilter.setValueType(EntityKeyValueType.NUMERIC);
        NumericFilterPredicate predicate = new NumericFilterPredicate();
        predicate.setValue(FilterPredicateValue.fromDouble(value));
        predicate.setOperation(operation);
        keyFilter.setPredicate(predicate);
        return keyFilter;
    }

    private static KeyFilter numericAttributeKeyFilter(String key,
                                                      NumericFilterPredicate.NumericOperation operation, double value) {
        return numericKeyFilter(EntityKeyType.ATTRIBUTE, key, operation, value);
    }

    private static KeyFilter stringKeyFilter(EntityKeyType keyType, String key,
                                             StringFilterPredicate.StringOperation operation, String value) {
        KeyFilter keyFilter = new KeyFilter();
        keyFilter.setKey(new EntityKey(keyType, key));
        keyFilter.setValueType(EntityKeyValueType.STRING);
        StringFilterPredicate predicate = new StringFilterPredicate();
        predicate.setValue(FilterPredicateValue.fromString(value));
        predicate.setOperation(operation);
        keyFilter.setPredicate(predicate);
        return keyFilter;
    }

    private static KeyFilter stringAttributeKeyFilter(String key,
                                                     StringFilterPredicate.StringOperation operation, String value) {
        return stringKeyFilter(EntityKeyType.ATTRIBUTE, key, operation, value);
    }

    private static EntityDataPageLink pageLinkSortedByName(int pageSize, int page, String textSearch) {
        EntityDataSortOrder sortOrder = new EntityDataSortOrder(
                new EntityKey(EntityKeyType.ENTITY_FIELD, "name"), EntityDataSortOrder.Direction.ASC);
        return new EntityDataPageLink(pageSize, page, textSearch, sortOrder);
    }

    private static List<EntityKey> nameEntityField() {
        return Collections.singletonList(new EntityKey(EntityKeyType.ENTITY_FIELD, "name"));
    }

    private static List<String> extractNames(PageData<EntityData> result) {
        return result.getData().stream()
                .map(e -> e.getLatest().get(EntityKeyType.ENTITY_FIELD).get("name").getValue())
                .collect(Collectors.toList());
    }

    @Test
    public void testCountEntitiesWithOrKeyFiltersOperation() throws Exception {
        String type = "orTestType";
        createDeviceWithSharedAttributes("OrTestDeviceA", type, "{\"temperature\":60}");
        createDeviceWithSharedAttributes("OrTestDeviceB", type, "{\"temperature\":5}");
        createDeviceWithSharedAttributes("OrTestDeviceC", type, "{\"temperature\":30}");

        List<KeyFilter> keyFilters = List.of(
                numericAttributeKeyFilter("temperature", NumericFilterPredicate.NumericOperation.GREATER, 50),
                numericAttributeKeyFilter("temperature", NumericFilterPredicate.NumericOperation.LESS, 10));

        // OR: deviceA (60>50) and deviceB (5<10) match => count=2
        EntityCountQuery orQuery = new EntityCountQuery(deviceTypeFilter(type), keyFilters, ComplexOperation.OR);
        await().atMost(TIMEOUT, TimeUnit.SECONDS).untilAsserted(() -> countByQueryAndCheck(orQuery, 2));

        // AND: no device has temperature both >50 AND <10 => count=0
        EntityCountQuery andQuery = new EntityCountQuery(deviceTypeFilter(type), keyFilters, ComplexOperation.AND);
        countByQueryAndCheck(andQuery, 0);
    }

    @Test
    public void testFindEntityDataWithOrKeyFiltersOperation() throws Exception {
        String type = "orDataType";
        createDeviceWithSharedAttributes("OrDataDeviceX", type, "{\"status\":\"active\"}");
        createDeviceWithSharedAttributes("OrDataDeviceY", type, "{\"humidity\":80}");
        createDeviceWithSharedAttributes("OrDataDeviceZ", type, null); // no matching attribute

        List<KeyFilter> keyFilters = List.of(
                stringAttributeKeyFilter("status", StringFilterPredicate.StringOperation.EQUAL, "active"),
                numericAttributeKeyFilter("humidity", NumericFilterPredicate.NumericOperation.GREATER, 70));

        // OR: deviceX matches status=active, deviceY matches humidity>70
        EntityDataQuery orQuery = new EntityDataQuery(deviceTypeFilter(type), pageLinkSortedByName(10, 0, null),
                nameEntityField(), null, keyFilters, ComplexOperation.OR);
        await().atMost(TIMEOUT, TimeUnit.SECONDS).untilAsserted(() -> findByQueryAndCheck(orQuery, 2));
        PageData<EntityData> result = findByQueryAndCheck(orQuery, 2);
        assertThat(extractNames(result)).containsExactlyInAnyOrder("OrDataDeviceX", "OrDataDeviceY");
    }

    @Test
    public void testFindEntityDataWithOrDoesNotLeakFilterOnlyEntityFields() throws Exception {
        // Regression test: under OR, an entity-field filter (e.g. label) that isn't declared in
        // entityFields must not leak its value into EntityData.latest[ENTITY_FIELD].
        String type = "orLeakGuardType";
        Device d1 = createDeviceWithSharedAttributes("OrLeakDeviceA", type, "{\"status\":\"active\"}");
        d1.setLabel("leak-label-A");
        doPost("/api/device", d1, Device.class);

        Device d2 = createDeviceWithSharedAttributes("OrLeakDeviceB", type, null);
        d2.setLabel("leak-label-B");
        doPost("/api/device", d2, Device.class);

        List<KeyFilter> keyFilters = List.of(
                stringAttributeKeyFilter("status", StringFilterPredicate.StringOperation.EQUAL, "active"),
                buildStringKeyFilter(EntityKeyType.ENTITY_FIELD, "label", StringFilterPredicate.StringOperation.EQUAL, "leak-label-B"));

        EntityDataQuery orQuery = new EntityDataQuery(deviceTypeFilter(type), pageLinkSortedByName(10, 0, null),
                nameEntityField(), null, keyFilters, ComplexOperation.OR);
        await().atMost(TIMEOUT, TimeUnit.SECONDS).untilAsserted(() -> findByQueryAndCheck(orQuery, 2));
        PageData<EntityData> result = findByQueryAndCheck(orQuery, 2);
        assertThat(extractNames(result)).containsExactlyInAnyOrder("OrLeakDeviceA", "OrLeakDeviceB");
        for (EntityData entity : result.getData()) {
            assertThat(entity.getLatest().get(EntityKeyType.ENTITY_FIELD)).containsOnlyKeys("name");
        }
    }

    @Test
    public void testFindEntityDataWithOrSameKeyFilters() throws Exception {
        String type = "orSameKeyType";
        createDeviceWithSharedAttributes("OrSameKeyDeviceA", type, "{\"temperature\":60}");
        createDeviceWithSharedAttributes("OrSameKeyDeviceB", type, "{\"temperature\":5}");

        // Same key "temperature" with two different predicates exercises the OR-ungrouping path
        List<KeyFilter> keyFilters = List.of(
                numericAttributeKeyFilter("temperature", NumericFilterPredicate.NumericOperation.GREATER, 50),
                numericAttributeKeyFilter("temperature", NumericFilterPredicate.NumericOperation.LESS, 10));

        EntityDataQuery orQuery = new EntityDataQuery(deviceTypeFilter(type), pageLinkSortedByName(10, 0, null),
                nameEntityField(), null, keyFilters, ComplexOperation.OR);
        await().atMost(TIMEOUT, TimeUnit.SECONDS).untilAsserted(() -> findByQueryAndCheck(orQuery, 2));
        PageData<EntityData> result = findByQueryAndCheck(orQuery, 2);
        assertThat(extractNames(result)).containsExactlyInAnyOrder("OrSameKeyDeviceA", "OrSameKeyDeviceB");
    }

    @Test
    public void testCountEntitiesWithoutKeyFiltersOperation() throws Exception {
        String type = "backCompatType";
        createDeviceWithSharedAttributes("BackCompatDeviceA", type, "{\"temperature\":60}");
        createDeviceWithSharedAttributes("BackCompatDeviceB", type, "{\"temperature\":5}");

        List<KeyFilter> keyFilters = List.of(
                numericAttributeKeyFilter("temperature", NumericFilterPredicate.NumericOperation.GREATER, 50),
                numericAttributeKeyFilter("temperature", NumericFilterPredicate.NumericOperation.LESS, 10));

        // Await attribute propagation via an OR query that should find 2 when propagated
        EntityCountQuery orCheckQuery = new EntityCountQuery(deviceTypeFilter(type), keyFilters, ComplexOperation.OR);
        await().atMost(TIMEOUT, TimeUnit.SECONDS).untilAsserted(() -> countByQueryAndCheck(orCheckQuery, 2));

        // Query without keyFiltersOperation (null) -- should behave as AND
        EntityCountQuery nullOpQuery = new EntityCountQuery(deviceTypeFilter(type), keyFilters);
        Long nullResult = countByQueryAndCheck(nullOpQuery, 0);

        // Query with explicit AND -- should produce the same result
        EntityCountQuery andOpQuery = new EntityCountQuery(deviceTypeFilter(type), keyFilters, ComplexOperation.AND);
        Long andResult = countByQueryAndCheck(andOpQuery, 0);

        Assert.assertEquals(nullResult, andResult);
    }

    @Test
    public void testAlarmDataQueryWithOrKeyFiltersOperation() throws Exception {
        loginTenantAdmin();

        String type = "orAlarmType";
        Device deviceHot = createDeviceWithSharedAttributes("OrAlarmDeviceHot", type, "{\"temperature\":60}");
        Device deviceCold = createDeviceWithSharedAttributes("OrAlarmDeviceCold", type, "{\"temperature\":5}");
        Device deviceMid = createDeviceWithSharedAttributes("OrAlarmDeviceMid", type, "{\"temperature\":30}");

        createAlarm(deviceHot.getId(), "highTemp", AlarmSeverity.CRITICAL);
        createAlarm(deviceCold.getId(), "lowTemp", AlarmSeverity.WARNING);
        createAlarm(deviceMid.getId(), "normalTemp", AlarmSeverity.WARNING);

        List<KeyFilter> keyFilters = List.of(
                numericAttributeKeyFilter("temperature", NumericFilterPredicate.NumericOperation.GREATER, 50),
                numericAttributeKeyFilter("temperature", NumericFilterPredicate.NumericOperation.LESS, 10));

        AlarmDataPageLink pageLink = new AlarmDataPageLink();
        pageLink.setPage(0);
        pageLink.setPageSize(100);
        pageLink.setSortOrder(new EntityDataSortOrder(new EntityKey(EntityKeyType.ALARM_FIELD, "createdTime")));
        List<EntityKey> alarmFields = List.of(new EntityKey(EntityKeyType.ALARM_FIELD, "type"));

        // OR query: should return alarms for deviceHot (60>50) and deviceCold (5<10) = 2 alarms
        AlarmDataQuery orAlarmQuery = new AlarmDataQuery(deviceTypeFilter(type), pageLink, null, null, keyFilters, alarmFields, ComplexOperation.OR);
        await().atMost(TIMEOUT, TimeUnit.SECONDS).untilAsserted(() -> findAlarmsByQueryAndCheck(orAlarmQuery, 2));
        PageData<AlarmData> alarmResult = findAlarmsByQueryAndCheck(orAlarmQuery, 2);
        List<String> alarmTypes = alarmResult.getData().stream().map(AlarmData::getType).collect(Collectors.toList());
        assertThat(alarmTypes).containsExactlyInAnyOrder("highTemp", "lowTemp");

        // AND query: no device has temp both >50 AND <10 => 0 alarms
        AlarmDataQuery andAlarmQuery = new AlarmDataQuery(deviceTypeFilter(type), pageLink, null, null, keyFilters, alarmFields, ComplexOperation.AND);
        findAlarmsByQueryAndCheck(andAlarmQuery, 0);
    }

    @Test
    public void testCountAlarmsByQueryWithOrKeyFiltersOperation() throws Exception {
        loginTenantAdmin();

        String type = "orAlarmCntType";
        Device deviceHot = createDeviceWithSharedAttributes("OrAlarmCntDeviceHot", type, "{\"temperature\":60}");
        Device deviceCold = createDeviceWithSharedAttributes("OrAlarmCntDeviceCold", type, "{\"temperature\":5}");
        Device deviceMid = createDeviceWithSharedAttributes("OrAlarmCntDeviceMid", type, "{\"temperature\":30}");

        // 2 alarms for deviceHot, 1 for deviceCold, 1 for deviceMid
        createAlarm(deviceHot.getId(), "highTemp1", AlarmSeverity.CRITICAL);
        createAlarm(deviceHot.getId(), "highTemp2", AlarmSeverity.CRITICAL);
        createAlarm(deviceCold.getId(), "lowTemp", AlarmSeverity.WARNING);
        createAlarm(deviceMid.getId(), "normalTemp", AlarmSeverity.WARNING);

        List<KeyFilter> keyFilters = List.of(
                numericAttributeKeyFilter("temperature", NumericFilterPredicate.NumericOperation.GREATER, 50),
                numericAttributeKeyFilter("temperature", NumericFilterPredicate.NumericOperation.LESS, 10));

        // OR: deviceHot (2 alarms) + deviceCold (1 alarm) match => 3 alarms total
        AlarmCountQuery orQuery = new AlarmCountQuery(deviceTypeFilter(type), keyFilters, ComplexOperation.OR);
        await().atMost(TIMEOUT, TimeUnit.SECONDS).untilAsserted(() -> countAlarmsByQueryAndCheck(orQuery, 3));

        // AND: no device matches both filters => 0
        AlarmCountQuery andQuery = new AlarmCountQuery(deviceTypeFilter(type), keyFilters, ComplexOperation.AND);
        countAlarmsByQueryAndCheck(andQuery, 0);
    }

    @Test
    public void testCountEntitiesWithOrMixedEntityFieldAndAttribute() throws Exception {
        // Exercises the entity field predicate relocation to middle-layer WHERE under OR
        String type = "orMixedType";
        createDeviceWithSharedAttributes("OrMixedAlpha", type, "{\"temperature\":10}");
        createDeviceWithSharedAttributes("OrMixedBeta", type, "{\"temperature\":60}");
        createDeviceWithSharedAttributes("OrMixedGamma", type, "{\"temperature\":10}");

        List<KeyFilter> keyFilters = List.of(
                stringKeyFilter(EntityKeyType.ENTITY_FIELD, "name", StringFilterPredicate.StringOperation.CONTAINS, "Alpha"),
                numericAttributeKeyFilter("temperature", NumericFilterPredicate.NumericOperation.GREATER, 50));

        // OR: Alpha matches name contains "Alpha", Beta matches temp>50 => count=2
        EntityCountQuery orQuery = new EntityCountQuery(deviceTypeFilter(type), keyFilters, ComplexOperation.OR);
        await().atMost(TIMEOUT, TimeUnit.SECONDS).untilAsserted(() -> countByQueryAndCheck(orQuery, 2));

        // AND: only Alpha has name "Alpha" AND temp is 10 (not >50) => count=0
        EntityCountQuery andQuery = new EntityCountQuery(deviceTypeFilter(type), keyFilters, ComplexOperation.AND);
        countByQueryAndCheck(andQuery, 0);
    }

    @Test
    public void testCountEntitiesWithOrStringAttributes() throws Exception {
        String type = "orStrType";
        createDeviceWithSharedAttributes("OrStrDeviceA", type, "{\"color\":\"red\"}");
        createDeviceWithSharedAttributes("OrStrDeviceB", type, "{\"color\":\"blue\"}");
        createDeviceWithSharedAttributes("OrStrDeviceC", type, "{\"color\":\"green\"}");

        List<KeyFilter> keyFilters = List.of(
                stringAttributeKeyFilter("color", StringFilterPredicate.StringOperation.EQUAL, "red"),
                stringAttributeKeyFilter("color", StringFilterPredicate.StringOperation.EQUAL, "blue"));

        // OR: red and blue match => count=2
        EntityCountQuery orQuery = new EntityCountQuery(deviceTypeFilter(type), keyFilters, ComplexOperation.OR);
        await().atMost(TIMEOUT, TimeUnit.SECONDS).untilAsserted(() -> countByQueryAndCheck(orQuery, 2));

        // AND: no device is both red AND blue => count=0
        EntityCountQuery andQuery = new EntityCountQuery(deviceTypeFilter(type), keyFilters, ComplexOperation.AND);
        countByQueryAndCheck(andQuery, 0);
    }

    @Test
    public void testCountEntitiesWithOrSingleFilter() throws Exception {
        String type = "orSingleType";
        createDeviceWithSharedAttributes("OrSingleDeviceA", type, "{\"temperature\":60}");
        createDeviceWithSharedAttributes("OrSingleDeviceB", type, "{\"temperature\":30}");

        List<KeyFilter> keyFilters = List.of(
                numericAttributeKeyFilter("temperature", NumericFilterPredicate.NumericOperation.GREATER, 50));

        // Single filter with OR should behave identically to AND
        EntityCountQuery orQuery = new EntityCountQuery(deviceTypeFilter(type), keyFilters, ComplexOperation.OR);
        await().atMost(TIMEOUT, TimeUnit.SECONDS).untilAsserted(() -> countByQueryAndCheck(orQuery, 1));
        Long orResult = countByQueryAndCheck(orQuery, 1);

        EntityCountQuery andQuery = new EntityCountQuery(deviceTypeFilter(type), keyFilters, ComplexOperation.AND);
        Long andResult = countByQueryAndCheck(andQuery, 1);

        Assert.assertEquals(orResult, andResult);
    }

    @Test
    public void testCountEntitiesWithOrThreeFilters() throws Exception {
        String type = "or3fType";
        createDeviceWithSharedAttributes("Or3fDeviceA", type, "{\"temperature\":60,\"humidity\":50,\"pressure\":1000}");
        createDeviceWithSharedAttributes("Or3fDeviceB", type, "{\"temperature\":20,\"humidity\":90,\"pressure\":1000}");
        createDeviceWithSharedAttributes("Or3fDeviceC", type, "{\"temperature\":20,\"humidity\":50,\"pressure\":1050}");
        createDeviceWithSharedAttributes("Or3fDeviceD", type, "{\"temperature\":20,\"humidity\":50,\"pressure\":1000}");

        List<KeyFilter> keyFilters = List.of(
                numericAttributeKeyFilter("temperature", NumericFilterPredicate.NumericOperation.GREATER, 50),
                numericAttributeKeyFilter("humidity", NumericFilterPredicate.NumericOperation.GREATER, 80),
                numericAttributeKeyFilter("pressure", NumericFilterPredicate.NumericOperation.GREATER, 1040));

        // OR: A matches temp>50, B matches hum>80, C matches press>1040, D matches none => 3
        EntityCountQuery orQuery = new EntityCountQuery(deviceTypeFilter(type), keyFilters, ComplexOperation.OR);
        await().atMost(TIMEOUT, TimeUnit.SECONDS).untilAsserted(() -> countByQueryAndCheck(orQuery, 3));

        // AND: no device matches all three => 0
        EntityCountQuery andQuery = new EntityCountQuery(deviceTypeFilter(type), keyFilters, ComplexOperation.AND);
        countByQueryAndCheck(andQuery, 0);
    }

    @Test
    public void testFindEntityDataWithOrPagination() throws Exception {
        // 5 devices, 4 match OR filters; explicit temperatures keep the setup easy to read.
        String type = "orPageType";
        int[] temperatures = {61, 62, 2, 1, 25}; // devices 1,2: temp>50; 3,4: temp<10; 5: no match
        for (int i = 0; i < temperatures.length; i++) {
            createDeviceWithSharedAttributes(
                    String.format("OrPageDevice%02d", i + 1), type,
                    "{\"temperature\":" + temperatures[i] + "}");
        }

        List<KeyFilter> keyFilters = List.of(
                numericAttributeKeyFilter("temperature", NumericFilterPredicate.NumericOperation.GREATER, 50),
                numericAttributeKeyFilter("temperature", NumericFilterPredicate.NumericOperation.LESS, 10));

        // Page 1: pageSize=2, totalElements=4, data.size()=2
        EntityDataQuery orQuery1 = new EntityDataQuery(deviceTypeFilter(type), pageLinkSortedByName(2, 0, null),
                nameEntityField(), null, keyFilters, ComplexOperation.OR);
        await().atMost(TIMEOUT, TimeUnit.SECONDS).untilAsserted(() -> findByQueryAndCheck(orQuery1, 4));
        PageData<EntityData> page1 = findByQueryAndCheck(orQuery1, 4);
        Assert.assertEquals(2, page1.getData().size());
        Assert.assertTrue(page1.hasNext());

        // Page 2: remaining 2 of 4
        EntityDataQuery orQuery2 = new EntityDataQuery(deviceTypeFilter(type), pageLinkSortedByName(2, 1, null),
                nameEntityField(), null, keyFilters, ComplexOperation.OR);
        PageData<EntityData> page2 = findByQueryAndCheck(orQuery2, 4);
        Assert.assertEquals(2, page2.getData().size());
        Assert.assertFalse(page2.hasNext());

        // All names across both pages should be from the 4 matching devices (01..04)
        List<String> allNames = new ArrayList<>(extractNames(page1));
        allNames.addAll(extractNames(page2));
        assertThat(allNames).hasSize(4).doesNotContain("OrPageDevice05");
    }

    @Test
    public void testCountEntitiesWithOrZeroMatches() throws Exception {
        String type = "orZeroType";
        createDeviceWithSharedAttributes("OrZeroDeviceA", type, "{\"temperature\":30}");
        createDeviceWithSharedAttributes("OrZeroDeviceB", type, "{\"temperature\":40}");

        // Await attribute propagation via a filter that actually matches both devices
        EntityCountQuery propagationCheck = new EntityCountQuery(deviceTypeFilter(type), List.of(
                numericAttributeKeyFilter("temperature", NumericFilterPredicate.NumericOperation.GREATER, 20)),
                ComplexOperation.OR);
        await().atMost(TIMEOUT, TimeUnit.SECONDS).untilAsserted(() -> countByQueryAndCheck(propagationCheck, 2));

        List<KeyFilter> keyFilters = List.of(
                numericAttributeKeyFilter("temperature", NumericFilterPredicate.NumericOperation.GREATER, 50),
                numericAttributeKeyFilter("temperature", NumericFilterPredicate.NumericOperation.LESS, 10));

        // OR with no matches: neither filter matches any device => count=0
        EntityCountQuery orQuery = new EntityCountQuery(deviceTypeFilter(type), keyFilters, ComplexOperation.OR);
        countByQueryAndCheck(orQuery, 0);
    }

    @Test
    public void testOrKeyFiltersOperationRejectedWhenDisabled() throws Exception {
        loginTenantAdmin();

        ReflectionTestUtils.setField(baseEntityService, "keyFiltersOrConditionsEnabled", false);
        try {
            DeviceTypeFilter filter = deviceTypeFilter("default");

            // POST a query with OR operation -- should be rejected with 400
            EntityCountQuery orQuery = new EntityCountQuery(filter, Collections.emptyList(), ComplexOperation.OR);
            String errorMessage = getErrorMessage(
                    doPost("/api/entitiesQuery/count", orQuery).andExpect(status().isBadRequest())
            );
            assertThat(errorMessage).contains("OR conditions between key filters are disabled");

            // POST a query without keyFiltersOperation (null/AND) -- should still succeed
            EntityCountQuery andQuery = new EntityCountQuery(filter, Collections.emptyList());
            doPost("/api/entitiesQuery/count", andQuery).andExpect(status().isOk());

            // POST a query with explicit AND -- should also succeed
            EntityCountQuery explicitAndQuery = new EntityCountQuery(filter, Collections.emptyList(), ComplexOperation.AND);
            doPost("/api/entitiesQuery/count", explicitAndQuery).andExpect(status().isOk());
        } finally {
            ReflectionTestUtils.setField(baseEntityService, "keyFiltersOrConditionsEnabled", true);
        }
    }

    @Test
    public void testFindEntityDataWithOrAndTextSearch() throws Exception {
        // 3 devices: 2 match OR filters, but only 1 also matches textSearch at a time
        String type = "orTextType";
        createDeviceWithSharedAttributes("OrTextAlpha", type, "{\"temperature\":60}");
        createDeviceWithSharedAttributes("OrTextBeta", type, "{\"temperature\":5}");
        createDeviceWithSharedAttributes("OrTextGamma", type, "{\"temperature\":30}");

        List<KeyFilter> keyFilters = List.of(
                numericAttributeKeyFilter("temperature", NumericFilterPredicate.NumericOperation.GREATER, 50),
                numericAttributeKeyFilter("temperature", NumericFilterPredicate.NumericOperation.LESS, 10));

        // OR without textSearch: Alpha and Beta match => 2
        EntityDataQuery orQueryNoText = new EntityDataQuery(deviceTypeFilter(type), pageLinkSortedByName(10, 0, null),
                nameEntityField(), null, keyFilters, ComplexOperation.OR);
        await().atMost(TIMEOUT, TimeUnit.SECONDS).untilAsserted(() -> findByQueryAndCheck(orQueryNoText, 2));

        // OR with textSearch="Alpha": only Alpha matches both OR filter AND text search
        EntityDataQuery orQueryWithText = new EntityDataQuery(deviceTypeFilter(type), pageLinkSortedByName(10, 0, "Alpha"),
                nameEntityField(), null, keyFilters, ComplexOperation.OR);
        assertThat(extractNames(findByQueryAndCheck(orQueryWithText, 1))).containsExactly("OrTextAlpha");

        // OR with textSearch="Beta": only Beta matches both OR filter AND text search
        EntityDataQuery orQueryBeta = new EntityDataQuery(deviceTypeFilter(type), pageLinkSortedByName(10, 0, "Beta"),
                nameEntityField(), null, keyFilters, ComplexOperation.OR);
        assertThat(extractNames(findByQueryAndCheck(orQueryBeta, 1))).containsExactly("OrTextBeta");

        // OR with textSearch="Gamma": Gamma doesn't match any OR filter => 0
        EntityDataQuery orQueryGamma = new EntityDataQuery(deviceTypeFilter(type), pageLinkSortedByName(10, 0, "Gamma"),
                nameEntityField(), null, keyFilters, ComplexOperation.OR);
        findByQueryAndCheck(orQueryGamma, 0);
    }

    @Test
    public void testCountEntitiesWithOrTimeSeriesKeyFilters() throws Exception {
        String type = "orTsType";
        createDeviceWithTimeseries("OrTsDeviceA", type, "{\"temperature\":60}");
        createDeviceWithTimeseries("OrTsDeviceB", type, "{\"temperature\":5}");
        createDeviceWithTimeseries("OrTsDeviceC", type, "{\"temperature\":30}");

        List<KeyFilter> keyFilters = List.of(
                numericKeyFilter(EntityKeyType.TIME_SERIES, "temperature", NumericFilterPredicate.NumericOperation.GREATER, 50),
                numericKeyFilter(EntityKeyType.TIME_SERIES, "temperature", NumericFilterPredicate.NumericOperation.LESS, 10));

        // OR: deviceA (60>50) and deviceB (5<10) match => count=2
        EntityCountQuery orQuery = new EntityCountQuery(deviceTypeFilter(type), keyFilters, ComplexOperation.OR);
        await().atMost(TIMEOUT, TimeUnit.SECONDS).untilAsserted(() -> countByQueryAndCheck(orQuery, 2));

        // AND: no device has ts temperature both >50 AND <10 => count=0
        EntityCountQuery andQuery = new EntityCountQuery(deviceTypeFilter(type), keyFilters, ComplexOperation.AND);
        countByQueryAndCheck(andQuery, 0);
    }

    @Test
    public void testCountEntitiesWithOrComplexFilterPredicate() throws Exception {
        // Key-level ComplexFilterPredicate combined with query-level OR
        String type = "orCplxType";
        createDeviceWithSharedAttributes("OrCplxDeviceA", type, "{\"temperature\":65,\"humidity\":50}");
        createDeviceWithSharedAttributes("OrCplxDeviceB", type, "{\"temperature\":25,\"humidity\":90}");
        createDeviceWithSharedAttributes("OrCplxDeviceC", type, "{\"temperature\":25,\"humidity\":50}");

        // Key filter 1: temperature > 50 AND temperature < 70 (complex predicate within key filter) — matches A only
        NumericFilterPredicate gt50 = new NumericFilterPredicate();
        gt50.setValue(FilterPredicateValue.fromDouble(50));
        gt50.setOperation(NumericFilterPredicate.NumericOperation.GREATER);
        NumericFilterPredicate lt70 = new NumericFilterPredicate();
        lt70.setValue(FilterPredicateValue.fromDouble(70));
        lt70.setOperation(NumericFilterPredicate.NumericOperation.LESS);
        ComplexFilterPredicate complexTempPred = new ComplexFilterPredicate();
        complexTempPred.setOperation(ComplexOperation.AND);
        complexTempPred.setPredicates(List.of(gt50, lt70));
        KeyFilter tempComplexFilter = new KeyFilter();
        tempComplexFilter.setKey(new EntityKey(EntityKeyType.ATTRIBUTE, "temperature"));
        tempComplexFilter.setValueType(EntityKeyValueType.NUMERIC);
        tempComplexFilter.setPredicate(complexTempPred);

        // Key filter 2: humidity > 80 (simple predicate) — matches B only
        List<KeyFilter> keyFilters = List.of(
                tempComplexFilter,
                numericAttributeKeyFilter("humidity", NumericFilterPredicate.NumericOperation.GREATER, 80));

        // Query-level OR: A matches key filter 1, B matches key filter 2 => 2
        EntityCountQuery orQuery = new EntityCountQuery(deviceTypeFilter(type), keyFilters, ComplexOperation.OR);
        await().atMost(TIMEOUT, TimeUnit.SECONDS).untilAsserted(() -> countByQueryAndCheck(orQuery, 2));

        // Query-level AND: no device matches both key filters => 0
        EntityCountQuery andQuery = new EntityCountQuery(deviceTypeFilter(type), keyFilters, ComplexOperation.AND);
        countByQueryAndCheck(andQuery, 0);
    }

}
