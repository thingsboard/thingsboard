// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.controller;

import com.fasterxml.jackson.core.type.TypeReference;
import org.junit.Before;
import org.junit.Test;
import org.springframework.test.web.servlet.ResultActions;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.Customer;
import org.thingsboard.server.common.data.Device;
import org.thingsboard.server.common.data.EntityType;
import org.thingsboard.server.common.data.User;
import org.thingsboard.server.common.data.alarm.Alarm;
import org.thingsboard.server.common.data.alarm.AlarmComment;
import org.thingsboard.server.common.data.alarm.AlarmInfo;
import org.thingsboard.server.common.data.alarm.AlarmSeverity;
import org.thingsboard.server.common.data.asset.Asset;
import org.thingsboard.server.common.data.group.EntityGroup;
import org.thingsboard.server.common.data.id.AlarmId;
import org.thingsboard.server.common.data.id.CustomerId;
import org.thingsboard.server.common.data.id.EntityGroupId;
import org.thingsboard.server.common.data.id.EntityId;
import org.thingsboard.server.common.data.page.PageData;
import org.thingsboard.server.common.data.permission.GroupPermission;
import org.thingsboard.server.common.data.query.AlarmCountQuery;
import org.thingsboard.server.common.data.query.AlarmData;
import org.thingsboard.server.common.data.query.AlarmDataPageLink;
import org.thingsboard.server.common.data.query.AlarmDataQuery;
import org.thingsboard.server.common.data.query.AliasEntityId;
import org.thingsboard.server.common.data.query.EntityDataSortOrder;
import org.thingsboard.server.common.data.query.EntityKey;
import org.thingsboard.server.common.data.query.EntityKeyType;
import org.thingsboard.server.common.data.query.SingleEntityFilter;
import org.thingsboard.server.common.data.role.Role;
import org.thingsboard.server.common.data.role.RoleType;
import org.thingsboard.server.common.data.security.Authority;
import org.thingsboard.server.dao.service.DaoSqlTest;
import org.thingsboard.server.service.ws.telemetry.cmd.v2.AlarmCountCmd;
import org.thingsboard.server.service.ws.telemetry.cmd.v2.AlarmDataCmd;
import org.thingsboard.server.service.ws.telemetry.cmd.v2.AlarmDataUpdate;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * SCHW-13: a user of customer B who can read customer A through a group role sees the alarms propagated to customer A
 * only for the originators they can read when their role grants READ_BY_ORIGINATOR instead of READ on alarms.
 */
@DaoSqlTest
public class AlarmReadByOriginatorControllerTest extends AbstractControllerTest {

    private static final String USER_EMAIL = "customerb.admin@thingsboard.org";
    private static final String USER_PASSWORD = "customerb";

    private CustomerId customerB;
    private Role genericRole;
    private Role readGroupRole;
    private EntityGroup userGroup;
    private EntityGroup sharedDevices;
    private Device hiddenDevice;
    private Device visibleDevice;
    private Device movedDevice;
    private User customerBUser;

    private Alarm hiddenAlarm;     // device of customer A the user can't read, propagated to customer A
    private Alarm visibleAlarm;    // device of customer A in a device group the user can read, propagated to customer A
    private Alarm ownAlarm;        // device of customer B
    private Alarm movedAlarm;      // device of customer B since moved to the tenant; the alarm keeps customer B

