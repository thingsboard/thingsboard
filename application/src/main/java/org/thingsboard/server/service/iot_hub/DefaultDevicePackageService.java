// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.iot_hub;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import com.google.gson.JsonParser;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.exception.ExceptionUtils;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClientException;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.rule.engine.api.AttributesSaveRequest;
import org.thingsboard.server.common.adaptor.JsonConverter;
import org.thingsboard.server.common.data.AttributeScope;
import org.thingsboard.server.common.data.Customer;
import org.thingsboard.server.common.data.Dashboard;
import org.thingsboard.server.common.data.Device;
import org.thingsboard.server.common.data.DeviceProfile;
import org.thingsboard.server.common.data.EntityType;
import org.thingsboard.server.common.data.GroupEntity;
import org.thingsboard.server.common.data.HasCustomerId;
import org.thingsboard.server.common.data.HasName;
import org.thingsboard.server.common.data.HasTenantId;
import org.thingsboard.server.common.data.HasVersion;
import org.thingsboard.server.common.data.audit.ActionType;
import org.thingsboard.server.common.data.cf.CalculatedField;
import org.thingsboard.server.common.data.cf.CalculatedFieldType;
import org.thingsboard.server.common.data.converter.Converter;
import org.thingsboard.server.common.data.converter.ConverterType;
import org.thingsboard.server.common.data.exception.EntityVersionMismatchException;
import org.thingsboard.server.common.data.exception.ThingsboardErrorCode;
import org.thingsboard.server.common.data.exception.ThingsboardException;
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
import org.thingsboard.server.common.data.group.EntityGroup;
import org.thingsboard.server.common.data.integration.Integration;
import org.thingsboard.server.common.data.iot_hub.DeviceInstalledItemDescriptor;
import org.thingsboard.server.common.data.iot_hub.IotHubInstalledItem;
import org.thingsboard.server.common.data.kv.AttributeKvEntry;
import org.thingsboard.server.common.data.page.PageData;
import org.thingsboard.server.common.data.page.PageLink;
import org.thingsboard.server.common.data.rule.RuleChain;
import org.thingsboard.server.common.data.rule.RuleChainMetaData;
import org.thingsboard.server.common.data.security.DeviceCredentials;
import org.thingsboard.server.common.data.security.DeviceCredentialsType;
import org.thingsboard.server.common.data.subscription.SubscriptionException;
import org.thingsboard.server.dao.attributes.AttributesService;
import org.thingsboard.server.dao.cf.CalculatedFieldService;
import org.thingsboard.server.dao.converter.ConverterService;
import org.thingsboard.server.dao.dashboard.DashboardService;
import org.thingsboard.server.dao.device.DeviceCredentialsService;
import org.thingsboard.server.dao.device.DeviceProfileService;
import org.thingsboard.server.dao.device.DeviceService;
import org.thingsboard.server.dao.entity.EntityService;
import org.thingsboard.server.dao.integration.IntegrationService;
import org.thingsboard.server.dao.iot_hub.IotHubInstalledItemService;
import org.thingsboard.server.dao.rule.RuleChainService;
import org.thingsboard.server.dao.subscription.PlatformFeature;
import org.thingsboard.server.dao.subscription.SubscriptionService;
import org.thingsboard.server.exception.DataValidationException;
import org.thingsboard.server.exception.EntitiesLimitExceededException;
import org.thingsboard.server.exception.ThingsboardEntitiesLimitExceededResponse;
import org.thingsboard.server.exception.ThingsboardErrorResponse;
import org.thingsboard.server.queue.util.TbCoreComponent;
import org.thingsboard.server.service.entitiy.AbstractTbEntityService;
import org.thingsboard.server.service.entitiy.integration.TbIntegrationService;
import org.thingsboard.server.service.install.ProjectInfo;
import org.thingsboard.server.service.rule.TbRuleChainService;
import org.thingsboard.server.service.security.model.SecurityUser;
import org.thingsboard.server.service.telemetry.TelemetrySubscriptionService;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Installs a device package, or updates an installed one, in one transaction. The install wizard resolves the
 * templates of the version and sends the entity of each step; this service checks the plan, saves every entity
 * and the installed item together, and rolls all of it back on a failure. The side effects of the saves (actors,
 * integration restart, edge, caches) run after commit, so a rollback leaves no trace; the audit log, version control
 * and the attributes, which aren't transactional, are written after commit too.
 */
@Service
@TbCoreComponent
@Slf4j
@RequiredArgsConstructor
public class DefaultDevicePackageService extends AbstractTbEntityService implements DevicePackageService {

    // Step type of the package -> the alias its templates refer to it by, e.g. ${deviceProfile.id}
    private static final Map<String, String> STEP_ALIASES = Map.of(
            "DEVICE_PROFILE", "deviceProfile",
            "DEVICE", "device",
            "GATEWAY", "gateway",
            "DASHBOARD", "dashboard",
            "RULE_CHAIN", "ruleChain",
            "UPLINK_CONVERTER", "uplinkConverter",
            "DOWNLINK_CONVERTER", "downlinkConverter",
            "INTEGRATION", "integration",
            "ALARM_RULE", "alarmRule");
    private static final Pattern ENTITY_PLACEHOLDER = Pattern.compile("\\$\\{([A-Za-z]+)\\.([A-Za-z]+)}");
    private static final String UNEXPECTED_ERROR = "Failed to save the device package";

    private final IotHubInstalledItemService installedItemService;
    private final IotHubRestClient iotHubRestClient;
    private final IotHubService iotHubService;
    private final DevicePackageEntities packageEntities;
    private final DeviceProfileService deviceProfileService;
    private final DeviceService deviceService;
    private final DeviceCredentialsService deviceCredentialsService;
    private final DashboardService dashboardService;
    private final RuleChainService ruleChainService;
    private final TbRuleChainService tbRuleChainService;
    private final ConverterService converterService;
    private final IntegrationService integrationService;
    private final CalculatedFieldService calculatedFieldService;
    private final TbIntegrationService tbIntegrationService;
    private final SubscriptionService subscriptionService;
    private final AttributesService attributesService;
    private final TelemetrySubscriptionService telemetryService;
    private final TransactionTemplate transactionTemplate;
    private final ProjectInfo projectInfo;

    @Override
    public List<DevicePackageEntityState> check(SecurityUser user, IotHubInstalledItemId installedItemId) {
        TenantId tenantId = user.getTenantId();
        DeviceInstalledItemDescriptor descriptor = findDevicePackage(tenantId, installedItemId).descriptor();
        Set<UUID> sharedIds = new HashSet<>();
        iotHubService.findKeptEntities(tenantId, installedItemId).getEntities().forEach(e -> sharedIds.add(e.getEntityId().getId()));
        Map<UUID, EntityId> createdIds = createdIds(descriptor);
        List<IotHubInstalledItem> packages = devicePackages(tenantId);
        Map<UUID, Set<String>> recordedChecksums = recordedChecksums(packages);

        List<DevicePackageEntityState> states = new ArrayList<>();
        if (descriptor.getInstallState() == null) {
            return states;
        }
        descriptor.getInstallState().forEach((stepName, state) -> {
            EntityId entityId = DevicePackageEntities.entityIdOf(state, createdIds);
            if (entityId == null || !DevicePackageEntities.CHECKSUM_TYPES.contains(entityId.getEntityType())) {
                return;
            }
            DevicePackageEntities.Snapshot snapshot = packageEntities.load(tenantId, entityId);
            JsonNode storedChecksum = state.get("checksum");
            // Changed by someone else only when no installed package recorded the current checksum: an update of another
            // package that shares the entity, e.g. a converter, records it only in its own row
            Boolean modified = snapshot == null || storedChecksum == null || !storedChecksum.isTextual() ? null :
                    !storedChecksum.asText().equals(snapshot.checksum())
                            && !recordedChecksums.getOrDefault(entityId.getId(), Set.of()).contains(snapshot.checksum());
            states.add(new DevicePackageEntityState(stepName, entityId, snapshot != null,
                    snapshot != null ? snapshot.version() : null, modified, sharedIds.contains(entityId.getId()), null));
        });
        addAlarmRules(tenantId, descriptor, otherPackages(packages, installedItemId), recordedChecksums, sharedIds, states);
        return states;
    }

