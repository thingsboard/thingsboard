// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
package org.thingsboard.server.service.iot_hub;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.exception.ExceptionUtils;
import org.springframework.stereotype.Service;
import org.thingsboard.common.util.ExceptionUtil;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.Customer;
import org.thingsboard.server.common.data.Dashboard;
import org.thingsboard.server.common.data.Device;
import org.thingsboard.server.common.data.DeviceProfile;
import org.thingsboard.server.common.data.HasTenantId;
import org.thingsboard.server.common.data.EntityType;
import org.thingsboard.server.common.data.asset.AssetProfile;
import org.thingsboard.server.common.data.alarm.AlarmInfo;
import org.thingsboard.server.common.data.alarm.AlarmQueryV2;
import org.thingsboard.server.common.data.alarm.AlarmSearchStatus;
import org.thingsboard.server.common.data.cf.CalculatedField;
import org.thingsboard.server.common.data.cf.CalculatedFieldType;
import org.thingsboard.server.common.data.cf.configuration.AlarmCalculatedFieldConfiguration;
import org.thingsboard.server.common.data.cf.configuration.ArgumentsBasedCalculatedFieldConfiguration;
import org.thingsboard.server.common.data.cf.configuration.geofencing.GeofencingCalculatedFieldConfiguration;
import org.thingsboard.server.common.data.converter.Converter;
import org.thingsboard.server.common.data.exception.ThingsboardException;
import org.thingsboard.server.common.data.group.EntityGroup;
import org.thingsboard.server.common.data.group.EntityGroupInfo;
import org.thingsboard.server.common.data.id.AssetProfileId;
import org.thingsboard.server.common.data.id.CalculatedFieldId;
import org.thingsboard.server.common.data.id.ConverterId;
import org.thingsboard.server.common.data.id.CustomerId;
import org.thingsboard.server.common.data.id.DashboardId;
import org.thingsboard.server.common.data.id.DeviceId;
import org.thingsboard.server.common.data.id.DeviceProfileId;
import org.thingsboard.server.common.data.id.EntityGroupId;
import org.thingsboard.server.common.data.id.EntityId;
import org.thingsboard.server.common.data.id.IntegrationId;
import org.thingsboard.server.common.data.id.IotHubInstalledItemId;
import org.thingsboard.server.common.data.id.RuleChainId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.integration.Integration;
import org.thingsboard.server.common.data.iot_hub.AlarmRuleInstalledItemDescriptor;
import org.thingsboard.server.common.data.iot_hub.CalculatedFieldInstalledItemDescriptor;
import org.thingsboard.server.common.data.iot_hub.DeviceInstalledItemDescriptor;
import org.thingsboard.server.common.data.iot_hub.IotHubInstalledItem;
import org.thingsboard.server.common.data.iot_hub.IotHubInstalledItemDescriptor;
import org.thingsboard.server.common.data.iot_hub.RuleChainInstalledItemDescriptor;
import org.thingsboard.server.common.data.iot_hub.SolutionTemplateInstalledItemDescriptor;
import org.thingsboard.server.common.data.iot_hub.WidgetInstalledItemDescriptor;
import org.thingsboard.server.common.data.subscription.SubscriptionException;
import org.thingsboard.server.exception.DataValidationException;
import org.thingsboard.server.exception.EntitiesLimitExceededException;
import org.thingsboard.server.common.data.page.PageData;
import org.thingsboard.server.common.data.page.PageLink;
import org.thingsboard.server.common.data.page.TimePageLink;
import org.thingsboard.server.service.solutions.SolutionService;
import org.thingsboard.server.service.solutions.data.solution.SolutionInstallResponse;
import org.thingsboard.server.common.data.permission.Operation;
import org.thingsboard.server.common.data.rule.RuleChain;
import org.thingsboard.server.common.data.rule.NodeConnectionInfo;
import org.thingsboard.server.common.data.rule.RuleChainMetaData;
import org.thingsboard.server.common.data.rule.RuleNode;
import org.thingsboard.server.common.data.widget.WidgetTypeDetails;
import org.thingsboard.server.dao.asset.AssetProfileService;
import org.thingsboard.server.dao.alarm.AlarmService;
import org.thingsboard.server.dao.cf.CalculatedFieldService;
import org.thingsboard.server.dao.converter.ConverterService;
import org.thingsboard.server.dao.customer.CustomerService;
import org.thingsboard.server.dao.dashboard.DashboardService;
import org.thingsboard.server.dao.device.DeviceProfileService;
import org.thingsboard.server.dao.device.DeviceService;
import org.thingsboard.server.dao.group.EntityGroupService;
import org.thingsboard.server.dao.entity.EntityService;
import org.thingsboard.server.dao.integration.IntegrationService;
import org.thingsboard.server.dao.iot_hub.IotHubInstalledItemService;
import org.thingsboard.server.dao.rule.RuleChainService;
import org.thingsboard.server.dao.widget.WidgetTypeService;
import org.thingsboard.server.queue.util.TbCoreComponent;
import org.thingsboard.server.service.entitiy.asset.profile.TbAssetProfileService;
import org.thingsboard.server.service.entitiy.alarm.TbAlarmService;
import org.thingsboard.server.service.entitiy.cf.TbCalculatedFieldService;
import org.thingsboard.server.service.entitiy.converter.TbConverterService;
import org.thingsboard.server.service.entitiy.dashboard.TbDashboardService;
import org.thingsboard.server.service.entitiy.device.TbDeviceService;
import org.thingsboard.server.service.entitiy.device.profile.TbDeviceProfileService;
import org.thingsboard.server.service.entitiy.widgets.type.TbWidgetTypeService;
import org.thingsboard.server.service.install.ProjectInfo;
import org.thingsboard.server.service.rule.TbRuleChainService;
import org.thingsboard.server.service.security.model.SecurityUser;
import org.thingsboard.server.service.security.permission.AccessControlService;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Service
@TbCoreComponent
@RequiredArgsConstructor
@Slf4j
public class DefaultIotHubService implements IotHubService {

    private static final String ACTION_INSTALL = "install";
    private static final String ACTION_UPDATE = "update";
    private static final String SECTION_PACKAGE_DATA = "package data";
    private static final String SECTION_RULE_CHAIN_METADATA = "rule chain metadata";

    private static final String ITEM_TYPE_WIDGET = "widget";
    private static final String ITEM_TYPE_CALCULATED_FIELD = "calculated field";
    private static final String ITEM_TYPE_ALARM_RULE = "alarm rule";
    private static final String ITEM_TYPE_RULE_CHAIN = "rule chain";
    private static final String ITEM_TYPE_DEVICE_PROFILE = "device profile";

    private final IotHubRestClient iotHubRestClient;
    private final TbWidgetTypeService tbWidgetTypeService;
    private final TbDashboardService tbDashboardService;
    private final TbCalculatedFieldService tbCalculatedFieldService;
    private final RuleChainService ruleChainService;
    private final TbRuleChainService tbRuleChainService;
    private final TbDeviceProfileService tbDeviceProfileService;
    private final AssetProfileService assetProfileService;
    private final TbAssetProfileService tbAssetProfileService;
    private final IotHubInstalledItemService iotHubInstalledItemService;
    private final WidgetTypeService widgetTypeService;
    private final DashboardService dashboardService;
    private final CalculatedFieldService calculatedFieldService;
    private final DeviceProfileService deviceProfileService;
    private final DeviceService deviceService;
    private final EntityService entityService;
    private final TbDeviceService tbDeviceService;
    private final SolutionService solutionService;
    private final EntityGroupService entityGroupService;
    private final AccessControlService accessControlService;
    private final CustomerService customerService;
    private final IntegrationService integrationService;
    private final ConverterService converterService;
    private final TbConverterService tbConverterService;
    private final ProjectInfo projectInfo;
    private final DevicePackageEntities devicePackageEntities;
    private final AlarmService alarmService;
    private final TbAlarmService tbAlarmService;

    // Field names of the marketplace version JSON payload. Both the install path and the
    // install-plan resolver parse the same shape, so the contract lives here in one place.
    private static final String FIELD_ID = "id";
    private static final String FIELD_ITEM_ID = "itemId";
    private static final String FIELD_TYPE = "type";
    private static final String FIELD_NAME = "name";
    private static final String FIELD_VERSION = "version";
    private static final String FIELD_RELATED_ITEMS = "relatedItems";

    @Override
    public InstallItemVersionResult installItemVersion(SecurityUser user, String versionId, JsonNode data, HttpServletRequest request) {
        TenantId tenantId = user.getTenantId();
        log.info("[{}] Installing IoT Hub item version: {}", tenantId, versionId);

        JsonNode versionInfo = iotHubRestClient.getVersionInfo(versionId);
        if (versionInfo == null) {
            throw new IllegalArgumentException("Failed to get version info from IoT Hub");
        }

        try {
            IotHubInstalledItem installedItem = doInstallVersion(user, versionId, data, request);
            return InstallItemVersionResult.success(installedItem.getDescriptor());
        } catch (Exception e) {
            log.error("[{}] Failed to install IoT Hub item version: {}", tenantId, versionId, e);
            if (e instanceof EntitiesLimitExceededException el) {
                throw el;
            } else if (e instanceof SubscriptionException se) {
                throw se;
            }
            return InstallItemVersionResult.error(e.getMessage());
        }
    }