    @Before
    public void setup() throws Exception {
        loginTenantAdmin();
        CustomerId customerA = customerId;
        customerB = saveCustomer("Customer B", null).getId();

        hiddenDevice = saveDevice("Hidden device", customerA);
        visibleDevice = saveDevice("Visible device", customerA);
        Device ownDevice = saveDevice("Own device", customerB);
        movedDevice = saveDevice("Moved device", customerB);

        hiddenAlarm = saveAlarm("Hidden", hiddenDevice.getId(), customerA, AlarmSeverity.CRITICAL);
        visibleAlarm = saveAlarm("Visible", visibleDevice.getId(), customerA, AlarmSeverity.MINOR);
        ownAlarm = saveAlarm("Own", ownDevice.getId(), customerB, AlarmSeverity.MINOR);
        movedAlarm = saveAlarm("Moved", movedDevice.getId(), customerB, AlarmSeverity.MINOR);
        doPost("/api/owner/TENANT/" + tenantId.getId() + "/DEVICE/" + movedDevice.getId().getId()).andExpect(status().isOk());

        userGroup = saveGroup("Customer B administrators", EntityType.USER, customerB);
        // Customer administrator that reads alarms only by originator
        Role role = new Role();
        role.setTenantId(tenantId);
        role.setCustomerId(customerB);
        role.setType(RoleType.GENERIC);
        role.setName("Customer B administrator");
        role.setPermissions(JacksonUtil.toJsonNode("{\"ALL\":[\"ALL\"]}"));
        role.setExcludedPermissions(JacksonUtil.toJsonNode("{\"ALARM\":[\"READ\"]}"));
        genericRole = doPost("/api/role", role, Role.class);
        grant(userGroup.getId(), genericRole, null, null);

        readGroupRole = new Role();
        readGroupRole.setTenantId(tenantId);
        readGroupRole.setType(RoleType.GROUP);
        readGroupRole.setName("Read");
        readGroupRole.setPermissions(JacksonUtil.toJsonNode("[\"READ\"]"));
        readGroupRole = doPost("/api/role", readGroupRole, Role.class);

        EntityGroup customers = saveGroup("Stores", EntityType.CUSTOMER, tenantId);
        addToGroup(customers.getId(), customerA);
        grant(userGroup.getId(), readGroupRole, customers.getId(), EntityType.CUSTOMER);

        sharedDevices = saveGroup("Shared devices", EntityType.DEVICE, customerA);
        addToGroup(sharedDevices.getId(), visibleDevice.getId());
        grant(userGroup.getId(), readGroupRole, sharedDevices.getId(), EntityType.DEVICE);

        User user = new User();
        user.setEmail(USER_EMAIL);
        user.setTenantId(tenantId);
        user.setCustomerId(customerB);
        user.setAuthority(Authority.CUSTOMER_USER);
        customerBUser = createUser(user, USER_PASSWORD, userGroup.getId());
    }

    @Test
    public void readByOriginatorUserSeesOnlyAlarmsOfOriginatorsTheyCanRead() throws Exception {
        login(USER_EMAIL, USER_PASSWORD);

        assertThat(types(doGetTyped("/api/v2/alarm/CUSTOMER/" + customerId.getId() + "?pageSize=10&page=0", PAGE_OF_ALARMS)))
                .containsExactly("Visible");
        assertThat(types(doGetTyped("/api/alarm/CUSTOMER/" + customerId.getId() + "?pageSize=10&page=0", PAGE_OF_ALARMS)))
                .containsExactly("Visible");
        assertThat(alarmDataTypes(findPropagatedAlarms(customerId))).containsExactly("Visible");
        assertThat(countPropagatedAlarms(customerId)).isEqualTo(1);
        assertThat(doGet("/api/alarm/highestSeverity/CUSTOMER/" + customerId.getId(), AlarmSeverity.class)).isEqualTo(AlarmSeverity.MINOR);

        // the alarms of their own customer: the moved device is no longer readable
        assertThat(types(doGetTyped("/api/v2/alarms?pageSize=10&page=0", PAGE_OF_ALARMS))).containsExactly("Own");
        assertThat(types(doGetTyped("/api/alarms?pageSize=10&page=0", PAGE_OF_ALARMS))).containsExactly("Own");

        doGet("/api/alarm/info/" + visibleAlarm.getId().getId()).andExpect(status().isOk());
        doGet("/api/alarm/info/" + ownAlarm.getId().getId()).andExpect(status().isOk());
        doGet("/api/alarm/info/" + hiddenAlarm.getId().getId()).andExpect(status().isForbidden());
        doGet("/api/alarm/" + movedAlarm.getId().getId()).andExpect(status().isForbidden());

        // acting on an alarm by id needs READ on its originator too
        doPost("/api/alarm/" + movedAlarm.getId().getId() + "/ack").andExpect(status().isForbidden());
        doPost("/api/alarm/" + ownAlarm.getId().getId() + "/ack").andExpect(status().isOk());
    }