    /**
     * Says of each alarm rule of a device package whether an update that drops it may delete it. A rule without a state
     * so far gets one: the package uses another one's, or an earlier update dropped it while another package had it.
     */
    private void addAlarmRules(TenantId tenantId, DeviceInstalledItemDescriptor descriptor, List<DeviceInstalledItemDescriptor> otherPackages,
                               Map<UUID, Set<String>> recordedChecksums, Set<UUID> sharedIds, List<DevicePackageEntityState> states) {
        for (EntityId id : createdIds(descriptor).values()) {
            if (id.getEntityType() != EntityType.CALCULATED_FIELD || !isPackageRule(id.getId(), descriptor, otherPackages)) {
                continue;
            }
            DevicePackageEntityState state = states.stream().filter(s -> id.equals(s.getEntityId())).findFirst().orElse(null);
            if (state == null) {
                DevicePackageEntities.Snapshot snapshot = packageEntities.load(tenantId, id);
                if (snapshot == null) {
                    continue;
                }
                String stepName = descriptor.getInstallState().entrySet().stream()
                        .filter(e -> isStateOf(e.getValue(), id.getId())).map(Map.Entry::getKey).findFirst().orElse(null);
                Set<String> checksums = recordedChecksums.get(id.getId());
                state = new DevicePackageEntityState(stepName, id, true, snapshot.version(),
                        checksums != null ? !checksums.contains(snapshot.checksum()) : null, sharedIds.contains(id.getId()), null);
                states.add(state);
            }
            state.setRemovable(!isUsedByStep(id.getId(), otherPackages));
        }
    }

    /** True for an alarm rule an installed package created; false for one the user had before. */
    private static boolean isPackageRule(UUID id, DeviceInstalledItemDescriptor descriptor, List<DeviceInstalledItemDescriptor> otherPackages) {
        return ownedIds(descriptor).contains(id) || otherPackages.stream().anyMatch(other -> ownedIds(other).contains(id));
    }

    /**
     * True when the installed version of another package has a step for the entity. One that only tracks it, as its
     * version dropped it, doesn't count: otherwise two packages that share a rule would each keep it for the other.
     */
    private static boolean isUsedByStep(UUID id, List<DeviceInstalledItemDescriptor> otherPackages) {
        return otherPackages.stream().anyMatch(other -> other.getInstallState() != null
                && other.getInstallState().values().stream().anyMatch(state -> isStateOf(state, id)));
    }

    private static boolean isStateOf(JsonNode state, UUID id) {
        return state != null && id.toString().equals(state.path("entityOutput").path("id").asText());
    }

    @Override
    public DevicePackageResult install(SecurityUser user, DevicePackageRequest request) {
        TenantId tenantId = user.getTenantId();
        log.info("[{}] Installing device package version {}", tenantId, request.getVersionId());
        DevicePackageResult result = apply(user, "install of version " + request.getVersionId(), () -> {
            if (request.getVersionId() == null || request.getFromVersionId() != null || toUuid(request.getVersionId()) == null) {
                throw new IllegalArgumentException("Invalid install request");
            }
            Placement placement = placement(tenantId, request);
            JsonNode versionInfo = iotHubRestClient.getVersionInfo(request.getVersionId());
            if (versionInfo == null) {
                throw new IllegalArgumentException("Failed to get version info from IoT Hub");
            }
            // The package owns nothing yet, so overwriting an entity the tenant has needs a confirmation
            DeviceInstalledItemDescriptor previous = new DeviceInstalledItemDescriptor();
            validateInstallSteps(request);
            validate(tenantId, previous, request);
            return transactionTemplate.execute(status -> {
                Applied applied = applySteps(tenantId, previous, request, null, placement);
                IotHubInstalledItem installedItem = new IotHubInstalledItem();
                installedItem.setTenantId(tenantId);
                installedItem.setItemId(UUID.fromString(versionInfo.get("itemId").asText()));
                installedItem.setItemVersionId(UUID.fromString(request.getVersionId()));
                installedItem.setItemName(versionInfo.get("name").asText());
                installedItem.setItemType("DEVICE");
                installedItem.setVersion(versionInfo.get("version").asText());
                installedItem.setDescriptor(applied.descriptor());
                installedItemService.save(tenantId, installedItem);
                return applied;
            });
        });
        if (result.isSuccess()) {
            reportInstall(user, request.getVersionId());
            log.info("[{}] Installed device package version {}", tenantId, request.getVersionId());
        }
        return result;
    }

    @Override
    public DevicePackageResult update(SecurityUser user, IotHubInstalledItemId installedItemId, DevicePackageRequest request) {
        TenantId tenantId = user.getTenantId();
        log.info("[{}] Updating device package {} to version {}", tenantId, installedItemId, request.getVersionId());
        DevicePackageResult result = apply(user, "update of " + installedItemId, () -> {
            DevicePackage devicePackage = findDevicePackage(tenantId, installedItemId);
            JsonNode versionInfo = iotHubRestClient.getVersionInfo(request.getVersionId());
            if (versionInfo == null || !devicePackage.installedItem().getItemId().toString().equals(versionInfo.path("itemId").asText())) {
                throw new IllegalArgumentException("The version belongs to another item");
            }
            validate(tenantId, devicePackage.descriptor(), request);
            return transactionTemplate.execute(status -> {
                IotHubInstalledItem installedItem = lockInstalledItem(tenantId, devicePackage, request);
                Applied applied = applySteps(tenantId, devicePackage.descriptor(), request, installedItem, Placement.NONE);
                installedItem.setItemVersionId(UUID.fromString(request.getVersionId()));
                installedItem.setItemName(versionInfo.get("name").asText());
                installedItem.setVersion(versionInfo.get("version").asText());
                installedItem.setDescriptor(applied.descriptor());
                installedItemService.save(tenantId, installedItem);
                return applied;
            });
        });
        if (result.isSuccess()) {
            log.info("[{}] Updated device package {} to version {}", tenantId, installedItemId, request.getVersionId());
        }
        return result;
    }

    /** Runs the planned change and, once it committed, what isn't transactional; a failure leaves nothing changed. */
    private DevicePackageResult apply(SecurityUser user, String operation, PackageChange change) {
        TenantId tenantId = user.getTenantId();
        Applied applied;
        try {
            applied = change.apply();
        } catch (StepFailure e) {
            log.warn("[{}] Device package {} failed on step [{}], nothing was changed", tenantId, operation, e.stepKey, e.getCause());
            return DevicePackageResult.error(userMessage(e.getCause()), e.stepKey, limitOf(e.getCause()));
        } catch (RestClientException e) {
            log.error("[{}] IoT Hub request failed during the device package {}", tenantId, operation, e);
            return DevicePackageResult.error("IoT Hub is unavailable. Try again later.", null);
        } catch (Exception e) {
            log.warn("[{}] Device package {} failed, nothing was changed", tenantId, operation, e);
            return DevicePackageResult.error(userMessage(e), null);
        }
        afterCommit(user, tenantId, applied);
        return DevicePackageResult.success(applied.descriptor(), applied.outputs());
    }

    /** Counts the install on the Hub; the package is installed whether or not the Hub hears of it. */
    private void reportInstall(SecurityUser user, String versionId) {
        TenantId tenantId = user.getTenantId();
        try {
            InstallReport report = DefaultIotHubService.buildInstallReport(tenantId.getId(), user.getId().getId(),
                    projectInfo.getProjectVersion(), projectInfo.getProductType());
            iotHubRestClient.reportVersionInstalled(versionId, report);
        } catch (Exception e) {
            log.warn("[{}] Failed to report install for version {}: {}", tenantId, versionId, e.getMessage());
        }
    }

    /**
     * At install a kept entity is one the user chose to use as it is: the package doesn't own it. An existing device or
     * gateway is never overwritten: its credentials are what its firmware uses.
     */
    private static void validateInstallSteps(DevicePackageRequest request) {
        if (request.getSteps() == null) {
            return;
        }
        for (DevicePackageRequest.Step step : request.getSteps()) {
            boolean deviceOrGateway = "DEVICE".equals(step.getType()) || "GATEWAY".equals(step.getType());
            if ((step.getAction() == DevicePackageRequest.Action.KEEP && !"use-existing".equals(step.getResolution()))
                    || (step.getAction() == DevicePackageRequest.Action.OVERWRITE && deviceOrGateway)) {
                throw new IllegalArgumentException("Invalid install step: " + step.getName());
            }
        }
    }