    /**
     * Fetch + apply a single marketplace version, persist the installed-item record, and ping
     * the marketplace install counter. Throws on failure so callers (cascade install) can roll back.
     * Package-private so the cascade-install / rollback orchestration can be unit-tested in isolation.
     */
    IotHubInstalledItem doInstallVersion(SecurityUser user, String versionId, JsonNode data, HttpServletRequest request) throws Exception {
        TenantId tenantId = user.getTenantId();
        JsonNode versionInfo = iotHubRestClient.getVersionInfo(versionId);
        String itemType = versionInfo.get(FIELD_TYPE).asText();
        String itemName = versionInfo.get(FIELD_NAME).asText();
        UUID itemId = UUID.fromString(versionInfo.get(FIELD_ITEM_ID).asText());
        String version = versionInfo.get(FIELD_VERSION).asText();
        log.debug("[{}] Fetched version info: {} (type: {})", tenantId, itemName, itemType);

        byte[] fileData = iotHubRestClient.getVersionFileData(versionId);
        log.debug("[{}] Fetched file data, size: {} bytes", tenantId, fileData != null ? fileData.length : 0);

        IotHubInstalledItemDescriptor descriptor = switch (itemType) {
            case "WIDGET" -> installWidget(user, tenantId, fileData);
            case "CALCULATED_FIELD" -> installCalculatedField(user, tenantId, fileData, data);
            case "ALARM_RULE" -> installAlarmRule(user, tenantId, fileData, data);
            case "RULE_CHAIN" -> installRuleChain(user, tenantId, fileData, data);
            case "DEVICE" -> installDeviceProfile(user, tenantId, fileData);
            case "SOLUTION_TEMPLATE" -> installSolution(user, tenantId, fileData, request);
            default -> throw new IllegalArgumentException("Unsupported IoT Hub item type: " + itemType);
        };

        IotHubInstalledItem installedItem = new IotHubInstalledItem();
        installedItem.setTenantId(tenantId);
        installedItem.setItemId(itemId);
        installedItem.setItemVersionId(UUID.fromString(versionId));
        installedItem.setItemName(itemName);
        installedItem.setItemType(itemType);
        installedItem.setVersion(version);
        installedItem.setDescriptor(descriptor);
        try {
            installedItem = iotHubInstalledItemService.save(tenantId, installedItem);
        } catch (Exception e) {
            // Tracking save failed after the entity was already created locally — compensate by
            // deleting the orphaned entity so the user is not left with an installed item that
            // IoT Hub update/delete flows cannot see.
            log.error("[{}] Failed to save IoT Hub installed-item tracking row for {} ({}); rolling back created entity",
                    tenantId, itemName, itemType, e);
            try {
                deleteEntityForDescriptor(user, tenantId, descriptor, null);
            } catch (Exception rb) {
                log.error("[{}] Compensating delete after failed tracking save threw — entity may remain orphaned",
                        tenantId, rb);
            }
            throw e;
        }

        try {
            InstallReport report = buildInstallReport(tenantId.getId(), user.getId().getId(),
                    projectInfo.getProjectVersion(), projectInfo.getProductType());
            iotHubRestClient.reportVersionInstalled(versionId, report);
        } catch (Exception e) {
            log.warn("[{}] Failed to report install for version {}: {}", tenantId, versionId, e.getMessage());
        }
        log.info("[{}] Successfully installed IoT Hub item version: {} (type: {})", tenantId, itemName, itemType);
        return installedItem;
    }

    private WidgetInstalledItemDescriptor installWidget(SecurityUser user, TenantId tenantId, byte[] fileData) throws Exception {
        WidgetTypeDetails widgetTypeDetails;
        try {
            widgetTypeDetails = JacksonUtil.fromString(new String(fileData), WidgetTypeDetails.class, true);
        } catch (Exception e) {
            throw parseFailure(ACTION_INSTALL, ITEM_TYPE_WIDGET, e);
        }
        widgetTypeDetails.setId(null);
        widgetTypeDetails.setTenantId(tenantId);
        WidgetTypeDetails saved = tbWidgetTypeService.save(widgetTypeDetails, false, user);
        log.debug("[{}] Widget installed: {}", tenantId, saved.getName());
        WidgetInstalledItemDescriptor descriptor = new WidgetInstalledItemDescriptor();
        descriptor.setWidgetTypeId(saved.getId());
        return descriptor;
    }

    private EntityGroupInfo checkEntityGroup(SecurityUser user, EntityGroupId entityGroupId) throws ThingsboardException {
        EntityGroupInfo entityGroup = entityGroupService.findEntityGroupInfoByTenantIdAndId(user.getTenantId(), entityGroupId);
        if (entityGroup == null) {
            throw new IllegalArgumentException("Entity group with id [" + entityGroupId + "] is not found");
        }
        accessControlService.checkEntityGroupInfoPermission(user, Operation.READ, entityGroup);
        return entityGroup;
    }

    private CalculatedFieldInstalledItemDescriptor installCalculatedField(SecurityUser user, TenantId tenantId, byte[] fileData, JsonNode data) throws Exception {
        CalculatedField calculatedField;
        try {
            calculatedField = JacksonUtil.fromString(new String(fileData), CalculatedField.class, true);
        } catch (Exception e) {
            throw parseFailure(ACTION_INSTALL, ITEM_TYPE_CALCULATED_FIELD, e);
        }
        calculatedField.setId(null);
        calculatedField.setTenantId(tenantId);
        mapTenantReferences(calculatedField, tenantId);
        if (data != null && data.has("entityId")) {
            EntityId entityId = JacksonUtil.treeToValue(data.get("entityId"), EntityId.class);
            calculatedField.setEntityId(entityId);
        }
        CalculatedField saved = tbCalculatedFieldService.save(calculatedField, user);
        log.debug("[{}] Calculated field installed: {}", tenantId, saved.getName());
        CalculatedFieldInstalledItemDescriptor descriptor = new CalculatedFieldInstalledItemDescriptor();
        descriptor.setCalculatedFieldId(saved.getId());
        descriptor.setEntityId(saved.getEntityId());
        return descriptor;
    }

    private AlarmRuleInstalledItemDescriptor installAlarmRule(SecurityUser user, TenantId tenantId, byte[] fileData, JsonNode data) throws Exception {
        CalculatedField alarmRule;
        try {
            alarmRule = JacksonUtil.fromString(new String(fileData), CalculatedField.class, true);
        } catch (Exception e) {
            throw parseFailure(ACTION_INSTALL, ITEM_TYPE_ALARM_RULE, e);
        }
        if (alarmRule.getType() != CalculatedFieldType.ALARM) {
            throw new Exception("Expected ALARM-type calculated field for ALARM_RULE install; got: " + alarmRule.getType());
        }
        alarmRule.setId(null);
        alarmRule.setTenantId(tenantId);
        mapTenantReferences(alarmRule, tenantId);
        if (data != null && data.has("entityId")) {
            EntityId entityId = JacksonUtil.treeToValue(data.get("entityId"), EntityId.class);
            alarmRule.setEntityId(entityId);
        }
        CalculatedField saved = tbCalculatedFieldService.save(alarmRule, user);
        log.debug("[{}] Alarm rule installed: {}", tenantId, saved.getName());
        AlarmRuleInstalledItemDescriptor descriptor = new AlarmRuleInstalledItemDescriptor();
        descriptor.setCalculatedFieldId(saved.getId());
        descriptor.setEntityId(saved.getEntityId());
        return descriptor;
    }

    private RuleChainInstalledItemDescriptor installRuleChain(
            SecurityUser user, TenantId tenantId, byte[] fileData, JsonNode data) throws Exception {
        JsonNode json = JacksonUtil.toJsonNode(new String(fileData));

        RuleChain ruleChain;
        try {
            ruleChain = JacksonUtil.fromString(json.get("ruleChain").toString(), RuleChain.class, true);
        } catch (Exception e) {
            throw parseFailure(ACTION_INSTALL, ITEM_TYPE_RULE_CHAIN, e);
        }

        RuleChainMetaData metadata;
        try {
            metadata = JacksonUtil.fromString(json.get("metadata").toString(), RuleChainMetaData.class, true);
        } catch (Exception e) {
            throw parseFailure(ACTION_INSTALL, ITEM_TYPE_RULE_CHAIN, SECTION_RULE_CHAIN_METADATA, e);
        }

        ruleChain.setId(null);
        ruleChain.setTenantId(tenantId);
        RuleChain savedRuleChain = ruleChainService.saveRuleChain(ruleChain);

        metadata.setRuleChainId(savedRuleChain.getId());
        metadata.setVersion(savedRuleChain.getVersion());
        ruleChainService.saveRuleChainMetaData(tenantId, metadata, tbRuleChainService::updateRuleNodeConfiguration);

        log.debug("[{}] Rule chain installed: {}", tenantId, savedRuleChain.getName());

        RuleChainInstalledItemDescriptor descriptor = new RuleChainInstalledItemDescriptor();
        descriptor.setRuleChainId(savedRuleChain.getId());

        if (data != null && data.has("entityId") && !data.get("entityId").isNull()) {
            EntityId entityId = JacksonUtil.treeToValue(data.get("entityId"), EntityId.class);
            setAsDefaultRuleChain(user, tenantId, entityId, savedRuleChain.getId());
            descriptor.setTargetProfileId(entityId);
        }

        return descriptor;
    }