    // Generic READ of a customer user covers the devices of their sub-customers: the sub-customers recursion
    @Test
    public void readByOriginatorUserSeesAlarmsOfTheirSubCustomersDevices() throws Exception {
        CustomerId subCustomer = saveCustomer("Customer B store", customerB).getId();
        Device subCustomerDevice = saveDevice("Store device", subCustomer);
        Alarm subCustomerAlarm = saveAlarm("Store", subCustomerDevice.getId(), subCustomer, AlarmSeverity.MAJOR);
        login(USER_EMAIL, USER_PASSWORD);

        assertThat(types(doGetTyped("/api/v2/alarm/CUSTOMER/" + subCustomer.getId() + "?pageSize=10&page=0", PAGE_OF_ALARMS)))
                .containsExactly("Store");
        assertThat(countPropagatedAlarms(subCustomer)).isEqualTo(1);
        doGet("/api/alarm/info/" + subCustomerAlarm.getId().getId()).andExpect(status().isOk());
    }

    @Test
    public void readUserSeesEveryAlarmAsBefore() throws Exception {
        genericRole.setExcludedPermissions(null);
        doPost("/api/role", genericRole, Role.class);
        login(USER_EMAIL, USER_PASSWORD);

        assertThat(types(doGetTyped("/api/v2/alarm/CUSTOMER/" + customerId.getId() + "?pageSize=10&page=0", PAGE_OF_ALARMS)))
                .containsExactlyInAnyOrder("Hidden", "Visible");
        assertThat(alarmDataTypes(findPropagatedAlarms(customerId))).containsExactlyInAnyOrder("Hidden", "Visible");
        assertThat(countPropagatedAlarms(customerId)).isEqualTo(2);
        assertThat(doGet("/api/alarm/highestSeverity/CUSTOMER/" + customerId.getId(), AlarmSeverity.class)).isEqualTo(AlarmSeverity.CRITICAL);
        assertThat(types(doGetTyped("/api/v2/alarms?pageSize=10&page=0", PAGE_OF_ALARMS))).containsExactlyInAnyOrder("Own", "Moved");

        doGet("/api/alarm/" + movedAlarm.getId().getId()).andExpect(status().isOk());
        doPost("/api/alarm/" + movedAlarm.getId().getId() + "/ack").andExpect(status().isOk());
    }

    @Test
    public void userWithoutAnyAlarmReadSeesNoAlarms() throws Exception {
        genericRole.setExcludedPermissions(JacksonUtil.toJsonNode("{\"ALARM\":[\"READ\",\"READ_BY_ORIGINATOR\"]}"));
        doPost("/api/role", genericRole, Role.class);
        login(USER_EMAIL, USER_PASSWORD);

        doGet("/api/v2/alarm/CUSTOMER/" + customerId.getId() + "?pageSize=10&page=0").andExpect(status().isForbidden());
        doGet("/api/alarm/info/" + visibleAlarm.getId().getId()).andExpect(status().isForbidden());
    }

    // Every endpoint that acts on an alarm by id checks READ on its originator for a read-by-originator user. The moved
    // alarm belongs to the user's customer, so a user with READ acts on it without any originator check
    @Test
    public void readByOriginatorUserActsOnAnAlarmByIdOnlyWhenTheyCanReadItsOriginator() throws Exception {
        Map<String, AlarmRequest> requests = alarmRequests();
        login(USER_EMAIL, USER_PASSWORD);

        for (Map.Entry<String, AlarmRequest> request : requests.entrySet()) {
            assertThat(request.getValue().perform(movedAlarm).andReturn().getResponse().getStatus())
                    .as(request.getKey()).isEqualTo(403);
        }
        doDelete("/api/alarm/" + movedAlarm.getId().getId()).andExpect(status().isForbidden());
        for (Map.Entry<String, AlarmRequest> request : requests.entrySet()) {
            assertThat(request.getValue().perform(ownAlarm).andReturn().getResponse().getStatus())
                    .as(request.getKey()).isEqualTo(200);
        }
        // Not deleting the own alarm: a role with excluded permissions has, on ALARM, only the operations the resource
        // lists, and DELETE is not one of them, so this role can't delete alarms either way
    }