    /**
     * The customer and the device group the install was opened from; each must be the tenant's. The group's own
     * permission isn't checked again: the endpoint's checkAllPermissions already requires ALL operations on ALL resources.
     */
    private Placement placement(TenantId tenantId, DevicePackageRequest request) {
        CustomerId customerId = request.getCustomerId() != null && !CustomerId.NULL_UUID.equals(request.getCustomerId())
                ? new CustomerId(request.getCustomerId()) : null;
        if (customerId != null && !isTenantsCustomer(tenantId, customerId)) {
            throw new IllegalArgumentException("Invalid install request");
        }
        if (request.getEntityGroupId() == null) {
            return new Placement(customerId, customerId, null);
        }
        EntityGroup group = entityGroupService.findEntityGroupById(tenantId, new EntityGroupId(request.getEntityGroupId()));
        EntityId owner = group != null ? group.getOwnerId() : null;
        boolean tenants = owner != null && (tenantId.equals(owner)
                || (owner.getEntityType() == EntityType.CUSTOMER && isTenantsCustomer(tenantId, new CustomerId(owner.getId()))));
        if (group == null || group.getType() != EntityType.DEVICE || !tenants) {
            throw new IllegalArgumentException("Invalid install request");
        }
        // As a device saved into a group: with no customer given, a new one goes to the group's customer
        CustomerId deviceCustomerId = customerId == null && owner.getEntityType() == EntityType.CUSTOMER ? new CustomerId(owner.getId()) : customerId;
        return new Placement(customerId, deviceCustomerId, group);
    }

    private boolean isTenantsCustomer(TenantId tenantId, CustomerId customerId) {
        Customer customer = customerService.findCustomerById(tenantId, customerId);
        return customer != null && tenantId.equals(customer.getTenantId());
    }

    /**
     * Puts the entity in the customer the install was opened from. An overwrite never changes the owner, with or without
     * a customer: the dao would move the entity past the owner change, leaving its groups and the owner cache stale.
     */
    private static void assignCustomer(GroupEntity<?> entity, CustomerId customerId, GroupEntity<?> current, DevicePackageRequest.Step step) {
        if (customerId != null) {
            entity.setOwnerId(customerId);
        }
        if (current != null && !current.getOwnerId().equals(entity.getOwnerId())) {
            throw new IllegalArgumentException(step.getName() + " belongs to another owner");
        }
    }

    /** What is checked before the transaction: the plan, the tenant's plan features and the integrations' configuration. */
    private void validate(TenantId tenantId, DeviceInstalledItemDescriptor previous, DevicePackageRequest request) throws Exception {
        validatePlan(ownedIds(previous), request);
        checkFeatures(tenantId, request);
        validateIntegrations(tenantId, request);
    }

    private DevicePackage findDevicePackage(TenantId tenantId, IotHubInstalledItemId installedItemId) {
        IotHubInstalledItem installedItem = installedItemService.findById(tenantId, installedItemId);
        if (installedItem == null || !"DEVICE".equals(installedItem.getItemType())
                || !(installedItem.getDescriptor() instanceof DeviceInstalledItemDescriptor descriptor)) {
            throw new IllegalArgumentException("Installed device package not found");
        }
        return new DevicePackage(installedItem, descriptor);
    }

    /**
     * The device package may only change what it owns, or what the user confirmed. Its own device and gateway,
     * whose credentials the firmware uses, are never changed.
     */
    private void validatePlan(Set<UUID> ownedIds, DevicePackageRequest request) {
        if (request.getSteps() == null || request.getSteps().isEmpty()) {
            throw new IllegalArgumentException("The device package has no steps");
        }
        // A form's values are saved under its key too, so an entity step may not share it
        Set<String> stateKeys = request.getInstallState() != null ? new HashSet<>(request.getInstallState().keySet()) : new HashSet<>();
        for (DevicePackageRequest.Step step : request.getSteps()) {
            if (step.getName() == null || step.getAction() == null || !isKnownType(step.getType())) {
                throw new IllegalArgumentException("Invalid step: " + step.getName());
            }
            if (!stateKeys.add(step.stateKey())) {
                throw new IllegalArgumentException("Duplicate step: " + step.stateKey());
            }
            boolean deviceOrGateway = "DEVICE".equals(step.getType()) || "GATEWAY".equals(step.getType());
            switch (step.getAction()) {
                case KEEP, OVERWRITE -> {
                    if (step.getEntityId() == null && !"GATEWAY_CONNECTOR".equals(step.getType())) {
                        throw new IllegalArgumentException("No entity for step: " + step.getName());
                    }
                    boolean owned = step.getEntityId() != null && ownedIds.contains(step.getEntityId());
                    if (step.getAction() == DevicePackageRequest.Action.OVERWRITE && !owned && !step.isConfirmed()
                            && !"GATEWAY_CONNECTOR".equals(step.getType())) {
                        throw new IllegalArgumentException("Overwriting an entity of another package needs a confirmation: " + step.getName());
                    }
                    if (step.getAction() == DevicePackageRequest.Action.OVERWRITE && deviceOrGateway && owned) {
                        throw new IllegalArgumentException("The device and its credentials don't change on update");
                    }
                }
                case CREATE -> {
                }
                case REMOVE -> {
                    if (!"ALARM_RULE".equals(step.getType()) || step.getEntityId() == null || step.getExpectedVersion() == null) {
                        throw new IllegalArgumentException("Only an alarm rule can be removed: " + step.getName());
                    }
                    if (request.getSteps().stream().anyMatch(other -> other != step && step.getEntityId().equals(other.getEntityId()))) {
                        throw new IllegalArgumentException("Another step uses the alarm rule to remove: " + step.getName());
                    }
                }
            }
            if (step.getAction() != DevicePackageRequest.Action.KEEP && step.getAction() != DevicePackageRequest.Action.REMOVE && (step.getEntity() == null || !step.getEntity().isObject())) {
                throw new IllegalArgumentException("No entity data for step: " + step.getName());
            }
        }
    }

    /** Integrations and converters are saved as through their API, which needs the feature in the tenant's plan. */
    private void checkFeatures(TenantId tenantId, DevicePackageRequest request) {
        boolean savesIntegrations = request.getSteps().stream().anyMatch(step -> step.getAction() != DevicePackageRequest.Action.KEEP
                && ("INTEGRATION".equals(step.getType()) || step.getType().endsWith("_CONVERTER")));
        if (savesIntegrations) {
            subscriptionService.checkFeatureAllowed(tenantId, PlatformFeature.INTEGRATIONS);
        }
    }

    /** The configuration of an integration is checked by a remote call, so before the transaction. */
    private void validateIntegrations(TenantId tenantId, DevicePackageRequest request) throws Exception {
        for (DevicePackageRequest.Step step : request.getSteps()) {
            if (!"INTEGRATION".equals(step.getType()) || step.getAction() == DevicePackageRequest.Action.KEEP) {
                continue;
            }
            ObjectNode body = step.getEntity().deepCopy();
            // Converters the request creates have no id yet; the configuration doesn't depend on them
            body.remove(List.of("id", "defaultConverterId", "downlinkConverterId"));
            Integration integration = JacksonUtil.treeToValue(body, Integration.class);
            integration.setTenantId(tenantId);
            try {
                tbIntegrationService.validateIntegrationConfiguration(tenantId, integration);
            } catch (ExecutionException e) {
                // What the integration reports, e.g. wrong credentials, is what the user has to fix
                Throwable cause = e.getCause() != null ? e.getCause() : e;
                throw new StepFailure(step.stateKey(), new IllegalArgumentException(cause.getMessage(), cause));
            } catch (TimeoutException e) {
                throw new StepFailure(step.stateKey(), new IllegalStateException("Timeout to validate the integration configuration"));
            }
        }
    }