    private void setAsDefaultRuleChain(SecurityUser user, TenantId tenantId,
                                       EntityId entityId, RuleChainId ruleChainId) throws Exception {
        switch (entityId.getEntityType()) {
            case DEVICE_PROFILE -> {
                DeviceProfile profile = deviceProfileService.findDeviceProfileById(
                        tenantId, (DeviceProfileId) entityId);
                if (profile == null) {
                    throw new IllegalArgumentException(
                            "Device profile not found: " + entityId.getId());
                }
                profile.setDefaultRuleChainId(ruleChainId);
                tbDeviceProfileService.save(profile, user);
                log.debug("[{}] Set rule chain {} as default on device profile {}",
                        tenantId, ruleChainId.getId(), entityId.getId());
            }
            case ASSET_PROFILE -> {
                AssetProfile profile = assetProfileService.findAssetProfileById(
                        tenantId, (AssetProfileId) entityId);
                if (profile == null) {
                    throw new IllegalArgumentException(
                            "Asset profile not found: " + entityId.getId());
                }
                profile.setDefaultRuleChainId(ruleChainId);
                tbAssetProfileService.save(profile, user);
                log.debug("[{}] Set rule chain {} as default on asset profile {}",
                        tenantId, ruleChainId.getId(), entityId.getId());
            }
            default -> throw new IllegalArgumentException(
                    "Rule chain can only be set as default on device or asset profile, got: "
                            + entityId.getEntityType());
        }
    }

    private DeviceInstalledItemDescriptor installDeviceProfile(SecurityUser user, TenantId tenantId, byte[] fileData) throws Exception {
        DeviceProfile deviceProfile;
        try {
            deviceProfile = JacksonUtil.fromString(new String(fileData), DeviceProfile.class, true);
        } catch (Exception e) {
            throw parseFailure(ACTION_INSTALL, ITEM_TYPE_DEVICE_PROFILE, e);
        }
        deviceProfile.setId(null);
        deviceProfile.setTenantId(tenantId);
        tbDeviceProfileService.save(deviceProfile, user);
        log.debug("[{}] Device profile installed: {}", tenantId, deviceProfile.getName());
        return new DeviceInstalledItemDescriptor();
    }

    private SolutionTemplateInstalledItemDescriptor installSolution(SecurityUser user, TenantId tenantId, byte[] fileData, HttpServletRequest request) throws Exception {
        SolutionInstallResponse response = solutionService.installSolution(user, tenantId, fileData, request);
        if (!response.isSuccess()) {
            throw new RuntimeException(response.getDetails());
        }
        SolutionTemplateInstalledItemDescriptor descriptor = new SolutionTemplateInstalledItemDescriptor();
        descriptor.setCreatedEntityIds(response.getCreatedEntityIds());
        descriptor.setTenantTelemetryKeys(response.getTenantTelemetryKeys());
        descriptor.setTenantAttributeKeys(response.getTenantAttributeKeys());
        descriptor.setDashboardGroupId(response.getDashboardGroupId());
        descriptor.setDashboardId(response.getDashboardId());
        descriptor.setPublicId(response.getPublicId());
        descriptor.setMainDashboardPublic(response.isMainDashboardPublic());
        descriptor.setDetails(response.getDetails());
        return descriptor;
    }

    @Override
    public UpdateItemVersionResult updateItemVersion(SecurityUser user, IotHubInstalledItemId installedItemId, String versionId, boolean force, HttpServletRequest request) {
        TenantId tenantId = user.getTenantId();
        log.info("[{}] Updating IoT Hub installed item {} to version: {}", tenantId, installedItemId, versionId);

        try {
            IotHubInstalledItem installedItem = iotHubInstalledItemService.findById(tenantId, installedItemId);
            if (installedItem == null) {
                throw new IllegalArgumentException("Installed item not found");
            }

            String itemType = installedItem.getItemType();
            if ("DEVICE".equals(itemType)) {
                // Updated in one transaction from the install wizard of the new version, see DevicePackageService
                throw new IllegalArgumentException("A device package is updated by the install wizard of the new version");
            }
            IotHubInstalledItemDescriptor descriptor = installedItem.getDescriptor();

            // Skip checksum validation for solution templates
            if (!"SOLUTION_TEMPLATE".equals(itemType)) {
                JsonNode installedVersionInfo = iotHubRestClient.getVersionInfo(installedItem.getItemVersionId().toString());
                if (installedVersionInfo == null) {
                    throw new IllegalArgumentException("Failed to get installed version info from IoT Hub");
                }
                String installedChecksum = installedVersionInfo.has("checksum") ? installedVersionInfo.get("checksum").asText() : null;
                log.info("[{}] Installed version info: name={}, version={}, checksum={}", tenantId, installedItem.getItemName(), installedItem.getVersion(), installedChecksum);

                if (!force) {
                    String entityChecksum = calculateEntityChecksum(tenantId, installedItem);
                    boolean entityModified = installedChecksum != null && !installedChecksum.equals(entityChecksum);
                    log.info("[{}] Entity checksum: {}, modified: {}", tenantId, entityChecksum, entityModified);

                    if (entityModified) {
                        return UpdateItemVersionResult.entityModified();
                    }
                }
            }

            JsonNode versionInfo = iotHubRestClient.getVersionInfo(versionId);

            if (versionInfo == null) {
                throw new IllegalArgumentException("Failed to get version info from IoT Hub");
            }

            String updateItemType = versionInfo.get("type").asText();
            if (!itemType.equals(updateItemType)) {
                throw new IllegalArgumentException("Installed item type does not match the new version's item type.");
            }

            String itemName = versionInfo.get("name").asText();
            String version = versionInfo.get("version").asText();

            byte[] fileData = iotHubRestClient.getVersionFileData(versionId);
            log.info("[{}] Fetched update file data, size: {} bytes", tenantId, fileData != null ? fileData.length : 0);

            switch (itemType) {
                case "WIDGET" -> updateWidget(user, tenantId, (WidgetInstalledItemDescriptor) descriptor, fileData);
                case "CALCULATED_FIELD" -> updateCalculatedField(user, tenantId, (CalculatedFieldInstalledItemDescriptor) descriptor, fileData);
                case "ALARM_RULE" -> updateAlarmRule(user, tenantId, (AlarmRuleInstalledItemDescriptor) descriptor, fileData);
                case "RULE_CHAIN" -> updateRuleChain(tenantId, (RuleChainInstalledItemDescriptor) descriptor, fileData);
                case "SOLUTION_TEMPLATE" -> {
                    SolutionTemplateInstalledItemDescriptor stDescriptor = (SolutionTemplateInstalledItemDescriptor) descriptor;
                    solutionService.deleteSolution(tenantId, stDescriptor, user);
                    SolutionInstallResponse response = solutionService.installSolution(user, tenantId, fileData, request);
                    if (!response.isSuccess()) {
                        throw new RuntimeException(response.getDetails());
                    }
                    stDescriptor.setCreatedEntityIds(response.getCreatedEntityIds());
                    stDescriptor.setTenantTelemetryKeys(response.getTenantTelemetryKeys());
                    stDescriptor.setTenantAttributeKeys(response.getTenantAttributeKeys());
                    stDescriptor.setDashboardGroupId(response.getDashboardGroupId());
                    stDescriptor.setDashboardId(response.getDashboardId());
                    stDescriptor.setPublicId(response.getPublicId());
                    stDescriptor.setMainDashboardPublic(response.isMainDashboardPublic());
                    stDescriptor.setDetails(response.getDetails());
                }
                default -> throw new IllegalArgumentException("Unsupported IoT Hub item type: " + itemType);
            }

            installedItem.setItemVersionId(UUID.fromString(versionId));
            installedItem.setItemName(itemName);
            installedItem.setVersion(version);
            iotHubInstalledItemService.save(tenantId, installedItem);

            log.info("[{}] Successfully updated IoT Hub item {} to version: {}", tenantId, itemName, version);

            return UpdateItemVersionResult.success(installedItem.getDescriptor());
        } catch (Exception e) {
            log.error("[{}] Failed to update IoT Hub installed item {} to version: {}", tenantId, installedItemId, versionId, e);
            return UpdateItemVersionResult.error(e.getMessage());
        }
    }