    // The alarm of another customer: READ on the originator is checked first (read-by-originator), then the operation
    // itself on the originator (as for every user acting on another customer's alarm)
    @Test
    public void readByOriginatorUserActsOnAnotherCustomersAlarmWithTheOperationOnItsOriginator() throws Exception {
        String visible = "/api/alarm/" + visibleAlarm.getId().getId();
        String hidden = "/api/alarm/" + hiddenAlarm.getId().getId();
        login(USER_EMAIL, USER_PASSWORD);

        // group READ on the originator: reads, but doesn't act
        doGet(visible).andExpect(status().isOk());
        doGet("/api/alarm/info/" + visibleAlarm.getId().getId()).andExpect(status().isOk());
        doGet(visible + "/comment?pageSize=10&page=0").andExpect(status().isOk());
        doPost(visible + "/ack").andExpect(status().isForbidden());
        doPost(visible + "/clear").andExpect(status().isForbidden());
        doPost(visible + "/comment", newComment()).andExpect(status().isForbidden());

        // no access to the originator: neither
        doGet(hidden).andExpect(status().isForbidden());
        doGet(hidden + "/comment?pageSize=10&page=0").andExpect(status().isForbidden());
        doPost(hidden + "/ack").andExpect(status().isForbidden());

        loginTenantAdmin();
        Role writeGroupRole = new Role();
        writeGroupRole.setTenantId(tenantId);
        writeGroupRole.setType(RoleType.GROUP);
        writeGroupRole.setName("Read and write");
        writeGroupRole.setPermissions(JacksonUtil.toJsonNode("[\"READ\",\"WRITE\"]"));
        grant(userGroup.getId(), doPost("/api/role", writeGroupRole, Role.class), sharedDevices.getId(), EntityType.DEVICE);
        login(USER_EMAIL, USER_PASSWORD);

        // group READ and WRITE on the originator: acts too
        doPost(visible + "/ack").andExpect(status().isOk());
        doPost(visible + "/clear").andExpect(status().isOk());
        doPost(visible + "/comment", newComment()).andExpect(status().isOk());
        doPost(hidden + "/ack").andExpect(status().isForbidden());
    }

    @Test
    public void readUserActsOnAnAlarmByIdAsBefore() throws Exception {
        Map<String, AlarmRequest> requests = alarmRequests();
        genericRole.setExcludedPermissions(null);
        doPost("/api/role", genericRole, Role.class);
        login(USER_EMAIL, USER_PASSWORD);

        for (Map.Entry<String, AlarmRequest> request : requests.entrySet()) {
            assertThat(request.getValue().perform(movedAlarm).andReturn().getResponse().getStatus())
                    .as(request.getKey()).isEqualTo(200);
        }
        doDelete("/api/alarm/" + movedAlarm.getId().getId()).andExpect(status().isOk());
    }

    // The alarm query endpoints: without an entity filter (the user's own customer), and with an entity filter on the
    // originators themselves, where the entity query keeps only the entities the user can read
    @Test
    public void readByOriginatorUserCountsAndFindsOnlyAlarmsOfOriginatorsTheyCanRead() throws Exception {
        login(USER_EMAIL, USER_PASSWORD);

        assertThat(countOwnerAlarms(false)).isEqualTo(1);
        assertThat(countOwnerAlarms(true)).isEqualTo(1);
        assertThat(alarmDataTypes(findOriginatorAlarms(visibleDevice.getId()))).containsExactly("Visible");
        assertThat(alarmDataTypes(findOriginatorAlarms(hiddenDevice.getId()))).isEmpty();
        assertThat(countOriginatorAlarms(visibleDevice.getId())).isEqualTo(1);
        assertThat(countOriginatorAlarms(hiddenDevice.getId())).isZero();

        loginTenantAdmin();
        genericRole.setExcludedPermissions(null);
        doPost("/api/role", genericRole, Role.class);
        login(USER_EMAIL, USER_PASSWORD);

        assertThat(countOwnerAlarms(false)).isEqualTo(2);
        assertThat(countOwnerAlarms(true)).isEqualTo(2);
    }