    /**
     * Saves the entities of the steps and builds the descriptor of the installed item, which the caller saves in the
     * same transaction. previous is what the package had: on install an empty descriptor, and installedItem null.
     */
    private Applied applySteps(TenantId tenantId, DeviceInstalledItemDescriptor previous, DevicePackageRequest request, IotHubInstalledItem installedItem,
                               Placement placement) {
        UUID installedVersionId = installedItem != null ? installedItem.getItemVersionId() : null;
        // First: they free their names and the profile's limit of calculated fields for the new version's rules
        List<CalculatedField> removedRules = removeAlarmRules(tenantId, previous, request, installedItem);
        Set<UUID> ownedIds = ownedIds(previous);
        Map<String, ObjectNode> aliasOutputs = new HashMap<>();
        Map<String, ObjectNode> outputs = new LinkedHashMap<>();
        Map<String, ObjectNode> installState = new LinkedHashMap<>();
        if (request.getInstallState() != null) {
            request.getInstallState().forEach((key, value) -> {
                if (value != null && value.has("formValues")) {
                    installState.put(key, JacksonUtil.newObjectNode().set("formValues", value.get("formValues")));
                }
            });
        }
        List<EntityId> stepEntityIds = new ArrayList<>();
        Map<UUID, EntityId> usedExistingIds = new LinkedHashMap<>();
        previous.getUsedExistingEntityIdsIncludingLegacy().forEach(id -> usedExistingIds.put(id.getId(), id));
        List<SavedEntity> saved = new ArrayList<>();
        List<SavedEntity> grouped = new ArrayList<>();
        List<DevicePackageRequest.Step> connectorSteps = new ArrayList<>();
        List<StepAttributes> attributes = new ArrayList<>();
        DashboardId dashboardId = null;

        for (DevicePackageRequest.Step step : request.getSteps()) {
            if (step.getAction() == DevicePackageRequest.Action.REMOVE) {
                continue;
            }
            try {
                if ("GATEWAY_CONNECTOR".equals(step.getType())) {
                    // A connector lives in the gateway's attributes, which aren't transactional: saved after commit
                    if (step.getAction() != DevicePackageRequest.Action.KEEP) {
                        connectorSteps.add(copyWithEntity(step, resolvePlaceholders(step.getEntity(), aliasOutputs)));
                    }
                    continue;
                }
                JsonNode entity = step.getEntity() != null ? resolvePlaceholders(step.getEntity(), aliasOutputs) : null;
                StepResult result = applyStep(tenantId, step, entity, placement, aliasOutputs);
                ObjectNode output = result.output();
                aliasOutputs.put(STEP_ALIASES.get(step.getType()), output);
                outputs.put(step.stateKey(), output);
                ObjectNode state = JacksonUtil.newObjectNode();
                state.set("entityOutput", output);
                // The package's own entity stays the package's, whatever the request says, so later versions update it
                boolean owned = step.getEntityId() != null && ownedIds.contains(step.getEntityId());
                String resolution = step.getResolution() == null || (owned && "use-existing".equals(step.getResolution())) ? "created" : step.getResolution();
                state.put("resolution", resolution);
                // A kept entity keeps the checksum of what the package left: the current one would take the
                // user's changes for the package's, and the next update would overwrite them without a warning
                String checksum = step.getAction() == DevicePackageRequest.Action.KEEP ? previousChecksum(previous, step.getEntityId()) : result.checksum();
                if (checksum != null) {
                    state.put("checksum", checksum);
                }
                if (step.isDefaultConverter()) {
                    state.put("defaultConverter", true);
                }
                ObjectNode metadata = addedMetadata(step.getMetadata());
                if (metadata != null) {
                    state.set("metadata", metadata);
                }
                installState.put(step.stateKey(), state);
                // As at install, an entity used as it was is listed too, so a delete removes the metadata entries the
                // package added to it; usedExistingEntityIds keeps it the user's
                if (!stepEntityIds.contains(result.entityId())) {
                    stepEntityIds.add(result.entityId());
                }
                if ("use-existing".equals(resolution)) {
                    usedExistingIds.putIfAbsent(result.entityId().getId(), result.entityId());
                }
                if (result.entityId() instanceof DashboardId id) {
                    dashboardId = id;
                }
                if (result.saved() != null) {
                    saved.add(result.saved());
                }
                if (placement.entityGroup() != null && result.saved() != null && result.saved().created()
                        && result.entityId().getEntityType() == EntityType.DEVICE) {
                    entityGroupService.addEntityToEntityGroup(tenantId, placement.entityGroup().getId(), result.entityId());
                    grouped.add(result.saved());
                }
                // The step's attributes go with the entity it saved; at install also onto an entity the user chose to
                // use, as the install always did. Written after commit
                boolean install = installedVersionId == null;
                if (install || (step.getAction() != DevicePackageRequest.Action.KEEP && !"use-existing".equals(resolution))) {
                    attributes.add(new StepAttributes(step.getName(), result.entityId(), step.getServerAttributes(), step.getSharedAttributes()));
                }
            } catch (StepFailure e) {
                throw e;
            } catch (Exception e) {
                throw new StepFailure(step.stateKey(), e);
            }
        }

        // An update to the installed version itself, e.g. of ThingsBoard's default converter only, sends just the steps
        // it changes: the other steps and the forms keep their install state
        if (UUID.fromString(request.getVersionId()).equals(installedVersionId) && previous.getInstallState() != null) {
            previous.getInstallState().forEach((key, value) -> {
                if (value instanceof ObjectNode state) {
                    installState.putIfAbsent(key, state);
                }
            });
        }

        DeviceInstalledItemDescriptor descriptor = new DeviceInstalledItemDescriptor();
        // The new version may not offer the method the package was installed with
        descriptor.setSelectedInstallMethod(request.getSelectedInstallMethod() != null ? request.getSelectedInstallMethod() : previous.getSelectedInstallMethod());
        descriptor.setCreatedEntityIds(createdEntityIds(tenantId, previous, stepEntityIds, removedRules));
        // Carried over like createdEntityIds, so an entity the user chose to use stays theirs after a version drops its step
        Set<UUID> tracked = createdIds(descriptor).keySet();
        descriptor.setUsedExistingEntityIds(usedExistingIds.values().stream().filter(id -> tracked.contains(id.getId())).toList());
        descriptor.setDashboardId(dashboardId != null ? dashboardId : existingDashboard(tenantId, previous));
        Map<String, JsonNode> state = new LinkedHashMap<>(installState);
        carryMetadataStates(previous, tracked, state);
        descriptor.setInstallState(state);

        // Resolved once every entity is saved: attributes may refer to a later step's entity
        List<StepAttributes> resolvedAttributes = attributes.stream().map(a -> new StepAttributes(a.stepName(), a.entityId(),
                resolvePlaceholders(a.server(), aliasOutputs), resolvePlaceholders(a.shared(), aliasOutputs))).toList();
        return new Applied(descriptor, outputs, saved, connectorSteps, resolvedAttributes, aliasOutputs, placement.entityGroup(), grouped, removedRules);
    }

    /** Deletes the alarm rules the new version doesn't have. Only rules of a device package that no other package has. */
    private List<CalculatedField> removeAlarmRules(TenantId tenantId, DeviceInstalledItemDescriptor previous, DevicePackageRequest request,
                                                   IotHubInstalledItem installedItem) {
        List<DevicePackageRequest.Step> steps = request.getSteps().stream()
                .filter(step -> step.getAction() == DevicePackageRequest.Action.REMOVE).toList();
        if (steps.isEmpty()) {
            return List.of();
        }
        List<DeviceInstalledItemDescriptor> otherPackages = otherPackages(devicePackages(tenantId), installedItem != null ? installedItem.getId() : null);
        List<CalculatedField> removed = new ArrayList<>();
        for (DevicePackageRequest.Step step : steps) {
            try {
                CalculatedFieldId id = new CalculatedFieldId(step.getEntityId());
                if (!createdIds(previous).containsKey(id.getId()) || !isPackageRule(id.getId(), previous, otherPackages)) {
                    throw new IllegalArgumentException(step.getName() + " is not an alarm rule of the package");
                }
                if (isUsedByStep(id.getId(), otherPackages)) {
                    throw new IllegalArgumentException(step.getName() + " is used by another package. Check the update again.");
                }
                CalculatedField rule = existing(tenantId, calculatedFieldService.findById(tenantId, id), step);
                if (rule.getType() != CalculatedFieldType.ALARM) {
                    throw new IllegalArgumentException(step.getName() + " is not an alarm rule");
                }
                if (!step.getExpectedVersion().equals(rule.getVersion())) {
                    throw new EntityVersionMismatchException(EntityType.CALCULATED_FIELD, null);
                }
                calculatedFieldService.deleteCalculatedField(tenantId, id);
                removed.add(rule);
            } catch (Exception e) {
                throw new StepFailure(step.stateKey(), e);
            }
        }
        return removed;
    }

    private List<IotHubInstalledItem> devicePackages(TenantId tenantId) {
        List<IotHubInstalledItem> packages = new ArrayList<>();
        PageLink pageLink = new PageLink(100);
        PageData<IotHubInstalledItem> page;
        do {
            page = installedItemService.findByTenantId(tenantId, List.of("DEVICE"), null, pageLink);
            packages.addAll(page.getData());
            pageLink = pageLink.nextPageLink();
        } while (page.hasNext());
        return packages;
    }