    private void updateWidget(SecurityUser user, TenantId tenantId, WidgetInstalledItemDescriptor descriptor, byte[] fileData) throws Exception {
        WidgetTypeDetails newWidgetType;
        try {
            newWidgetType = JacksonUtil.fromString(new String(fileData), WidgetTypeDetails.class, true);
        } catch (Exception e) {
            throw parseFailure(ACTION_UPDATE, ITEM_TYPE_WIDGET, e);
        }
        WidgetTypeDetails existing = widgetTypeService.findWidgetTypeDetailsById(tenantId, descriptor.getWidgetTypeId());
        if (existing == null) {
            throw new Exception("Widget not found for update");
        }
        existing.setName(newWidgetType.getName());
        existing.setDescriptor(newWidgetType.getDescriptor());
        tbWidgetTypeService.save(existing, false, user);
    }

    private void updateCalculatedField(SecurityUser user, TenantId tenantId, CalculatedFieldInstalledItemDescriptor descriptor, byte[] fileData) throws Exception {
        CalculatedField newCf;
        try {
            newCf = JacksonUtil.fromString(new String(fileData), CalculatedField.class, true);
        } catch (Exception e) {
            throw parseFailure(ACTION_UPDATE, ITEM_TYPE_CALCULATED_FIELD, e);
        }
        CalculatedField existing = calculatedFieldService.findById(tenantId, descriptor.getCalculatedFieldId());
        if (existing == null) {
            throw new Exception("Calculated field not found for update");
        }
        existing.setName(newCf.getName());
        existing.setType(newCf.getType());
        existing.setConfiguration(newCf.getConfiguration());
        mapTenantReferences(existing, tenantId);
        tbCalculatedFieldService.save(existing, user);
    }

    private void updateAlarmRule(SecurityUser user, TenantId tenantId, AlarmRuleInstalledItemDescriptor descriptor, byte[] fileData) throws Exception {
        CalculatedField newCf;
        try {
            newCf = JacksonUtil.fromString(new String(fileData), CalculatedField.class, true);
        } catch (Exception e) {
            throw parseFailure(ACTION_UPDATE, ITEM_TYPE_ALARM_RULE, e);
        }
        if (newCf.getType() != CalculatedFieldType.ALARM) {
            throw new Exception("Expected ALARM-type calculated field for ALARM_RULE update; got: " + newCf.getType());
        }
        CalculatedField existing = calculatedFieldService.findById(tenantId, descriptor.getCalculatedFieldId());
        if (existing == null) {
            throw new Exception("Alarm rule not found for update");
        }
        existing.setName(newCf.getName());
        existing.setType(newCf.getType());
        existing.setConfiguration(newCf.getConfiguration());
        mapTenantReferences(existing, tenantId);
        tbCalculatedFieldService.save(existing, user);
    }

    static void mapTenantReferences(CalculatedField calculatedField, TenantId tenantId) {
        if (calculatedField.getConfiguration() instanceof GeofencingCalculatedFieldConfiguration geofencingCfg) {
            geofencingCfg.getZoneGroups().values().forEach(zoneGroupConfiguration -> {
                if (zoneGroupConfiguration.getRefEntityId() != null && zoneGroupConfiguration.getRefEntityId().getEntityType() == EntityType.TENANT) {
                    zoneGroupConfiguration.setRefEntityId(tenantId);
                }
            });
        } else if (calculatedField.getConfiguration() instanceof ArgumentsBasedCalculatedFieldConfiguration argBasedConfig
                && argBasedConfig.getArguments() != null) {
            argBasedConfig.getArguments().values().forEach(argument -> {
                if (argument.getRefEntityId() != null && argument.getRefEntityId().getEntityType() == EntityType.TENANT) {
                    argument.setRefEntityId(tenantId);
                }
            });
        }
    }

    private void updateRuleChain(TenantId tenantId, RuleChainInstalledItemDescriptor descriptor, byte[] fileData) throws Exception {
        JsonNode json = JacksonUtil.toJsonNode(new String(fileData));
        RuleChainMetaData metadata;
        try {
            metadata = JacksonUtil.fromString(json.get("metadata").toString(), RuleChainMetaData.class, true);
        } catch (Exception e) {
            throw parseFailure(ACTION_UPDATE, ITEM_TYPE_RULE_CHAIN, SECTION_RULE_CHAIN_METADATA, e);
        }
        RuleChain existing = ruleChainService.findRuleChainById(tenantId, descriptor.getRuleChainId());
        if (existing == null) {
            throw new Exception("Rule chain not found for update");
        }
        RuleChain newRuleChain;
        try {
            newRuleChain = JacksonUtil.fromString(json.get("ruleChain").toString(), RuleChain.class, true);
        } catch (Exception e) {
            throw parseFailure(ACTION_UPDATE, ITEM_TYPE_RULE_CHAIN, e);
        }
        existing.setName(newRuleChain.getName());
        RuleChain savedRuleChain = ruleChainService.saveRuleChain(existing);
        metadata.setRuleChainId(savedRuleChain.getId());
        metadata.setVersion(savedRuleChain.getVersion());
        ruleChainService.saveRuleChainMetaData(tenantId, metadata, tbRuleChainService::updateRuleNodeConfiguration);
    }

    private String calculateEntityChecksum(TenantId tenantId, IotHubInstalledItem installedItem) {
        IotHubInstalledItemDescriptor descriptor = installedItem.getDescriptor();
        if (descriptor instanceof WidgetInstalledItemDescriptor wd) {
            return calculateWidgetChecksum(tenantId, wd);
        } else if (descriptor instanceof CalculatedFieldInstalledItemDescriptor cd) {
            return calculateCalculatedFieldChecksum(tenantId, cd.getCalculatedFieldId());
        } else if (descriptor instanceof AlarmRuleInstalledItemDescriptor ad) {
            return calculateCalculatedFieldChecksum(tenantId, ad.getCalculatedFieldId());
        } else if (descriptor instanceof RuleChainInstalledItemDescriptor rd) {
            return calculateRuleChainChecksum(tenantId, rd);
        }
        return null;
    }

    private String calculateCalculatedFieldChecksum(TenantId tenantId, CalculatedFieldId calculatedFieldId) {
        CalculatedField cf = calculatedFieldService.findById(tenantId, calculatedFieldId);
        if (cf == null) {
            return null;
        }
        String content = (cf.getName() != null ? cf.getName() : "") +
                (cf.getType() != null ? cf.getType().name() : "") +
                (cf.getConfiguration() != null ? JacksonUtil.valueToTree(cf.getConfiguration()).toString() : "");
        return sha256(content);
    }

    private String calculateWidgetChecksum(TenantId tenantId, WidgetInstalledItemDescriptor descriptor) {
        WidgetTypeDetails widgetType = widgetTypeService.findWidgetTypeDetailsById(tenantId, descriptor.getWidgetTypeId());
        if (widgetType == null) {
            return null;
        }
        String content = (widgetType.getFqn() != null ? widgetType.getFqn() : "") +
                (widgetType.getName() != null ? widgetType.getName() : "") +
                (widgetType.getDescriptor() != null ? widgetType.getDescriptor().toString() : "");
        return sha256(content);
    }

    private String calculateRuleChainChecksum(TenantId tenantId, RuleChainInstalledItemDescriptor descriptor) {
        RuleChain ruleChain = ruleChainService.findRuleChainById(tenantId, descriptor.getRuleChainId());
        if (ruleChain == null) {
            return null;
        }
        RuleChainMetaData metadata = ruleChainService.loadRuleChainMetaData(tenantId, descriptor.getRuleChainId());
        StringBuilder content = new StringBuilder();
        content.append(ruleChain.getName() != null ? ruleChain.getName() : "");
        content.append(ruleChain.getType() != null ? ruleChain.getType().name() : "");
        if (metadata.getNodes() != null) {
            for (RuleNode node : metadata.getNodes()) {
                content.append(node.getType() != null ? node.getType() : "");
                content.append(node.getName() != null ? node.getName() : "");
                content.append(node.getConfiguration() != null ? node.getConfiguration().toString() : "");
            }
        }
        if (metadata.getConnections() != null) {
            for (NodeConnectionInfo conn : metadata.getConnections()) {
                content.append(conn.getFromIndex());
                content.append(conn.getToIndex());
                content.append(conn.getType() != null ? conn.getType() : "");
            }
        }
        return sha256(content.toString());
    }

    private static String sha256(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (Exception e) {
            throw new RuntimeException("Failed to calculate SHA-256", e);
        }
    }

    static InstallReport buildInstallReport(UUID tenantId, UUID userId, String tbVersion, String edition) {
        String salt = tenantId.toString();
        String tenantHash = sha256(salt + tenantId);
        String userHash = sha256(salt + userId);
        return new InstallReport(tenantHash, userHash, tbVersion, edition);
    }