    // The alarm widgets: the alarm data and alarm count subscriptions, and the alarms a subscription receives later
    @Test
    public void readByOriginatorUserSubscribesOnlyToAlarmsOfOriginatorsTheyCanRead() throws Exception {
        login(USER_EMAIL, USER_PASSWORD);

        getWsClient().send(new AlarmDataCmd(1, ownerAlarmsQuery()));
        assertThat(alarmDataTypes(parseAlarmData(getWsClient().waitForReply()))).containsExactly("Own");

        getWsClient().send(new AlarmCountCmd(2, new AlarmCountQuery()));
        assertThat(getWsClient().parseAlarmCountReply(getWsClient().waitForReply()).getCount()).isEqualTo(1);

        // On its own session, so the updates below are of this subscription only
        TbTestWebSocketClient propagatedClient = getAnotherWsClient();
        propagatedClient.send(new AlarmDataCmd(1, propagatedAlarmsQuery(customerId)));
        assertThat(alarmDataTypes(parseAlarmData(propagatedClient.waitForReply()))).containsExactly("Visible");

        // A new alarm of a hidden originator refreshes the subscription without reaching the user, one of a visible does
        loginTenantAdmin();
        propagatedClient.registerWaitForUpdate();
        saveAlarm("Hidden later", hiddenDevice.getId(), customerId, AlarmSeverity.MAJOR);
        assertThat(alarmDataTypes(parseAlarmData(propagatedClient.waitForUpdate()))).containsExactly("Visible");

        propagatedClient.registerWaitForUpdate();
        saveAlarm("Visible later", visibleDevice.getId(), customerId, AlarmSeverity.MAJOR);
        assertThat(alarmDataTypes(parseAlarmData(propagatedClient.waitForUpdate()))).containsExactlyInAnyOrder("Visible later", "Visible");
    }

    // A tenant-level user reads an entity type with generic READ, or the entities in the groups they have READ on
    @Test
    public void readByOriginatorTenantUserSeesOnlyAlarmsOfOriginatorsTheyCanRead() throws Exception {
        Device groupDevice = saveDevice("Operated device", null);
        Device otherDevice = saveDevice("Other tenant device", null);
        Asset asset = new Asset();
        asset.setName("Tenant asset");
        asset.setType("default");
        asset = doPost("/api/asset", asset, Asset.class);
        Alarm groupDeviceAlarm = saveAlarm("Group device", groupDevice.getId(), null, AlarmSeverity.MAJOR);
        Alarm otherDeviceAlarm = saveAlarm("Other device", otherDevice.getId(), null, AlarmSeverity.CRITICAL);
        saveAlarm("Asset", asset.getId(), null, AlarmSeverity.MINOR);

        EntityGroup operators = saveGroup("Operators", EntityType.USER, tenantId);
        Role operatorRole = new Role();
        operatorRole.setTenantId(tenantId);
        operatorRole.setType(RoleType.GENERIC);
        operatorRole.setName("Operator");
        operatorRole.setPermissions(JacksonUtil.toJsonNode("{\"ALL\":[\"ALL\"]}"));
        operatorRole.setExcludedPermissions(JacksonUtil.toJsonNode("{\"ALARM\":[\"READ\"],\"DEVICE\":[\"READ\"]}"));
        grant(operators.getId(), doPost("/api/role", operatorRole, Role.class), null, null);
        EntityGroup operatedDevices = saveGroup("Operated devices", EntityType.DEVICE, tenantId);
        addToGroup(operatedDevices.getId(), groupDevice.getId());
        grant(operators.getId(), readGroupRole, operatedDevices.getId(), EntityType.DEVICE);

        User operator = new User();
        operator.setEmail("operator@thingsboard.org");
        operator.setTenantId(tenantId);
        operator.setAuthority(Authority.TENANT_ADMIN);
        createUser(operator, "operator", operators.getId());
        login("operator@thingsboard.org", "operator");

        // the customers' devices are not readable: DEVICE READ is excluded and only the operated devices group is shared
        assertThat(types(doGetTyped("/api/v2/alarms?pageSize=20&page=0", PAGE_OF_ALARMS))).containsExactlyInAnyOrder("Group device", "Asset");
        assertThat(types(doGetTyped("/api/alarms?pageSize=20&page=0", PAGE_OF_ALARMS))).containsExactlyInAnyOrder("Group device", "Asset");
        assertThat(types(doGetTyped("/api/v2/alarm/TENANT/" + tenantId.getId() + "?pageSize=20&page=0", PAGE_OF_ALARMS)))
                .containsExactlyInAnyOrder("Group device", "Asset");
        assertThat(countOwnerAlarms(false)).isEqualTo(2);
        assertThat(doGet("/api/alarm/highestSeverity/TENANT/" + tenantId.getId(), AlarmSeverity.class)).isEqualTo(AlarmSeverity.MAJOR);

        doGet("/api/alarm/info/" + groupDeviceAlarm.getId().getId()).andExpect(status().isOk());
        doGet("/api/alarm/info/" + otherDeviceAlarm.getId().getId()).andExpect(status().isForbidden());
        doPost("/api/alarm/" + otherDeviceAlarm.getId().getId() + "/ack").andExpect(status().isForbidden());

        getWsClient().send(new AlarmDataCmd(1, ownerAlarmsQuery()));
        assertThat(alarmDataTypes(parseAlarmData(getWsClient().waitForReply()))).containsExactlyInAnyOrder("Group device", "Asset");
    }