    private static List<DeviceInstalledItemDescriptor> otherPackages(List<IotHubInstalledItem> packages, IotHubInstalledItemId installedItemId) {
        return packages.stream().filter(item -> !item.getId().equals(installedItemId))
                .map(IotHubInstalledItem::getDescriptor)
                .filter(DeviceInstalledItemDescriptor.class::isInstance)
                .map(DeviceInstalledItemDescriptor.class::cast).toList();
    }

    /** The checksums the installed device packages recorded, by entity. */
    private static Map<UUID, Set<String>> recordedChecksums(List<IotHubInstalledItem> packages) {
        Map<UUID, Set<String>> checksums = new HashMap<>();
        for (IotHubInstalledItem item : packages) {
            if (item.getDescriptor() instanceof DeviceInstalledItemDescriptor descriptor && descriptor.getInstallState() != null) {
                descriptor.getInstallState().values().forEach(state -> {
                    UUID id = toUuid(state.path("entityOutput").path("id").asText());
                    JsonNode checksum = state.get("checksum");
                    if (id != null && checksum != null && checksum.isTextual()) {
                        checksums.computeIfAbsent(id, k -> new HashSet<>()).add(checksum.asText());
                    }
                });
            }
        }
        return checksums;
    }

    private static UUID toUuid(String id) {
        try {
            return UUID.fromString(id);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * Another update of the package, e.g. a second click or another tab, waits here until this one commits, and then
     * fails: the plan was made for the version installed before. Without it both would create the new entities.
     */
    private IotHubInstalledItem lockInstalledItem(TenantId tenantId, DevicePackage devicePackage, DevicePackageRequest request) {
        IotHubInstalledItem installedItem = installedItemService.findByIdForUpdate(tenantId, devicePackage.installedItem().getId());
        UUID planned = request.getFromVersionId() != null ? request.getFromVersionId() : devicePackage.installedItem().getItemVersionId();
        if (installedItem == null || !planned.equals(installedItem.getItemVersionId())
                || !Objects.equals(devicePackage.installedItem().getItemVersionId(), installedItem.getItemVersionId())) {
            throw new IllegalArgumentException("The package was updated meanwhile. Check the update again.");
        }
        return installedItem;
    }

    private StepResult applyStep(TenantId tenantId, DevicePackageRequest.Step step, JsonNode entity, Placement placement,
                                 Map<String, ObjectNode> aliasOutputs) throws ThingsboardException {
        return switch (step.getType()) {
            case "DEVICE_PROFILE" -> saveDeviceProfile(tenantId, step, entity);
            case "DEVICE", "GATEWAY" -> saveDevice(tenantId, step, entity, placement);
            case "DASHBOARD" -> saveDashboard(tenantId, step, entity, placement);
            case "RULE_CHAIN" -> saveRuleChain(tenantId, step, entity);
            case "UPLINK_CONVERTER", "DOWNLINK_CONVERTER" -> saveConverter(tenantId, step, entity);
            case "INTEGRATION" -> saveIntegration(tenantId, step, entity);
            case "ALARM_RULE" -> saveAlarmRule(tenantId, step, entity, aliasOutputs.get(STEP_ALIASES.get("DEVICE_PROFILE")));
            default -> throw new IllegalArgumentException("Unsupported step type: " + step.getType());
        };
    }

    private StepResult saveDeviceProfile(TenantId tenantId, DevicePackageRequest.Step step, JsonNode entity) {
        DeviceProfileId id = step.getEntityId() != null ? new DeviceProfileId(step.getEntityId()) : null;
        DeviceProfile current = id != null ? deviceProfileService.findDeviceProfileById(tenantId, id) : null;
        if (step.getAction() == DevicePackageRequest.Action.KEEP) {
            existing(tenantId, current, step);
            return kept(id, current.getName());
        }
        DeviceProfile profile = JacksonUtil.treeToValue(entity, DeviceProfile.class);
        profile.setTenantId(tenantId);
        if (step.getAction() == DevicePackageRequest.Action.OVERWRITE) {
            existing(tenantId, current, step);
            prepareOverwrite(profile, id, current, step);
            // The tenant's default profile stays the default one
            profile.setDefault(current.isDefault());
        } else {
            profile.setId(null);
            profile.setVersion(null);
        }
        DeviceProfile result = deviceProfileService.saveDeviceProfile(profile);
        return savedResult(tenantId, result.getId(), result, step, output(result.getId(), result.getName()));
    }

    private StepResult saveDevice(TenantId tenantId, DevicePackageRequest.Step step, JsonNode entity, Placement placement) {
        DeviceId id = step.getEntityId() != null ? new DeviceId(step.getEntityId()) : null;
        Device device;
        boolean created = false;
        if (step.getAction() == DevicePackageRequest.Action.CREATE) {
            Device template = JacksonUtil.treeToValue(entity, Device.class);
            template.setTenantId(tenantId);
            template.setId(null);
            template.setVersion(null);
            assignCustomer(template, placement.deviceCustomerId(), null, step);
            device = deviceService.saveDevice(template);
            created = true;
        } else {
            Device current = id != null ? deviceService.findDeviceById(tenantId, id) : null;
            device = existing(tenantId, current, step);
            if (step.getAction() == DevicePackageRequest.Action.OVERWRITE) {
                // On update, another device the user chose to overwrite; it keeps its credentials. The package's own
                // device never changes, and an install never overwrites one
                Device template = JacksonUtil.treeToValue(entity, Device.class);
                template.setTenantId(tenantId);
                prepareOverwrite(template, id, current, step);
                assignCustomer(template, placement.customerId(), current, step);
                device = deviceService.saveDevice(template);
                created = true;
            }
        }
        DeviceCredentials credentials = deviceCredentialsService.findDeviceCredentialsByDeviceId(tenantId, device.getId());
        if (step.getAction() == DevicePackageRequest.Action.CREATE && step.getCredentials() != null && step.getCredentials().isObject()) {
            credentials = applyCredentials(tenantId, credentials, step.getCredentials());
        }
        ObjectNode output = output(device.getId(), device.getName());
        if (credentials != null) {
            output.put("token", credentials.getCredentialsId());
        }
        if ("GATEWAY".equals(step.getType())) {
            output.put("dockerComposeUrl", "/api/device-connectivity/gateway-launch/" + device.getId().getId() + "/docker-compose/download");
        }
        SavedEntity saved = created ? new SavedEntity(device.getId(), device, step.getAction() == DevicePackageRequest.Action.CREATE) : null;
        return new StepResult(device.getId(), output, null, saved);
    }

    private DeviceCredentials applyCredentials(TenantId tenantId, DeviceCredentials credentials, JsonNode template) {
        JsonNode type = template.get("credentialsType");
        if (type != null && type.isTextual()) {
            credentials.setCredentialsType(DeviceCredentialsType.valueOf(type.asText()));
        }
        JsonNode value = template.get("credentialsValue");
        if (value != null && !value.isNull()) {
            credentials.setCredentialsValue(value.isTextual() ? value.asText() : value.toString());
        }
        JsonNode credentialsId = template.get("credentialsId");
        if (credentialsId != null && credentialsId.isTextual()) {
            credentials.setCredentialsId(credentialsId.asText());
        }
        return deviceCredentialsService.updateDeviceCredentials(tenantId, credentials);
    }

    private StepResult saveDashboard(TenantId tenantId, DevicePackageRequest.Step step, JsonNode entity, Placement placement) {
        DashboardId id = step.getEntityId() != null ? new DashboardId(step.getEntityId()) : null;
        Dashboard current = id != null ? dashboardService.findDashboardById(tenantId, id) : null;
        if (step.getAction() == DevicePackageRequest.Action.KEEP) {
            existing(tenantId, current, step);
            return kept(id, current.getTitle());
        }
        Dashboard dashboard = JacksonUtil.treeToValue(entity, Dashboard.class);
        dashboard.setTenantId(tenantId);
        if (step.getAction() == DevicePackageRequest.Action.OVERWRITE) {
            existing(tenantId, current, step);
            prepareOverwrite(dashboard, id, current, step);
            // The dashboard keeps its owner and the customers it is assigned to
            if (dashboard.getCustomerId() == null) {
                dashboard.setCustomerId(current.getCustomerId());
            }
            dashboard.setAssignedCustomers(current.getAssignedCustomers());
            assignCustomer(dashboard, placement.customerId(), current, step);
        } else {
            dashboard.setId(null);
            dashboard.setVersion(null);
            assignCustomer(dashboard, placement.customerId(), null, step);
        }
        Dashboard result = dashboardService.saveDashboard(dashboard);
        return savedResult(tenantId, result.getId(), result, step, output(result.getId(), result.getTitle()));
    }

    private StepResult saveRuleChain(TenantId tenantId, DevicePackageRequest.Step step, JsonNode entity) throws ThingsboardException {
        RuleChainId id = step.getEntityId() != null ? new RuleChainId(step.getEntityId()) : null;
        RuleChain current = id != null ? ruleChainService.findRuleChainById(tenantId, id) : null;
        if (step.getAction() == DevicePackageRequest.Action.KEEP) {
            existing(tenantId, current, step);
            return kept(id, current.getName());
        }
        JsonNode ruleChainJson = entity.has("ruleChain") ? entity.get("ruleChain") : entity;
        RuleChain ruleChain = JacksonUtil.treeToValue(ruleChainJson, RuleChain.class);
        ruleChain.setTenantId(tenantId);
        if (step.getAction() == DevicePackageRequest.Action.OVERWRITE) {
            existing(tenantId, current, step);
            prepareOverwrite(ruleChain, id, current, step);
            // A rule chain the tenant made its root one stays the root
            ruleChain.setRoot(current.isRoot());
        } else {
            ruleChain.setId(null);
            ruleChain.setVersion(null);
            ruleChain.setRoot(false);
        }
        RuleChain result = ruleChainService.saveRuleChain(ruleChain);
        if (entity.has("metadata") && entity.get("metadata").isObject()) {
            RuleChainMetaData metadata = JacksonUtil.treeToValue(entity.get("metadata"), RuleChainMetaData.class);
            metadata.setRuleChainId(result.getId());
            metadata.setVersion(result.getVersion());
            if (!ruleChainService.saveRuleChainMetaData(tenantId, metadata, tbRuleChainService::updateRuleNodeConfiguration).isSuccess()) {
                throw new IllegalStateException("Failed to save the rule chain metadata");
            }
            result = ruleChainService.findRuleChainById(tenantId, result.getId());
        }
        return savedResult(tenantId, result.getId(), result, step, output(result.getId(), result.getName()));
    }

    private StepResult saveConverter(TenantId tenantId, DevicePackageRequest.Step step, JsonNode entity) {
        ConverterId id = step.getEntityId() != null ? new ConverterId(step.getEntityId()) : null;
        Converter current = id != null ? converterService.findConverterById(tenantId, id) : null;
        if (step.getAction() == DevicePackageRequest.Action.KEEP) {
            existing(tenantId, current, step);
            return kept(id, current.getName());
        }
        Converter converter = JacksonUtil.treeToValue(entity, Converter.class);
        converter.setTenantId(tenantId);
        converter.setType("UPLINK_CONVERTER".equals(step.getType()) ? ConverterType.UPLINK : ConverterType.DOWNLINK);
        if (step.getAction() == DevicePackageRequest.Action.OVERWRITE) {
            existing(tenantId, current, step);
            prepareOverwrite(converter, id, current, step);
        } else {
            converter.setId(null);
            converter.setVersion(null);
        }
        Converter result = converterService.saveConverter(converter);
        return savedResult(tenantId, result.getId(), result, step, output(result.getId(), result.getName()));
    }

    private StepResult saveIntegration(TenantId tenantId, DevicePackageRequest.Step step, JsonNode entity) {
        IntegrationId id = step.getEntityId() != null ? new IntegrationId(step.getEntityId()) : null;
        Integration current = id != null ? integrationService.findIntegrationById(tenantId, id) : null;
        if (step.getAction() == DevicePackageRequest.Action.KEEP) {
            existing(tenantId, current, step);
            Integration merged = withMergedMetadata(current, step.getMetadata());
            if (merged != null) {
                Integration result = integrationService.saveIntegration(merged);
                return savedResult(tenantId, result.getId(), result, step, integrationOutput(result));
            }
            return new StepResult(id, integrationOutput(current), null, null);
        }
        Integration integration = JacksonUtil.treeToValue(entity, Integration.class);
        integration.setTenantId(tenantId);
        if (step.getAction() == DevicePackageRequest.Action.OVERWRITE) {
            existing(tenantId, current, step);
            prepareOverwrite(integration, id, current, step);
            // The devices keep sending to the same endpoint
            integration.setRoutingKey(current.getRoutingKey());
        } else {
            integration.setId(null);
            integration.setVersion(null);
            if (integration.getRoutingKey() == null) {
                integration.setRoutingKey(UUID.randomUUID().toString());
            }
        }
        Integration result = integrationService.saveIntegration(integration);
        return savedResult(tenantId, result.getId(), result, step, integrationOutput(result));
    }

    /**
     * An alarm rule is a calculated field of the package's device profile, so it covers every device of the profile. The
     * profile comes from the profile step, not from the template; an update that sends no profile step, e.g. of
     * ThingsBoard's default converter only, leaves the rule where it is.
     */
    private StepResult saveAlarmRule(TenantId tenantId, DevicePackageRequest.Step step, JsonNode entity, ObjectNode profileOutput) {
        CalculatedFieldId id = step.getEntityId() != null ? new CalculatedFieldId(step.getEntityId()) : null;
        CalculatedField current = id != null ? calculatedFieldService.findById(tenantId, id) : null;
        DeviceProfileId profileId = profileOutput != null ? new DeviceProfileId(UUID.fromString(profileOutput.get("id").asText())) : null;
        if (step.getAction() != DevicePackageRequest.Action.CREATE) {
            existing(tenantId, current, step);
            if (current.getType() != CalculatedFieldType.ALARM || (profileId != null && !profileId.equals(current.getEntityId()))) {
                throw new IllegalArgumentException(step.getName() + " is not an alarm rule of the package's device profile");
            }
            if (step.getAction() == DevicePackageRequest.Action.KEEP) {
                return kept(id, current.getName());
            }
        } else if (profileId == null) {
            throw new IllegalArgumentException(step.getName() + " needs a device profile step before it");
        }
        ObjectNode body = entity.deepCopy();
        // Of the instance the rule was exported from
        body.remove(List.of("id", "tenantId", "entityId"));
        CalculatedField alarmRule = JacksonUtil.treeToValue(body, CalculatedField.class);
        if (alarmRule.getType() != CalculatedFieldType.ALARM || alarmRule.getConfiguration() == null) {
            throw new IllegalArgumentException(step.getName() + " is not an alarm rule");
        }
        alarmRule.setTenantId(tenantId);
        DefaultIotHubService.mapTenantReferences(alarmRule, tenantId);
        if (step.getAction() == DevicePackageRequest.Action.OVERWRITE) {
            prepareOverwrite(alarmRule, id, current, step);
            alarmRule.setEntityId(current.getEntityId());
        } else {
            alarmRule.setVersion(null);
            alarmRule.setEntityId(profileId);
        }
        CalculatedField result = calculatedFieldService.save(alarmRule);
        return savedResult(tenantId, result.getId(), result, step, output(result.getId(), result.getName()));
    }

    /**
     * Carries over the state of an integration the package still tracks but this version has no step for, with the
     * entries the package added to its metadata: a delete that keeps the integration removes them.
     */
    private static void carryMetadataStates(DeviceInstalledItemDescriptor previous, Set<UUID> tracked, Map<String, JsonNode> state) {
        if (previous.getInstallState() == null) {
            return;
        }
        Set<UUID> recorded = new HashSet<>();
        state.values().forEach(s -> {
            UUID id = toUuid(s.path("entityOutput").path("id").asText());
            if (id != null) {
                recorded.add(id);
            }
        });
        previous.getInstallState().forEach((key, previousState) -> {
            UUID id = previousState != null ? toUuid(previousState.path("entityOutput").path("id").asText()) : null;
            if (id != null && tracked.contains(id) && !recorded.contains(id) && previousState.has("metadata") && !state.containsKey(key)) {
                state.put(key, previousState.deepCopy());
            }
        });
    }

    /** The entries the step adds to the integration's metadata, which a delete of the package removes; null when none. */
    private static ObjectNode addedMetadata(JsonNode entries) {
        if (entries == null || !entries.isObject()) {
            return null;
        }
        ObjectNode added = JacksonUtil.newObjectNode();
        entries.fields().forEachRemaining(entry -> {
            if (entry.getValue() != null && !entry.getValue().isNull()) {
                added.put(entry.getKey(), entry.getValue().asText());
            }
        });
        return added.isEmpty() ? null : added;
    }

    /**
     * A copy of the integration with the step's metadata entries merged into its metadata; null when that changes nothing.
     * A copy: the integration may be the cache's own instance, which a rolled back install or update must not change.
     */
    private static Integration withMergedMetadata(Integration integration, JsonNode entries) {
        if (entries == null || !entries.isObject() || entries.isEmpty()) {
            return null;
        }
        Integration copy = new Integration(integration);
        ObjectNode configuration = copy.getConfiguration() instanceof ObjectNode current ? current : JacksonUtil.newObjectNode();
        JsonNode before = configuration.get("metadata");
        ObjectNode metadata = before instanceof ObjectNode current ? current.deepCopy() : JacksonUtil.newObjectNode();
        entries.fields().forEachRemaining(entry -> {
            if (entry.getValue() == null || entry.getValue().isNull()) {
                metadata.remove(entry.getKey());
            } else {
                metadata.put(entry.getKey(), entry.getValue().asText());
            }
        });
        if (metadata.equals(before) || (metadata.isEmpty() && before == null)) {
            return null;
        }
        configuration.set("metadata", metadata);
        copy.setConfiguration(configuration);
        return copy;
    }


    /**
     * The overwritten entity keeps its id and its current name (the user may have renamed it). The version the
     * user reviewed makes the save fail if someone changed the entity since.
     */
    private void prepareOverwrite(Object entity, EntityId id, Object current, DevicePackageRequest.Step step) {
        switch (entity) {
            case DeviceProfile p -> { p.setId((DeviceProfileId) id); p.setName(((DeviceProfile) current).getName()); }
            case Device d -> { d.setId((DeviceId) id); d.setName(((Device) current).getName()); }
            case Dashboard d -> { d.setId((DashboardId) id); d.setTitle(((Dashboard) current).getTitle()); }
            case RuleChain r -> { r.setId((RuleChainId) id); r.setName(((RuleChain) current).getName()); }
            case Converter c -> { c.setId((ConverterId) id); c.setName(((Converter) current).getName()); }
            case Integration i -> { i.setId((IntegrationId) id); i.setName(((Integration) current).getName()); }
            case CalculatedField c -> { c.setId((CalculatedFieldId) id); c.setName(((CalculatedField) current).getName()); }
            default -> throw new IllegalArgumentException("Unsupported entity: " + entity.getClass().getSimpleName());
        }
        Long currentVersion = ((HasVersion) current).getVersion();
        if (step.getExpectedVersion() != null && !step.getExpectedVersion().equals(currentVersion)) {
            throw new EntityVersionMismatchException(id.getEntityType(), null);
        }
        ((HasVersion) entity).setVersion(currentVersion);
    }

    private <T> T existing(TenantId tenantId, T current, DevicePackageRequest.Step step) {
        if (current == null || !tenantId.equals(((HasTenantId) current).getTenantId())) {
            throw new IllegalArgumentException(step.getName() + " was deleted meanwhile. Check the package again.");
        }
        return current;
    }

    private StepResult kept(EntityId id, String name) {
        return new StepResult(id, output(id, name), null, null);
    }

    /** The checksum the installed version recorded for the entity, under whichever step it was installed with. */
    private static String previousChecksum(DeviceInstalledItemDescriptor previous, UUID entityId) {
        if (previous.getInstallState() == null || entityId == null) {
            return null;
        }
        for (JsonNode state : previous.getInstallState().values()) {
            JsonNode checksum = state.get("checksum");
            if (entityId.toString().equals(state.path("entityOutput").path("id").asText()) && checksum != null && checksum.isTextual()) {
                return checksum.asText();
            }
        }
        return null;
    }

    /**
     * The checksum is of the entity the save returned: a profile or an integration read back by id inside the
     * transaction may come from the cache, which is evicted only after commit. A rule chain is read back with
     * its metadata, which isn't cached.
     */
    private StepResult savedResult(TenantId tenantId, EntityId id, Object entity, DevicePackageRequest.Step step, ObjectNode output) {
        String checksum = entity instanceof RuleChain ? packageEntities.checksum(tenantId, id) : EntityChecksum.of(entity);
        return new StepResult(id, output, checksum, new SavedEntity(id, entity, step.getAction() == DevicePackageRequest.Action.CREATE));
    }

    private static ObjectNode output(EntityId id, String name) {
        ObjectNode output = JacksonUtil.newObjectNode();
        output.put("id", id.getId().toString());
        output.put("name", name);
        return output;
    }

    /** With what the install instructions resolve: ${integration.routingKey}, ${integration.httpEndpoint}, ${integration.baseUrl}. */
    private static ObjectNode integrationOutput(Integration integration) {
        ObjectNode output = output(integration.getId(), integration.getName());
        output.put("routingKey", integration.getRoutingKey());
        JsonNode configuration = integration.getConfiguration() != null ? integration.getConfiguration() : JacksonUtil.newObjectNode();
        JsonNode client = configuration.path("clientConfiguration");
        putText(output, "httpEndpoint", client.path("httpEndpoint"), configuration.path("httpEndpoint"));
        putText(output, "baseUrl", client.path("baseUrl"), configuration.path("baseUrl"));
        return output;
    }

    private static void putText(ObjectNode output, String key, JsonNode first, JsonNode second) {
        JsonNode value = first.isTextual() ? first : second;
        if (value.isTextual()) {
            output.put(key, value.asText());
        }
    }

    /** Replaces ${<alias>.<property>} of entities the request has saved, e.g. the id of a converter it created. */
    static JsonNode resolvePlaceholders(JsonNode node, Map<String, ObjectNode> aliasOutputs) {
        if (node == null) {
            return null;
        }
        if (node.isTextual()) {
            String text = node.asText();
            Matcher matcher = ENTITY_PLACEHOLDER.matcher(text);
            StringBuilder resolved = new StringBuilder();
            boolean changed = false;
            while (matcher.find()) {
                ObjectNode output = aliasOutputs.get(matcher.group(1));
                JsonNode value = output != null ? output.get(matcher.group(2)) : null;
                String replacement = value != null && !value.isNull() ? value.asText() : matcher.group();
                changed |= value != null && !value.isNull();
                matcher.appendReplacement(resolved, Matcher.quoteReplacement(replacement));
            }
            matcher.appendTail(resolved);
            return changed ? TextNode.valueOf(resolved.toString()) : node;
        }
        if (node.isObject()) {
            ObjectNode copy = JacksonUtil.newObjectNode();
            for (Iterator<Map.Entry<String, JsonNode>> it = node.fields(); it.hasNext(); ) {
                Map.Entry<String, JsonNode> field = it.next();
                copy.set(field.getKey(), resolvePlaceholders(field.getValue(), aliasOutputs));
            }
            return copy;
        }
        if (node.isArray()) {
            ArrayNode copy = JacksonUtil.newArrayNode();
            node.forEach(item -> copy.add(resolvePlaceholders(item, aliasOutputs)));
            return copy;
        }
        return node;
    }

    /**
     * The ids the package tracks: the entities of this version's steps, and those of the installed version this one
     * no longer uses, so deleting the package still deletes them. Entities deleted since, or by this update, are dropped.
     */
    private List<EntityId> createdEntityIds(TenantId tenantId, DeviceInstalledItemDescriptor previous, List<EntityId> stepEntityIds,
                                            List<CalculatedField> removedRules) {
        List<EntityId> ids = new ArrayList<>(stepEntityIds);
        Set<UUID> known = new HashSet<>();
        removedRules.forEach(rule -> known.add(rule.getUuidId()));
        ids.forEach(id -> known.add(id.getId()));
        if (previous.getCreatedEntityIds() != null) {
            for (EntityId id : previous.getCreatedEntityIds()) {
                if (known.add(id.getId()) && entityService.fetchEntity(tenantId, id).isPresent()) {
                    ids.add(id);
                }
            }
        }
        return ids;
    }

    private DashboardId existingDashboard(TenantId tenantId, DeviceInstalledItemDescriptor previous) {
        DashboardId id = previous.getDashboardId();
        return id != null && dashboardService.findDashboardById(tenantId, id) != null ? id : null;
    }

    /**
     * What isn't transactional: the audit log, version control and attributes. A failure here doesn't undo the install
     * or update.
     */
    private void afterCommit(SecurityUser user, TenantId tenantId, Applied applied) {
        for (SavedEntity saved : applied.saved()) {
            try {
                CustomerId customerId = saved.entity() instanceof HasCustomerId owned ? owned.getCustomerId() : null;
                logEntityActionService.logEntityAction(tenantId, saved.id(), (HasName) saved.entity(), customerId,
                        saved.created() ? ActionType.ADDED : ActionType.UPDATED, user);
                // Version control keeps an alarm rule with its profile
                if (saved.id().getEntityType() != EntityType.DEVICE && saved.id().getEntityType() != EntityType.CALCULATED_FIELD) {
                    autoCommit(user, saved.id());
                }
            } catch (Exception e) {
                log.warn("[{}] Failed to log the device package change of {}", tenantId, saved.id(), e);
            }
        }
        for (CalculatedField rule : applied.removedRules()) {
            try {
                logEntityActionService.logEntityAction(tenantId, rule.getId(), rule, ActionType.DELETED, user, rule.getId().toString());
            } catch (Exception e) {
                log.warn("[{}] Failed to log the delete of alarm rule {}", tenantId, rule.getId(), e);
            }
            iotHubService.clearAlarmsOfDeletedRule(tenantId, rule, user);
        }
        for (SavedEntity saved : applied.grouped()) {
            try {
                logEntityActionService.logEntityAction(tenantId, saved.id(), (HasName) saved.entity(), ((HasCustomerId) saved.entity()).getCustomerId(),
                        ActionType.ADDED_TO_ENTITY_GROUP, user, saved.id().toString(), applied.entityGroup().getId().toString(), applied.entityGroup().getName());
            } catch (Exception e) {
                log.warn("[{}] Failed to log adding {} to its entity group", tenantId, saved.id(), e);
            }
        }
        for (StepAttributes step : applied.attributes()) {
            try {
                saveAttributes(tenantId, step.entityId(), AttributeScope.SERVER_SCOPE, step.server());
                saveAttributes(tenantId, step.entityId(), AttributeScope.SHARED_SCOPE, step.shared());
            } catch (Exception e) {
                log.warn("[{}] Failed to save the attributes of device package step [{}]", tenantId, step.stepName(), e);
            }
        }
        for (DevicePackageRequest.Step step : applied.connectorSteps()) {
            try {
                saveConnector(tenantId, applied.aliasOutputs().get("gateway"), step.getEntity());
            } catch (Exception e) {
                log.warn("[{}] Failed to save the gateway connector of device package step [{}]", tenantId, step.getName(), e);
            }
        }
    }

    private void saveConnector(TenantId tenantId, ObjectNode gateway, JsonNode connector) throws Exception {
        if (gateway == null || connector == null || !connector.has("name")) {
            return;
        }
        DeviceId gatewayId = new DeviceId(UUID.fromString(gateway.get("id").asText()));
        String name = connector.get("name").asText();
        List<String> active = new ArrayList<>();
        for (AttributeKvEntry entry : attributesService.find(tenantId, gatewayId, AttributeScope.SHARED_SCOPE, List.of("active_connectors")).get()) {
            JsonNode value = JacksonUtil.toJsonNode(entry.getValueAsString());
            if (value != null && value.isArray()) {
                value.forEach(v -> active.add(v.asText()));
            }
        }
        if (!active.contains(name)) {
            active.add(name);
        }
        ObjectNode attributes = JacksonUtil.newObjectNode();
        attributes.set("active_connectors", JacksonUtil.valueToTree(active));
        attributes.set(name, connector);
        saveAttributes(tenantId, gatewayId, AttributeScope.SHARED_SCOPE, attributes);
    }

    private void saveAttributes(TenantId tenantId, EntityId entityId, AttributeScope scope, JsonNode attributes) {
        if (attributes == null || !attributes.isObject() || attributes.isEmpty()) {
            return;
        }
        List<AttributeKvEntry> entries = JsonConverter.convertToAttributes(JsonParser.parseString(attributes.toString()));
        telemetryService.saveAttributes(AttributesSaveRequest.builder()
                .tenantId(tenantId)
                .entityId(entityId)
                .scope(scope)
                .entries(entries)
                .build());
    }

    /**
     * The message the wizard shows: the ones validation and limits give, as they are; anything else, e.g. a database
     * error, as a common message, with the details in the log.
     */
    static JsonNode limitOf(Throwable e) {
        SubscriptionException subscription = ExceptionUtils.throwableOfType(e, SubscriptionException.class);
        if (subscription != null) {
            return JacksonUtil.valueToTree(ThingsboardErrorResponse.ofSubscriptionViolation(subscription.getMessage(), subscription.getErrorCode(),
                    subscription.getEntry(), subscription.getValue(), HttpStatus.FORBIDDEN));
        }
        EntitiesLimitExceededException entities = ExceptionUtils.throwableOfType(e, EntitiesLimitExceededException.class);
        return entities == null ? null
                : JacksonUtil.valueToTree(ThingsboardEntitiesLimitExceededResponse.of(entities.getMessage(), entities.getEntityType(), entities.getLimit()));
    }

    static String userMessage(Throwable e) {
        if (e instanceof EntityVersionMismatchException) {
            return "Someone changed it meanwhile. Check the package again.";
        }
        if (e instanceof DataValidationException || e instanceof EntitiesLimitExceededException || e instanceof IllegalArgumentException
                || e instanceof SubscriptionException) {
            return e.getMessage();
        }
        if (e instanceof ThingsboardException te && te.getErrorCode() != ThingsboardErrorCode.GENERAL) {
            return te.getMessage();
        }
        return UNEXPECTED_ERROR;
    }

    private static boolean isKnownType(String type) {
        return type != null && (STEP_ALIASES.containsKey(type) || "GATEWAY_CONNECTOR".equals(type));
    }

    /**
     * The entities the package owns: those it created, not the ones the user chose to use as they were. The install adds
     * those to createdEntityIds too, so they are subtracted; an entity of a step a later version dropped stays owned.
     */
    private static Set<UUID> ownedIds(DeviceInstalledItemDescriptor descriptor) {
        Set<UUID> ids = new HashSet<>(createdIds(descriptor).keySet());
        descriptor.getUsedExistingEntityIdsIncludingLegacy().forEach(id -> ids.remove(id.getId()));
        return ids;
    }

    private static Map<UUID, EntityId> createdIds(DeviceInstalledItemDescriptor descriptor) {
        Map<UUID, EntityId> ids = new HashMap<>();
        if (descriptor.getCreatedEntityIds() != null) {
            descriptor.getCreatedEntityIds().forEach(id -> ids.put(id.getId(), id));
        }
        return ids;
    }

    private static DevicePackageRequest.Step copyWithEntity(DevicePackageRequest.Step step, JsonNode entity) {
        DevicePackageRequest.Step copy = JacksonUtil.treeToValue(JacksonUtil.valueToTree(step), DevicePackageRequest.Step.class);
        if (entity != null) {
            copy.setEntity(entity);
        }
        return copy;
    }

    private record DevicePackage(IotHubInstalledItem installedItem, DeviceInstalledItemDescriptor descriptor) {
    }

    @FunctionalInterface
    private interface PackageChange {
        Applied apply() throws Exception;
    }

    private record StepResult(EntityId entityId, ObjectNode output, String checksum, SavedEntity saved) {
    }

    private record SavedEntity(EntityId id, Object entity, boolean created) {
    }

    private record StepAttributes(String stepName, EntityId entityId, JsonNode server, JsonNode shared) {
    }

    private record Applied(DeviceInstalledItemDescriptor descriptor, Map<String, ObjectNode> outputs, List<SavedEntity> saved,
                           List<DevicePackageRequest.Step> connectorSteps, List<StepAttributes> attributes,
                           Map<String, ObjectNode> aliasOutputs, EntityGroup entityGroup, List<SavedEntity> grouped,
                           List<CalculatedField> removedRules) {
    }

    /**
     * Where an install opened from a customer's or a device group's page puts its entities. A new device follows the
     * group's customer when no customer is given, as a device saved into a group does; an update has none.
     */
    private record Placement(CustomerId customerId, CustomerId deviceCustomerId, EntityGroup entityGroup) {
        static final Placement NONE = new Placement(null, null, null);
    }

    /** A step that failed: the transaction rolls back, and the wizard shows which step it was. */
    private static class StepFailure extends RuntimeException {

        private final String stepKey;

        StepFailure(String stepKey, Throwable cause) {
            super(cause.getMessage(), cause);
            this.stepKey = stepKey;
        }

    }

}