    @Override
    public InstallItemVersionResult registerDeviceInstall(SecurityUser user, String versionId, DeviceInstalledItemDescriptor descriptor) {
        TenantId tenantId = user.getTenantId();
        log.info("[{}] Registering device package install for version: {}", tenantId, versionId);

        try {
            JsonNode versionInfo = iotHubRestClient.getVersionInfo(versionId);

            if (versionInfo == null) {
                throw new IllegalArgumentException("Failed to get version info from IoT Hub");
            }

            String itemName = versionInfo.get("name").asText();
            UUID itemId = UUID.fromString(versionInfo.get("itemId").asText());
            String version = versionInfo.get("version").asText();

            validateDevicePackageEntities(tenantId, descriptor);

            IotHubInstalledItem installedItem = new IotHubInstalledItem();
            installedItem.setTenantId(tenantId);
            installedItem.setItemId(itemId);
            installedItem.setItemVersionId(UUID.fromString(versionId));
            installedItem.setItemName(itemName);
            installedItem.setItemType("DEVICE");
            installedItem.setVersion(version);
            // So that an update can tell whether someone changed an entity since
            devicePackageEntities.addChecksums(tenantId, descriptor);
            installedItem.setDescriptor(descriptor);
            try {
                iotHubInstalledItemService.save(tenantId, installedItem);
            } catch (Exception e) {
                log.error("[{}] Failed to save IoT Hub installed-item tracking row for device package {} (version {}); rolling back created entities",
                        tenantId, itemName, version, e);
                try {
                    deleteEntityForDescriptor(user, tenantId, descriptor, null);
                } catch (Exception rb) {
                    log.error("[{}] Compensating delete after failed tracking save threw — device package entities may remain orphaned",
                            tenantId, rb);
                }
                throw e;
            }

            try {
                InstallReport report = buildInstallReport(tenantId.getId(), user.getId().getId(),
                        projectInfo.getProjectVersion(), projectInfo.getProductType());
                iotHubRestClient.reportVersionInstalled(versionId, report);
            } catch (Exception e) {
                log.warn("[{}] Failed to report install for version {}: {}", tenantId, versionId, e.getMessage());
            }
            log.info("[{}] Registered device package install: {} (version {})", tenantId, itemName, version);

            return InstallItemVersionResult.success(descriptor);
        } catch (Exception e) {
            log.error("[{}] Failed to register device package install: {}", tenantId, versionId, e);
            return InstallItemVersionResult.error(e.getMessage());
        }
    }

    private static final Map<EntityType, Integer> DELETE_ORDER = Map.of(EntityType.DEVICE, 0, EntityType.CALCULATED_FIELD, 1,
            EntityType.DEVICE_PROFILE, 2, EntityType.DASHBOARD, 3, EntityType.RULE_CHAIN, 4, EntityType.INTEGRATION, 5, EntityType.CONVERTER, 6);

    /**
     * Deletes what a device package created, except the entities another installed device package
     * also uses (e.g. an integration it took over with Overwrite): deleting those would break that package,
     * and the ones the user had before and the package took as they were (use existing). A device profile that devices
     * still use stays too, e.g. with the devices a LoRaWAN integration created: TB doesn't delete it. A kept profile or
     * alarm rule keeps what it refers to.
     * A kept integration loses the metadata entries the package added.
     */
    private void deleteDevicePackageEntities(TenantId tenantId, IotHubInstalledItemId installedItemId,
                                             DeviceInstalledItemDescriptor descriptor, SecurityUser user) {
        List<EntityId> createdEntityIds = descriptor.getCreatedEntityIds();
        if (createdEntityIds == null || createdEntityIds.isEmpty()) {
            return;
        }
        Set<UUID> usedExisting = descriptor.getUsedExistingEntityIdsIncludingLegacy().stream().map(EntityId::getId).collect(Collectors.toSet());
        List<DeviceInstalledItemDescriptor> otherPackages = new ArrayList<>();
        Map<UUID, Set<IotHubInstalledItemId>> usedByOtherPackages = findEntitiesOfOtherDevicePackages(tenantId, installedItemId, otherPackages);
        // An entity goes before what it refers to: a device and an alarm rule before their profile, a profile before its
        // default dashboard and rule chain, an integration before its converters. Within a type, the reverse of the creation order.
        List<EntityId> ordered = new ArrayList<>(createdEntityIds);
        Collections.reverse(ordered);
        ordered.sort(Comparator.comparingInt(id -> DELETE_ORDER.getOrDefault(id.getEntityType(), DELETE_ORDER.size())));
        // The rule chains and dashboards the kept profiles and alarm rules refer to, which come after them in the order
        Set<UUID> referencedByKept = new HashSet<>();
        for (EntityId entityId : ordered) {
            if (usedExisting.contains(entityId.getId())) {
                log.info("[{}] Kept {} {}: the package took it as it was", tenantId, entityId.getEntityType(), entityId.getId());
                removeIntegrationMetadata(tenantId, entityId, descriptor, otherPackages);
                referencesOf(tenantId, entityId).forEach(reference -> referencedByKept.add(reference.getId()));
                continue;
            }
            Set<IotHubInstalledItemId> usedBy = usedByOtherPackages.get(entityId.getId());
            if (usedBy != null) {
                log.info("[{}] Kept {} {}: installed device packages {} use it", tenantId, entityId.getEntityType(), entityId.getId(), usedBy);
                removeIntegrationMetadata(tenantId, entityId, descriptor, otherPackages);
                referencesOf(tenantId, entityId).forEach(reference -> referencedByKept.add(reference.getId()));
                continue;
            }
            if (referencedByKept.contains(entityId.getId())) {
                log.info("[{}] Kept {} {}: a kept entity refers to it", tenantId, entityId.getEntityType(), entityId.getId());
                continue;
            }
            // The package's own devices are deleted by now; the ones left came from elsewhere, e.g. a LoRaWAN integration
            long devices = countProfileDevices(tenantId, entityId, Set.of());
            if (devices > 0) {
                log.info("[{}] Kept device profile {}: devices use it ({})", tenantId, entityId.getId(), devices);
                referencesOf(tenantId, entityId).forEach(reference -> referencedByKept.add(reference.getId()));
                continue;
            }
            try {
                deleteDevicePackageEntity(tenantId, entityId, user);
            } catch (Exception e) {
                // A reference the package doesn't know of, e.g. a profile the user made later with the package's rule chain
                if (ExceptionUtils.indexOfType(e, DataValidationException.class) >= 0) {
                    log.info("[{}] Kept {} {}: {}", tenantId, entityId.getEntityType(), entityId.getId(), ExceptionUtils.getRootCauseMessage(e));
                } else {
                    log.error("[{}] Failed to delete device package entity: {}", tenantId, entityId, e);
                }
            }
        }
    }

    /**
     * Removes from the kept integration's metadata the entries the package added, e.g. the profile name its converter
     * reads, so that a later package of that model gets the default profile again. An entry another installed package
     * also added stays.
     */
    private void removeIntegrationMetadata(TenantId tenantId, EntityId entityId, DeviceInstalledItemDescriptor descriptor,
                                           List<DeviceInstalledItemDescriptor> otherPackages) {
        if (entityId.getEntityType() != EntityType.INTEGRATION) {
            return;
        }
        Set<String> keys = addedMetadataKeys(descriptor, entityId.getId());
        otherPackages.forEach(other -> keys.removeAll(addedMetadataKeys(other, entityId.getId())));
        if (keys.isEmpty()) {
            return;
        }
        try {
            // Only an integration of this tenant: the id comes from the stored descriptor
            if (!(findDevicePackageEntity(tenantId, entityId) instanceof Integration integration) || !(integration.getConfiguration() != null
                    && integration.getConfiguration().get("metadata") instanceof ObjectNode metadata)
                    || keys.stream().noneMatch(metadata::has)) {
                return;
            }
            // A copy: the integration read may be the cache's own instance
            Integration copy = new Integration(integration);
            ((ObjectNode) copy.getConfiguration().get("metadata")).remove(keys);
            integrationService.saveIntegration(copy);
            log.info("[{}] Removed metadata entries {} of the deleted device package from integration {}", tenantId, keys, entityId.getId());
        } catch (Exception e) {
            log.error("[{}] Failed to remove the deleted device package's metadata entries from integration {}", tenantId, entityId.getId(), e);
        }
    }

    /** The metadata entries the package's steps on the integration added, as its install state records them. */
    private static Set<String> addedMetadataKeys(DeviceInstalledItemDescriptor descriptor, UUID integrationId) {
        Set<String> keys = new HashSet<>();
        if (descriptor.getInstallState() != null) {
            descriptor.getInstallState().values().forEach(state -> {
                if (state != null && integrationId.toString().equals(state.path("entityOutput").path("id").asText())
                        && state.get("metadata") instanceof ObjectNode metadata) {
                    metadata.fieldNames().forEachRemaining(keys::add);
                }
            });
        }
        return keys;
    }