    // With every originator readable, the alarm data queries that serve a read-by-originator user must return what the
    // alarm queries return to a user with READ, for the same request
    @Test
    public void readByOriginatorUserGetsTheSameResultsAsReadUserWhenEveryOriginatorIsReadable() throws Exception {
        loginTenantAdmin();
        addToGroup(sharedDevices.getId(), hiddenDevice.getId());
        EntityGroup tenantDevices = saveGroup("Tenant devices", EntityType.DEVICE, tenantId);
        addToGroup(tenantDevices.getId(), movedDevice.getId());
        grant(userGroup.getId(), readGroupRole, tenantDevices.getId(), EntityType.DEVICE);

        String customerAlarms = "/api/alarm/CUSTOMER/" + customerId.getId();
        String customerAlarmsV2 = "/api/v2/alarm/CUSTOMER/" + customerId.getId();
        List<String> requests = List.of(
                customerAlarms + "?pageSize=10&page=0&sortProperty=severity&sortOrder=DESC",
                customerAlarms + "?pageSize=10&page=0&searchStatus=ACTIVE&sortProperty=createdTime&sortOrder=ASC",
                customerAlarmsV2 + "?pageSize=1&page=1&sortProperty=createdTime&sortOrder=ASC",
                customerAlarmsV2 + "?pageSize=10&page=0&statusList=ACTIVE&severityList=CRITICAL&sortProperty=createdTime&sortOrder=DESC",
                customerAlarmsV2 + "?pageSize=10&page=0&textSearch=Visi&sortProperty=createdTime&sortOrder=DESC",
                "/api/alarms?pageSize=10&page=0&sortProperty=type&sortOrder=ASC",
                "/api/v2/alarms?pageSize=10&page=0&typeList=Own&sortProperty=createdTime&sortOrder=DESC",
                "/api/v2/alarms?pageSize=1&page=0&sortProperty=type&sortOrder=DESC");
        String highestSeverity = "/api/alarm/highestSeverity/CUSTOMER/" + customerId.getId();
        List<String> severityRequests = List.of(
                highestSeverity,
                highestSeverity + "?searchStatus=ACTIVE",
                highestSeverity + "?status=ACTIVE_ACK",
                highestSeverity + "?assigneeId=" + UUID.randomUUID());

        // Sorts whose values tie (no assignee, no label, ...): the order of tied alarms is not defined on either path
        List<String> tiedSortRequests = List.of("assignTs", "startTs", "endTs", "ackTs", "clearTs", "acknowledged", "cleared",
                        "originatorId", "originatorType", "originatorName", "originatorLabel", "assigneeId", "assigneeEmail",
                        "assigneeFirstName", "assigneeLastName", "status")
                .stream().map(property -> customerAlarmsV2 + "?pageSize=10&page=0&sortOrder=ASC&sortProperty=" + property)
                .toList();

        login(USER_EMAIL, USER_PASSWORD);
        List<List<Object>> byOriginator = results(requests);
        List<AlarmSeverity> byOriginatorSeverities = severities(severityRequests);
        List<Object> byOriginatorTiedSorts = unorderedResults(tiedSortRequests);
        doGet("/api/v2/alarms?pageSize=10&page=0&sortProperty=unknownProperty").andExpect(status().isBadRequest());

        loginTenantAdmin();
        genericRole.setExcludedPermissions(null);
        doPost("/api/role", genericRole, Role.class);
        login(USER_EMAIL, USER_PASSWORD);

        assertThat(byOriginator).isEqualTo(results(requests));
        assertThat(byOriginatorTiedSorts).isEqualTo(unorderedResults(tiedSortRequests));
        assertThat(byOriginatorSeverities).isEqualTo(severities(severityRequests))
                .containsExactly(AlarmSeverity.CRITICAL, AlarmSeverity.CRITICAL, null, null);
    }

    // Per request: the total, the page count, whether there is a next page, then the alarm ids in order
    private List<List<Object>> results(List<String> requests) throws Exception {
        List<List<Object>> results = new ArrayList<>();
        for (String request : requests) {
            PageData<AlarmInfo> page = doGetTyped(request, PAGE_OF_ALARMS);
            List<Object> result = new ArrayList<>(List.of(request, page.getTotalElements(), page.getTotalPages(), page.hasNext()));
            page.getData().forEach(alarm -> result.add(alarm.getId()));
            results.add(result);
        }
        return results;
    }

    // Per request: the total and the set of alarm ids
    private List<Object> unorderedResults(List<String> requests) throws Exception {
        List<Object> results = new ArrayList<>();
        for (String request : requests) {
            PageData<AlarmInfo> page = doGetTyped(request, PAGE_OF_ALARMS);
            results.add(List.of(request, page.getTotalElements(), page.getData().stream().map(AlarmInfo::getId).collect(Collectors.toSet())));
        }
        return results;
    }

    // The highest severity per request, null where no alarm matches
    private List<AlarmSeverity> severities(List<String> requests) throws Exception {
        List<AlarmSeverity> severities = new ArrayList<>();
        for (String request : requests) {
            String body = doGet(request).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            severities.add(body.isEmpty() ? null : JacksonUtil.fromString(body, AlarmSeverity.class));
        }
        return severities;
    }

    @FunctionalInterface
    private interface AlarmRequest {
        ResultActions perform(Alarm alarm) throws Exception;
    }

    // Every endpoint that acts on an alarm by id but the delete, which the tests call themselves. The comments to delete
    // are created here, by the tenant administrator
    private Map<String, AlarmRequest> alarmRequests() throws Exception {
        Map<AlarmId, String> commentIds = Map.of(
                movedAlarm.getId(), saveComment(movedAlarm).getId().getId().toString(),
                ownAlarm.getId(), saveComment(ownAlarm).getId().getId().toString());
        Map<String, AlarmRequest> requests = new LinkedHashMap<>();
        requests.put("get alarm", alarm -> doGet("/api/alarm/" + alarm.getId().getId()));
        requests.put("get alarm info", alarm -> doGet("/api/alarm/info/" + alarm.getId().getId()));
        requests.put("ack", alarm -> doPost("/api/alarm/" + alarm.getId().getId() + "/ack"));
        requests.put("clear", alarm -> doPost("/api/alarm/" + alarm.getId().getId() + "/clear"));
        requests.put("assign", alarm -> doPost("/api/alarm/" + alarm.getId().getId() + "/assign/" + customerBUser.getId().getId()));
        requests.put("unassign", alarm -> doDelete("/api/alarm/" + alarm.getId().getId() + "/assign"));
        requests.put("assignable users", alarm -> doGet("/api/users/assign/" + alarm.getId().getId() + "?pageSize=10&page=0"));
        requests.put("get comments", alarm -> doGet("/api/alarm/" + alarm.getId().getId() + "/comment?pageSize=10&page=0"));
        requests.put("add comment", alarm -> doPost("/api/alarm/" + alarm.getId().getId() + "/comment", newComment()));
        requests.put("delete comment", alarm -> doDelete("/api/alarm/" + alarm.getId().getId() + "/comment/" + commentIds.get(alarm.getId())));
        return requests;
    }

    private AlarmComment saveComment(Alarm alarm) {
        return doPost("/api/alarm/" + alarm.getId().getId() + "/comment", newComment(), AlarmComment.class);
    }

    private static AlarmComment newComment() {
        return AlarmComment.builder().comment(JacksonUtil.newObjectNode().put("text", "comment")).build();
    }

    // The alarms of the user's owner: a query without an entity filter, as the alarms page subscribes to
    private static AlarmDataQuery ownerAlarmsQuery() {
        AlarmDataPageLink pageLink = new AlarmDataPageLink();
        pageLink.setPage(0);
        pageLink.setPageSize(20);
        pageLink.setSortOrder(new EntityDataSortOrder(new EntityKey(EntityKeyType.ALARM_FIELD, "createdTime")));
        return new AlarmDataQuery(null, pageLink, List.of(), List.of(), List.of(), List.of(new EntityKey(EntityKeyType.ALARM_FIELD, "type")));
    }

    private static PageData<AlarmData> parseAlarmData(String msg) {
        AlarmDataUpdate update = JacksonUtil.fromString(msg, AlarmDataUpdate.class);
        assertThat(update.getErrorCode()).as(msg).isZero();
        return update.getData();
    }