    /** The delete dialog shows these before the user confirms, so they must match what {@link #deleteDevicePackageEntities} keeps. */
    @Override
    public InstalledItemKeptEntities findKeptEntities(TenantId tenantId, IotHubInstalledItemId installedItemId) {
        IotHubInstalledItem installedItem = iotHubInstalledItemService.findById(tenantId, installedItemId);
        if (installedItem == null) {
            throw new IllegalArgumentException("Installed item not found");
        }
        List<InstalledItemKeptEntities.KeptEntity> kept = new ArrayList<>();
        List<InstalledItemKeptEntities.KeptEntity> referenced = new ArrayList<>();
        Set<IotHubInstalledItemId> usedByItems = new HashSet<>();
        int usedExistingCount = 0;
        if (installedItem.getDescriptor() instanceof DeviceInstalledItemDescriptor dd && dd.getCreatedEntityIds() != null) {
            Set<UUID> usedExisting = dd.getUsedExistingEntityIdsIncludingLegacy().stream().map(EntityId::getId).collect(Collectors.toSet());
            Map<UUID, Set<IotHubInstalledItemId>> usedByOtherPackages = findEntitiesOfOtherDevicePackages(tenantId, installedItemId, new ArrayList<>());
            // The delete removes these before the profiles, so they don't keep a profile; a kept device does
            Set<UUID> deletedDevices = new HashSet<>();
            dd.getCreatedEntityIds().stream()
                    .filter(id -> id.getEntityType() == EntityType.DEVICE && !usedExisting.contains(id.getId()) && !usedByOtherPackages.containsKey(id.getId()))
                    .forEach(id -> deletedDevices.add(id.getId()));
            Set<UUID> created = new HashSet<>();
            dd.getCreatedEntityIds().forEach(id -> created.add(id.getId()));
            Set<UUID> keptIds = new HashSet<>();
            for (EntityId entityId : dd.getCreatedEntityIds()) {
                Set<IotHubInstalledItemId> usedBy = usedByOtherPackages.get(entityId.getId());
                boolean taken = usedExisting.contains(entityId.getId());
                if (usedBy != null || taken) {
                    kept.add(keptEntity(tenantId, entityId));
                    keptIds.add(entityId.getId());
                }
                if (usedBy != null) {
                    usedByItems.addAll(usedBy);
                }
                if (taken) {
                    usedExistingCount++;
                }
            }
            for (EntityId entityId : dd.getCreatedEntityIds()) {
                if (!keptIds.contains(entityId.getId()) && countProfileDevices(tenantId, entityId, deletedDevices) > 0) {
                    referenced.add(keptEntity(tenantId, entityId));
                    keptIds.add(entityId.getId());
                }
            }
            // A kept profile or alarm rule, for whatever reason, keeps what it refers to
            for (EntityId entityId : dd.getCreatedEntityIds()) {
                if (!keptIds.contains(entityId.getId())) {
                    continue;
                }
                for (EntityId reference : referencesOf(tenantId, entityId)) {
                    if (created.contains(reference.getId()) && keptIds.add(reference.getId())) {
                        referenced.add(keptEntity(tenantId, reference));
                    }
                }
            }
        }
        return new InstalledItemKeptEntities(kept, usedByItems.size(), usedExistingCount, referenced);
    }

    private InstalledItemKeptEntities.KeptEntity keptEntity(TenantId tenantId, EntityId entityId) {
        String name = findDevicePackageEntity(tenantId, entityId) != null
                ? entityService.fetchEntityName(tenantId, entityId).orElse(null) : null;
        return new InstalledItemKeptEntities.KeptEntity(entityId, name);
    }

    /**
     * The default rule chains and dashboard of a device profile, which TB doesn't delete while it refers to them, or the
     * dashboards of an alarm rule, which TB would delete and leave the rule with their ids; none for another entity.
     */
    private List<EntityId> referencesOf(TenantId tenantId, EntityId entityId) {
        Stream<EntityId> references = Stream.empty();
        if (entityId.getEntityType() == EntityType.DEVICE_PROFILE) {
            DeviceProfile profile = deviceProfileService.findDeviceProfileById(tenantId, new DeviceProfileId(entityId.getId()));
            if (profile != null) {
                references = Stream.of(profile.getDefaultRuleChainId(), profile.getDefaultEdgeRuleChainId(), profile.getDefaultDashboardId());
            }
        } else if (entityId.getEntityType() == EntityType.CALCULATED_FIELD) {
            CalculatedField rule = calculatedFieldService.findById(tenantId, new CalculatedFieldId(entityId.getId()));
            if (rule != null && rule.getConfiguration() instanceof AlarmCalculatedFieldConfiguration configuration) {
                references = configuration.getAllRules().map(severityRule -> severityRule.getValue().getDashboardId());
            }
        }
        return references.filter(Objects::nonNull).toList();
    }

    /**
     * How many devices use the device profile {@code entityId}, apart from {@code excludedDevices}; 0 for another entity.
     * TB doesn't delete a profile that devices use.
     */
    private long countProfileDevices(TenantId tenantId, EntityId entityId, Set<UUID> excludedDevices) {
        if (entityId.getEntityType() != EntityType.DEVICE_PROFILE) {
            return 0;
        }
        DeviceProfileId profileId = new DeviceProfileId(entityId.getId());
        long count = deviceService.findDeviceIdsByTenantIdAndDeviceProfileId(tenantId, profileId, new PageLink(1)).getTotalElements();
        for (UUID deviceId : excludedDevices) {
            if (isProfileDevice(tenantId, new DeviceId(deviceId), profileId)) {
                count--;
            }
        }
        return Math.max(count, 0);
    }

    /**
     * The other installed device packages' entities, by id; the packages' descriptors go to {@code otherPackages}. An alarm
     * rule counts only for a package whose installed version has it: one that dropped it would keep it raising alarms.
     */
    private Map<UUID, Set<IotHubInstalledItemId>> findEntitiesOfOtherDevicePackages(TenantId tenantId, IotHubInstalledItemId installedItemId,
                                                                                    List<DeviceInstalledItemDescriptor> otherPackages) {
        Map<UUID, Set<IotHubInstalledItemId>> usedBy = new HashMap<>();
        PageLink pageLink = new PageLink(100);
        PageData<IotHubInstalledItem> page;
        do {
            page = iotHubInstalledItemService.findByTenantId(tenantId, List.of("DEVICE"), null, pageLink);
            for (IotHubInstalledItem item : page.getData()) {
                if (item.getId().equals(installedItemId) || !(item.getDescriptor() instanceof DeviceInstalledItemDescriptor dd)) {
                    continue;
                }
                otherPackages.add(dd);
                if (dd.getCreatedEntityIds() != null) {
                    dd.getCreatedEntityIds().stream()
                            .filter(id -> id.getEntityType() != EntityType.CALCULATED_FIELD || DevicePackageEntities.hasStepOf(dd, id.getId()))
                            .forEach(id -> usedBy.computeIfAbsent(id.getId(), k -> new HashSet<>()).add(item.getId()));
                }
            }
            pageLink = pageLink.nextPageLink();
        } while (page.hasNext());
        return usedBy;
    }

    private void validateDevicePackageEntities(TenantId tenantId, DeviceInstalledItemDescriptor descriptor) {
        if (descriptor == null) {
            throw new IllegalArgumentException("Device package descriptor is required");
        }
        List<EntityId> entityIds = new ArrayList<>();
        if (descriptor.getCreatedEntityIds() != null) {
            entityIds.addAll(descriptor.getCreatedEntityIds());
        }
        if (descriptor.getDashboardId() != null) {
            entityIds.add(descriptor.getDashboardId());
        }
        if (descriptor.getUsedExistingEntityIds() != null) {
            entityIds.addAll(descriptor.getUsedExistingEntityIds());
        }
        for (EntityId entityId : entityIds) {
            if (entityId == null || findDevicePackageEntity(tenantId, entityId) == null) {
                throw new IllegalArgumentException("Device package entity not found: " + entityId);
            }
        }
    }

    private HasTenantId findDevicePackageEntity(TenantId tenantId, EntityId entityId) {
        HasTenantId entity = switch (entityId.getEntityType()) {
            case DEVICE -> deviceService.findDeviceById(tenantId, new DeviceId(entityId.getId()));
            case DEVICE_PROFILE -> deviceProfileService.findDeviceProfileById(tenantId, new DeviceProfileId(entityId.getId()));
            case DASHBOARD -> dashboardService.findDashboardById(tenantId, new DashboardId(entityId.getId()));
            case RULE_CHAIN -> ruleChainService.findRuleChainById(tenantId, new RuleChainId(entityId.getId()));
            case INTEGRATION -> integrationService.findIntegrationById(tenantId, new IntegrationId(entityId.getId()));
            case CONVERTER -> converterService.findConverterById(tenantId, new ConverterId(entityId.getId()));
            case CALCULATED_FIELD -> calculatedFieldService.findById(tenantId, new CalculatedFieldId(entityId.getId()));
            default -> null;
        };
        return entity != null && tenantId.equals(entity.getTenantId()) ? entity : null;
    }