    private long countOwnerAlarms(boolean propagated) throws Exception {
        AlarmCountQuery query = new AlarmCountQuery();
        query.setSearchPropagatedAlarms(propagated);
        return doPostWithResponse("/api/alarmsQuery/count", query, Long.class);
    }

    // The alarms the entity itself raised
    private PageData<AlarmData> findOriginatorAlarms(EntityId entityId) throws Exception {
        AlarmDataQuery query = propagatedAlarmsQuery(entityId);
        query.getPageLink().setSearchPropagatedAlarms(false);
        return doPostWithTypedResponse("/api/alarmsQuery/find", query, new TypeReference<>() {});
    }

    private long countOriginatorAlarms(EntityId entityId) throws Exception {
        return doPostWithResponse("/api/alarmsQuery/count", new AlarmCountQuery(singleEntity(entityId)), Long.class);
    }

    private static final TypeReference<PageData<AlarmInfo>> PAGE_OF_ALARMS = new TypeReference<>() {};

    private PageData<AlarmData> findPropagatedAlarms(EntityId entityId) throws Exception {
        return doPostWithTypedResponse("/api/alarmsQuery/find", propagatedAlarmsQuery(entityId), new TypeReference<>() {});
    }

    private long countPropagatedAlarms(EntityId entityId) throws Exception {
        AlarmCountQuery query = new AlarmCountQuery(singleEntity(entityId));
        query.setSearchPropagatedAlarms(true);
        return doPostWithResponse("/api/alarmsQuery/count", query, Long.class);
    }

    private static AlarmDataQuery propagatedAlarmsQuery(EntityId entityId) {
        AlarmDataPageLink pageLink = new AlarmDataPageLink();
        pageLink.setPage(0);
        pageLink.setPageSize(10);
        pageLink.setSearchPropagatedAlarms(true);
        pageLink.setSortOrder(new EntityDataSortOrder(new EntityKey(EntityKeyType.ALARM_FIELD, "createdTime")));
        return new AlarmDataQuery(singleEntity(entityId), pageLink, List.of(), List.of(), List.of(),
                List.of(new EntityKey(EntityKeyType.ALARM_FIELD, "type")));
    }

    private static SingleEntityFilter singleEntity(EntityId entityId) {
        SingleEntityFilter filter = new SingleEntityFilter();
        filter.setSingleEntity(AliasEntityId.fromEntityId(entityId));
        return filter;
    }

    private static List<String> types(PageData<AlarmInfo> alarms) {
        return alarms.getData().stream().map(AlarmInfo::getType).toList();
    }

    private static List<String> alarmDataTypes(PageData<AlarmData> alarms) {
        return alarms.getData().stream().map(AlarmData::getType).toList();
    }

    private Customer saveCustomer(String title, CustomerId parent) {
        Customer customer = new Customer();
        customer.setTitle(title);
        customer.setParentCustomerId(parent);
        return doPost("/api/customer", customer, Customer.class);
    }

    private Device saveDevice(String name, CustomerId owner) {
        Device device = new Device();
        device.setName(name);
        device.setType("default");
        device.setCustomerId(owner);
        return doPost("/api/device", device, Device.class);
    }

    private Alarm saveAlarm(String type, EntityId originator, CustomerId customer, AlarmSeverity severity) {
        Alarm alarm = Alarm.builder()
                .tenantId(tenantId)
                .customerId(customer)
                .originator(originator)
                .type(type)
                .severity(severity)
                .propagateToOwner(true)
                .build();
        return doPost("/api/alarm", alarm, Alarm.class);
    }

    private EntityGroup saveGroup(String name, EntityType type, EntityId owner) {
        EntityGroup group = new EntityGroup();
        group.setName(name);
        group.setType(type);
        group.setOwnerId(owner);
        return doPost("/api/entityGroup", group, EntityGroup.class);
    }

    private void addToGroup(EntityGroupId groupId, EntityId entityId) throws Exception {
        doPost("/api/entityGroup/" + groupId.getId() + "/addEntities", List.of(entityId.getId().toString()))
                .andExpect(status().isOk());
    }

    private void grant(EntityGroupId userGroupId, Role role, EntityGroupId entityGroupId, EntityType entityGroupType) {
        doPost("/api/groupPermission", new GroupPermission(tenantId, userGroupId, role.getId(), entityGroupId, entityGroupType, false),
                GroupPermission.class);
    }

}