    private void deleteDevicePackageEntity(TenantId tenantId, EntityId entityId, SecurityUser user) throws ThingsboardException {
        HasTenantId entity = findDevicePackageEntity(tenantId, entityId);
        if (entity instanceof Device device) {
            tbDeviceService.delete(device, user);
        } else if (entity instanceof DeviceProfile profile) {
            tbDeviceProfileService.delete(profile, user);
        } else if (entity instanceof Dashboard dashboard) {
            tbDashboardService.delete(dashboard, user);
        } else if (entity instanceof RuleChain ruleChain) {
            tbRuleChainService.delete(ruleChain, user);
        } else if (entity instanceof Integration integration) {
            integrationService.deleteIntegration(tenantId, integration.getId());
        } else if (entity instanceof Converter converter) {
            tbConverterService.delete(converter, user);
        } else if (entity instanceof CalculatedField alarmRule) {
            tbCalculatedFieldService.delete(alarmRule, user);
            clearAlarmsOfDeletedRule(tenantId, alarmRule, user);
        } else {
            log.warn("[{}] Skipped device package entity {}: not found", tenantId, entityId);
        }
    }

    /**
     * Clears the active alarms the deleted rule left on the devices of its profile that stay, e.g. the ones a LoRaWAN
     * integration created: with the rule gone, no later value clears them. A device that has a rule of that name of its
     * own keeps its alarm, which that rule raises and clears too.
     */
    @Override
    public void clearAlarmsOfDeletedRule(TenantId tenantId, CalculatedField alarmRule, SecurityUser user) {
        try {
            if (countProfileDevices(tenantId, alarmRule.getEntityId(), Set.of()) == 0) {
                return;
            }
            // Collected first: clearing an alarm moves the next ones to an earlier page
            List<AlarmInfo> alarms = new ArrayList<>();
            TimePageLink pageLink = new TimePageLink(100);
            PageData<AlarmInfo> page;
            do {
                page = alarmService.findAlarmsV2(tenantId, AlarmQueryV2.builder()
                        .typeList(List.of(alarmRule.getName()))
                        .statusList(List.of(AlarmSearchStatus.ACTIVE))
                        .pageLink(pageLink)
                        .build());
                page.getData().stream()
                        .filter(alarm -> isProfileDevice(tenantId, alarm.getOriginator(), alarmRule.getEntityId()))
                        .filter(alarm -> calculatedFieldService.findByEntityIdAndTypeAndName(alarm.getOriginator(), CalculatedFieldType.ALARM, alarmRule.getName()) == null)
                        .forEach(alarms::add);
                pageLink = pageLink.nextPageLink();
            } while (page.hasNext());
            for (AlarmInfo alarm : alarms) {
                try {
                    tbAlarmService.clear(alarm, user);
                } catch (Exception e) {
                    log.warn("[{}] Failed to clear alarm {} of the deleted alarm rule {}", tenantId, alarm.getId(), alarmRule.getId(), e);
                }
            }
        } catch (Exception e) {
            // The rule is deleted by now: its alarms must not stop the delete or update of the package
            log.warn("[{}] Failed to clear the alarms of the deleted alarm rule {}", tenantId, alarmRule.getId(), e);
        }
    }

    private boolean isProfileDevice(TenantId tenantId, EntityId entityId, EntityId profileId) {
        if (entityId.getEntityType() != EntityType.DEVICE) {
            return false;
        }
        Device device = deviceService.findDeviceById(tenantId, new DeviceId(entityId.getId()));
        return device != null && profileId.equals(device.getDeviceProfileId());
    }

    @Override
    public void deleteInstalledItem(SecurityUser user, IotHubInstalledItemId installedItemId) {
        TenantId tenantId = user.getTenantId();
        IotHubInstalledItem installedItem = iotHubInstalledItemService.findById(tenantId, installedItemId);
        if (installedItem == null) {
            throw new IllegalArgumentException("Installed item not found");
        }

        deleteEntityForDescriptor(user, tenantId, installedItem.getDescriptor(), installedItemId);

        iotHubInstalledItemService.deleteById(tenantId, installedItemId);
        log.info("[{}] Deleted installed IoT Hub item: {}", tenantId, installedItem.getItemName());
    }

    /**
     * Per-type dispatcher that removes the local entities a marketplace install created. Shared by
     * {@link #deleteInstalledItem} and by the tracking-row compensation path in
     * {@link #doInstallVersion} so a failed tracking save does not leave the entity orphaned.
     */
    private void deleteEntityForDescriptor(SecurityUser user, TenantId tenantId,
                                           IotHubInstalledItemDescriptor descriptor,
                                           IotHubInstalledItemId installedItemId) {
        if (descriptor instanceof WidgetInstalledItemDescriptor wd) {
            WidgetTypeDetails widgetType = widgetTypeService.findWidgetTypeDetailsById(tenantId, wd.getWidgetTypeId());
            if (widgetType != null) {
                tbWidgetTypeService.delete(widgetType, user);
            }
        } else if (descriptor instanceof CalculatedFieldInstalledItemDescriptor cd) {
            CalculatedField calculatedField = calculatedFieldService.findById(tenantId, cd.getCalculatedFieldId());
            if (calculatedField != null) {
                tbCalculatedFieldService.delete(calculatedField, user);
            }
        } else if (descriptor instanceof AlarmRuleInstalledItemDescriptor ad) {
            CalculatedField alarmRule = calculatedFieldService.findById(tenantId, ad.getCalculatedFieldId());
            if (alarmRule != null) {
                tbCalculatedFieldService.delete(alarmRule, user);
            }
        } else if (descriptor instanceof RuleChainInstalledItemDescriptor rd) {
            if (rd.getRuleChainId() != null) {
                RuleChain ruleChain = ruleChainService.findRuleChainById(tenantId, rd.getRuleChainId());
                if (ruleChain != null) {
                    tbRuleChainService.delete(ruleChain, user);
                }
            }
        } else if (descriptor instanceof DeviceInstalledItemDescriptor dd) {
            deleteDevicePackageEntities(tenantId, installedItemId, dd, user);
        } else if (descriptor instanceof SolutionTemplateInstalledItemDescriptor st) {
            try {
                solutionService.deleteSolution(tenantId, st, user);
            } catch (ThingsboardException e) {
                log.error("[{}] Failed to delete solution for installed item {}", tenantId, installedItemId, e);
            }
        }
    }

    @Override
    public InstallPlan resolveInstallPlan(SecurityUser user, String versionId) {
        TenantId tenantId = user.getTenantId();
        log.debug("[{}] Resolving install plan for version: {}", tenantId, versionId);

        JsonNode rootVersion = iotHubRestClient.getVersionInfo(versionId);
        if (rootVersion == null) {
            throw new IllegalArgumentException("Marketplace version not found: " + versionId);
        }

        // Null-safe: a malformed payload without an itemId must surface the friendly
        // IllegalArgumentException thrown by addPlanEntry(root) below, not an NPE here.
        String rootItemId = optText(rootVersion, FIELD_ITEM_ID);
        JsonNode related = rootVersion.get(FIELD_RELATED_ITEMS);

        // The plan only ever touches the root and its (one-level-deep) related items, so we ask the
        // DB whether just those item ids are already installed instead of loading every installed id
        // for the tenant — a tenant may have thousands installed while a plan checks a handful.
        Set<UUID> candidateItemIds = new HashSet<>();
        addCandidateItemId(candidateItemIds, rootItemId);
        if (related != null && related.isArray()) {
            for (JsonNode relatedNode : related) {
                addCandidateItemId(candidateItemIds, relatedNode.asText());
            }
        }
        Set<UUID> alreadyInstalledItemIds = candidateItemIds.isEmpty()
                ? Set.of()
                : new HashSet<>(iotHubInstalledItemService.findInstalledItemIdsByTenantIdAndItemIdIn(tenantId, candidateItemIds));

        // LinkedHashMap preserves insertion order; we add the related items (deps) before the
        // root so a single forward iteration yields the correct install sequence (deps first,
        // root last). Related items are leaf dependencies — IoT Hub items are only ever one
        // level deep, so there is no need to walk a related item's own related items.
        LinkedHashMap<String, InstallPlanEntry> entries = new LinkedHashMap<>();

        if (related != null && related.isArray()) {
            for (JsonNode relatedNode : related) {
                String relatedItemId = relatedNode.asText();
                if (relatedItemId == null || relatedItemId.isEmpty()
                        || relatedItemId.equals(rootItemId) || entries.containsKey(relatedItemId)) {
                    continue;
                }
                JsonNode relatedVersion;
                try {
                    relatedVersion = iotHubRestClient.getPublishedVersionByItemId(relatedItemId);
                } catch (Exception e) {
                    log.warn("Failed to fetch related item {}: {}", relatedItemId, e.getMessage());
                    entries.put(relatedItemId, missingEntry(relatedItemId, e.getMessage()));
                    continue;
                }
                if (relatedVersion == null) {
                    log.warn("Related IoT Hub item {} is missing or unpublished — recording in plan", relatedItemId);
                    entries.put(relatedItemId, missingEntry(relatedItemId, "Item not found or not published"));
                    continue;
                }
                addPlanEntry(relatedVersion, alreadyInstalledItemIds, entries, false);
            }
        }

        addPlanEntry(rootVersion, alreadyInstalledItemIds, entries, true);

        return new InstallPlan(versionId, new ArrayList<>(entries.values()));
    }

    /**
     * Build an {@link InstallPlanEntry} for a single marketplace version and append it to the
     * plan. No traversal of {@code relatedItems} happens here — related items are resolved one
     * level deep by {@link #resolveInstallPlan}.
     */
    private void addPlanEntry(JsonNode versionInfo,
                              Set<UUID> alreadyInstalledItemIds,
                              LinkedHashMap<String, InstallPlanEntry> entries,
                              boolean root) {
        String itemId = optText(versionInfo, FIELD_ITEM_ID);
        String versionId = optText(versionInfo, FIELD_ID);
        if (itemId == null || versionId == null) {
            // The marketplace payload is missing its identifiers. The root must have them to be
            // installable; a related item without them is recorded as missing so the rest of the
            // plan can still proceed.
            if (root) {
                throw new IllegalArgumentException("Marketplace version is missing required '"
                        + FIELD_ITEM_ID + "'/'" + FIELD_ID + "' fields");
            }
            String key = itemId != null ? itemId : versionId;
            log.warn("Related IoT Hub item is missing required identifiers — recording in plan: {}", versionInfo);
            entries.putIfAbsent(key != null ? key : versionInfo.toString(),
                    missingEntry(itemId, "Item descriptor is incomplete"));
            return;
        }
        if (entries.containsKey(itemId)) {
            return;
        }

        InstallPlanEntry entry = new InstallPlanEntry();
        entry.setItemId(itemId);
        entry.setVersionId(versionId);
        entry.setName(optText(versionInfo, FIELD_NAME));
        entry.setType(optText(versionInfo, FIELD_TYPE));
        entry.setVersion(optText(versionInfo, FIELD_VERSION));
        entry.setRoot(root);
        entry.setStatus(isAlreadyInstalled(entry, alreadyInstalledItemIds)
                ? InstallPlanEntry.Status.ALREADY_INSTALLED
                : InstallPlanEntry.Status.WILL_INSTALL);
        entries.put(itemId, entry);
    }

    private static InstallPlanEntry missingEntry(String itemId, String errorMessage) {
        InstallPlanEntry entry = new InstallPlanEntry();
        entry.setItemId(itemId);
        entry.setStatus(InstallPlanEntry.Status.MISSING);
        entry.setErrorMessage(errorMessage);
        return entry;
    }

    private static String optText(JsonNode node, String field) {
        return node != null && node.hasNonNull(field) ? node.get(field).asText() : null;
    }

    @Override
    public InstallPlanResult installPlan(SecurityUser user, InstallPlan plan, JsonNode data, HttpServletRequest request) {
        TenantId tenantId = user.getTenantId();
        if (plan == null || plan.getEntries() == null || plan.getEntries().isEmpty()) {
            return new InstallPlanResult(false, false, "Install plan is empty", null, new ArrayList<>(), new ArrayList<>());
        }

        // The plan is resolved by a separate request, so by the time it is submitted an item may
        // already have been installed (stale or replayed plan). Re-check the current state for only
        // the items this plan would install, so we never install the same item twice.
        Set<UUID> candidateItemIds = new HashSet<>();
        for (InstallPlanEntry entry : plan.getEntries()) {
            if (entry.getStatus() == InstallPlanEntry.Status.WILL_INSTALL) {
                addCandidateItemId(candidateItemIds, entry.getItemId());
            }
        }
        // Mutable on purpose: as the cascade installs each item we add its id below, so a later
        // duplicate entry for the same item in this plan is recognised as installed and skipped
        // instead of installed twice. A client-supplied plan is not de-duplicated the way a freshly
        // resolved one is, so the loop has to guard against duplicates itself.
        Set<UUID> alreadyInstalledItemIds = new HashSet<>();
        if (!candidateItemIds.isEmpty()) {
            alreadyInstalledItemIds.addAll(iotHubInstalledItemService.findInstalledItemIdsByTenantIdAndItemIdIn(tenantId, candidateItemIds));
        }

        InstallPlanResult result = new InstallPlanResult();
        List<InstallPlanEntry> resultEntries = new ArrayList<>();
        List<String> missingItemIds = new ArrayList<>();
        List<IotHubInstalledItemId> rollbackIds = new ArrayList<>();
        IotHubInstalledItemDescriptor rootDescriptor = null;

        for (InstallPlanEntry entry : plan.getEntries()) {
            InstallPlanEntry resultEntry = cloneEntry(entry);
            switch (entry.getStatus()) {
                case MISSING -> {
                    missingItemIds.add(entry.getItemId());
                    resultEntries.add(resultEntry);
                }
                case ALREADY_INSTALLED -> resultEntries.add(resultEntry);
                case WILL_INSTALL -> {
                    if (isAlreadyInstalled(entry, alreadyInstalledItemIds)) {
                        // Installed since the plan was resolved — skip rather than create a duplicate.
                        resultEntry.setStatus(InstallPlanEntry.Status.ALREADY_INSTALLED);
                        resultEntries.add(resultEntry);
                        break;
                    }
                    try {
                        // Only the root entry receives the user's install data (target profile entityId);
                        // transitive deps install with defaults.
                        JsonNode entryData = entry.isRoot() ? data : null;
                        IotHubInstalledItem installed = doInstallVersion(user, entry.getVersionId(), entryData, request);
                        rollbackIds.add(installed.getId());
                        // Record it as installed so a duplicate entry for the same item later in this
                        // plan is skipped rather than installed a second time.
                        addCandidateItemId(alreadyInstalledItemIds, entry.getItemId());
                        if (entry.isRoot()) {
                            rootDescriptor = installed.getDescriptor();
                        }
                        resultEntries.add(resultEntry);
                    } catch (Exception e) {
                        log.error("[{}] Cascade install failed at entry {} ({}): {}", tenantId,
                                entry.getName(), entry.getVersionId(), e.getMessage(), e);
                        boolean rolledBack = rollbackInstalledItems(user, rollbackIds);
                        if (e instanceof EntitiesLimitExceededException el) {
                            throw el;
                        } else if (e instanceof SubscriptionException se) {
                            throw se;
                        }
                        String failureMessage = ExceptionUtil.getMessage(e);
                        resultEntry.setErrorMessage(failureMessage);
                        resultEntries.add(resultEntry);
                        result.setSuccess(false);
                        result.setRolledBack(rolledBack);
                        result.setErrorMessage(failureMessage);
                        result.setEntries(resultEntries);
                        result.setMissingItemIds(missingItemIds);
                        return result;
                    }
                }
            }
        }

        result.setSuccess(true);
        result.setRolledBack(false);
        result.setRootDescriptor(rootDescriptor);
        result.setEntries(resultEntries);
        result.setMissingItemIds(missingItemIds);
        return result;
    }

    /**
     * Deletes the supplied installed items in reverse install order. Returns {@code true} only if
     * every deletion succeeded — a {@code false} result means some entities were left behind and
     * the rollback is partial.
     */
    private boolean rollbackInstalledItems(SecurityUser user, List<IotHubInstalledItemId> installedIds) {
        boolean fullyRolledBack = true;
        for (int i = installedIds.size() - 1; i >= 0; i--) {
            IotHubInstalledItemId id = installedIds.get(i);
            try {
                deleteInstalledItem(user, id);
            } catch (Exception e) {
                fullyRolledBack = false;
                log.error("[{}] Failed to roll back installed item {}: {}", user.getTenantId(), id, e.getMessage(), e);
            }
        }
        return fullyRolledBack;
    }

    private static void addCandidateItemId(Set<UUID> candidates, String itemId) {
        if (itemId == null || itemId.isEmpty()) {
            return;
        }
        try {
            candidates.add(UUID.fromString(itemId));
        } catch (IllegalArgumentException ignored) {
            // A non-UUID item id can never match an installed record — leave it out of the lookup.
        }
    }

    private static boolean isAlreadyInstalled(InstallPlanEntry entry, Set<UUID> alreadyInstalledItemIds) {
        if (entry == null || entry.getItemId() == null) {
            return false;
        }
        if (entry.isRoot() && (!"WIDGET".equals(entry.getType()) && !"SOLUTION_TEMPLATE".equals(entry.getType()))) {
            return false;
        }
        try {
            return alreadyInstalledItemIds.contains(UUID.fromString(entry.getItemId()));
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    private static InstallPlanEntry cloneEntry(InstallPlanEntry src) {
        return new InstallPlanEntry(src.getItemId(), src.getVersionId(), src.getName(), src.getType(),
                src.getVersion(), src.getStatus(), src.isRoot(), src.getErrorMessage());
    }

    private static Exception parseFailure(String action, String itemTypeName, Exception cause) {
        return parseFailure(action, itemTypeName, SECTION_PACKAGE_DATA, cause);
    }

    private static Exception parseFailure(String action, String itemTypeName, String section, Exception cause) {
        return new Exception("Unable to " + action + " this " + itemTypeName + " — the " + section + " could not be parsed. " +
                "The package may be corrupted or in an unexpected format; please contact the creator to have it re-published.", cause);
    }
}
