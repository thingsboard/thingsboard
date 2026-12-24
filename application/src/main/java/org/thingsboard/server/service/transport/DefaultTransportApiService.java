// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
package org.thingsboard.server.service.transport;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.common.util.concurrent.MoreExecutors;
import com.google.protobuf.ByteString;
import org.thingsboard.server.common.data.relation.RelationTypeGroup;
import org.thingsboard.server.exception.EntitiesLimitExceededException;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.ConcurrentReferenceHashMap;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.common.util.ThingsBoardExecutors;
import org.thingsboard.server.cache.ota.OtaPackageDataCache;
import org.thingsboard.server.cluster.TbClusterService;
import org.thingsboard.server.common.data.ApiUsageState;
import org.thingsboard.server.common.data.Customer;
import org.thingsboard.server.common.data.DataConstants;
import org.thingsboard.server.common.data.Device;
import org.thingsboard.server.common.data.DeviceProfile;
import org.thingsboard.server.common.data.DeviceProfileProvisionType;
import org.thingsboard.server.common.data.DeviceTransportType;
import org.thingsboard.server.common.data.EntityType;
import org.thingsboard.server.common.data.OtaPackage;
import org.thingsboard.server.common.data.OtaPackageInfo;
import org.thingsboard.server.common.data.ResourceType;
import org.thingsboard.server.common.data.StringUtils;
import org.thingsboard.server.common.data.TbResource;
import org.thingsboard.server.common.data.TenantProfile;
import org.thingsboard.server.common.data.device.credentials.BasicMqttCredentials;
import org.thingsboard.server.common.data.device.credentials.ProvisionDeviceCredentialsData;
import org.thingsboard.server.common.data.device.profile.ProvisionDeviceProfileCredentials;
import org.thingsboard.server.common.data.group.EntityGroup;
import org.thingsboard.server.common.data.id.CustomerId;
import org.thingsboard.server.common.data.id.DeviceId;
import org.thingsboard.server.common.data.id.DeviceProfileId;
import org.thingsboard.server.common.data.id.OtaPackageId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.msg.TbMsgType;
import org.thingsboard.server.common.data.ota.OtaPackageType;
import org.thingsboard.server.common.data.page.PageData;
import org.thingsboard.server.common.data.page.PageLink;
import org.thingsboard.server.common.data.queue.Queue;
import org.thingsboard.server.common.data.relation.EntityRelation;
import org.thingsboard.server.common.data.security.DeviceCredentials;
import org.thingsboard.server.common.data.security.DeviceCredentialsType;
import org.thingsboard.server.common.msg.EncryptionUtil;
import org.thingsboard.server.common.msg.TbMsg;
import org.thingsboard.server.common.msg.TbMsgDataType;
import org.thingsboard.server.common.msg.TbMsgMetaData;
import org.thingsboard.server.common.util.ProtoUtils;
import org.thingsboard.server.dao.customer.CustomerService;
import org.thingsboard.server.dao.device.DeviceCertificateRevocationService;
import org.thingsboard.server.dao.device.DeviceCredentialsService;
import org.thingsboard.server.dao.device.DeviceProfileService;
import org.thingsboard.server.dao.device.DeviceProvisionService;
import org.thingsboard.server.dao.device.DeviceService;
import org.thingsboard.server.dao.device.provision.ProvisionFailedException;
import org.thingsboard.server.dao.device.provision.ProvisionRequest;
import org.thingsboard.server.dao.device.provision.ProvisionResponse;
import org.thingsboard.server.dao.device.provision.ProvisionResponseStatus;
import org.thingsboard.server.dao.group.EntityGroupService;
import org.thingsboard.server.dao.ota.OtaPackageService;
import org.thingsboard.server.dao.queue.QueueService;
import org.thingsboard.server.dao.relation.RelationService;
import org.thingsboard.server.dao.resource.ResourceService;
import org.thingsboard.server.dao.tenant.TbTenantProfileCache;
import org.thingsboard.server.exception.EntitiesLimitExceededException;
import org.thingsboard.server.gen.transport.TransportProtos;
import org.thingsboard.server.gen.transport.TransportProtos.GetDeviceCredentialsRequestMsg;
import org.thingsboard.server.gen.transport.TransportProtos.GetDeviceRequestMsg;
import org.thingsboard.server.gen.transport.TransportProtos.GetEntityProfileRequestMsg;
import org.thingsboard.server.gen.transport.TransportProtos.GetEntityProfileResponseMsg;
import org.thingsboard.server.gen.transport.TransportProtos.GetOrCreateDeviceFromGatewayRequestMsg;
import org.thingsboard.server.gen.transport.TransportProtos.GetOrCreateDeviceFromGatewayResponseMsg;
import org.thingsboard.server.gen.transport.TransportProtos.GetResourceRequestMsg;
import org.thingsboard.server.gen.transport.TransportProtos.GetSnmpDevicesRequestMsg;
import org.thingsboard.server.gen.transport.TransportProtos.GetSnmpDevicesResponseMsg;
import org.thingsboard.server.gen.transport.TransportProtos.ProvisionDeviceRequestMsg;
import org.thingsboard.server.gen.transport.TransportProtos.TransportApiRequestMsg;
import org.thingsboard.server.gen.transport.TransportProtos.TransportApiResponseMsg;
import org.thingsboard.server.gen.transport.TransportProtos.ValidateDeviceCredentialsResponseMsg;
import org.thingsboard.server.gen.transport.TransportProtos.ValidateDeviceLwM2MCredentialsRequestMsg;
import org.thingsboard.server.gen.transport.TransportProtos.ValidateDeviceTokenRequestMsg;
import org.thingsboard.server.gen.transport.TransportProtos.ValidateDeviceX509CertRequestMsg;
import org.thingsboard.server.queue.common.TbProtoQueueMsg;
import org.thingsboard.server.queue.util.TbCoreComponent;
import org.thingsboard.server.service.apiusage.TbApiUsageStateService;
import org.thingsboard.server.service.profile.TbDeviceProfileCache;
import org.thingsboard.server.service.security.permission.OwnersCacheService;

import java.security.cert.CertificateException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.thingsboard.server.common.data.group.EntityGroup.SPARKLING_AUTOGENERATED_GROUP_DESCRIPTION;
import static org.thingsboard.server.service.transport.BasicCredentialsValidationResult.PASSWORD_MISMATCH;
import static org.thingsboard.server.service.transport.BasicCredentialsValidationResult.VALID;
import static org.thingsboard.server.transport.mqtt.util.sparkplug.SparkplugTopicService.DEVICE_NAME_SPLIT_SEPARATOR;

/**
 * Created by ashvayka on 05.10.18.
 */
@Slf4j
@Service
@TbCoreComponent
@RequiredArgsConstructor
public class DefaultTransportApiService implements TransportApiService {

    private static final Pattern X509_CERTIFICATE_TRIM_CHAIN_PATTERN = Pattern.compile("-----BEGIN CERTIFICATE-----\\s*.*?\\s*-----END CERTIFICATE-----");

    private final TbDeviceProfileCache deviceProfileCache;
    private final TbTenantProfileCache tenantProfileCache;
    private final TbApiUsageStateService apiUsageStateService;
    private final DeviceService deviceService;
    private final DeviceProfileService deviceProfileService;
    private final RelationService relationService;
    private final DeviceCredentialsService deviceCredentialsService;
    private final DeviceCertificateRevocationService deviceCertificateRevocationService;
    private final TbClusterService tbClusterService;
    private final DeviceProvisionService deviceProvisionService;
    private final ResourceService resourceService;
    private final OtaPackageService otaPackageService;
    private final OtaPackageDataCache otaPackageDataCache;
    private final QueueService queueService;
    private final EntityGroupService entityGroupService;
    private final CustomerService customerService;
    private final OwnersCacheService ownersCacheService;
    public static final String GATEWAY_CREATED_RELATION = "Created";

    private final ConcurrentMap<String, ReentrantLock> deviceCreationLocks = new ConcurrentReferenceHashMap<>(16, ConcurrentReferenceHashMap.ReferenceType.WEAK);
    private final Cache<DeviceId, Boolean> deniedGatewaysLogged = CacheBuilder.newBuilder().expireAfterWrite(1, TimeUnit.MINUTES).maximumSize(10000).build();

    @Value("${queue.transport_api.max_core_handler_threads:16}")
    private int maxCoreHandlerThreads;

    ListeningExecutorService handlerExecutor;

    private static boolean checkIsMqttCredentials(DeviceCredentials credentials) {
        return credentials != null && DeviceCredentialsType.MQTT_BASIC.equals(credentials.getCredentialsType());
    }

    @PostConstruct
    public void init() {
        handlerExecutor = MoreExecutors.listeningDecorator(ThingsBoardExecutors.newWorkStealingPool(maxCoreHandlerThreads, "transport-api-service-core-handler"));
    }

    @PreDestroy
    public void destroy() {
        if (handlerExecutor != null) {
            handlerExecutor.shutdownNow();
        }
    }

    @Override
    public ListenableFuture<TbProtoQueueMsg<TransportApiResponseMsg>> handle(TbProtoQueueMsg<TransportApiRequestMsg> tbProtoQueueMsg) {
        TransportApiRequestMsg transportApiRequestMsg = tbProtoQueueMsg.getValue();
        return handlerExecutor.submit(() -> {
            TransportApiResponseMsg result = handle(transportApiRequestMsg);
            return new TbProtoQueueMsg<>(tbProtoQueueMsg.getKey(), result, tbProtoQueueMsg.getHeaders());
        });
    }

    private TransportApiResponseMsg handle(TransportApiRequestMsg transportApiRequestMsg) {
        if (transportApiRequestMsg.hasValidateTokenRequestMsg()) {
            ValidateDeviceTokenRequestMsg msg = transportApiRequestMsg.getValidateTokenRequestMsg();
            final String token = msg.getToken();
            return validateCredentials(token, DeviceCredentialsType.ACCESS_TOKEN);
        } else if (transportApiRequestMsg.hasValidateBasicMqttCredRequestMsg()) {
            TransportProtos.ValidateBasicMqttCredRequestMsg msg = transportApiRequestMsg.getValidateBasicMqttCredRequestMsg();
            return validateCredentials(msg);
        } else if (transportApiRequestMsg.hasValidateX509CertRequestMsg()) {
            ValidateDeviceX509CertRequestMsg msg = transportApiRequestMsg.getValidateX509CertRequestMsg();
            final String hash = msg.getHash();
            return validateX509Credentials(hash);
        } else if (transportApiRequestMsg.hasValidateOrCreateX509CertRequestMsg()) {
            TransportProtos.ValidateOrCreateDeviceX509CertRequestMsg msg = transportApiRequestMsg.getValidateOrCreateX509CertRequestMsg();
            final String certChain = msg.getCertificateChain();
            return validateOrCreateDeviceX509Certificate(certChain, msg.getSkipValidityCheck());
        } else if (transportApiRequestMsg.hasGetOrCreateDeviceRequestMsg()) {
            return handle(transportApiRequestMsg.getGetOrCreateDeviceRequestMsg());
        } else if (transportApiRequestMsg.hasEntityProfileRequestMsg()) {
            return handle(transportApiRequestMsg.getEntityProfileRequestMsg());
        } else if (transportApiRequestMsg.hasLwM2MRequestMsg()) {
            return handle(transportApiRequestMsg.getLwM2MRequestMsg());
        } else if (transportApiRequestMsg.hasValidateDeviceLwM2MCredentialsRequestMsg()) {
            ValidateDeviceLwM2MCredentialsRequestMsg msg = transportApiRequestMsg.getValidateDeviceLwM2MCredentialsRequestMsg();
            final String credentialsId = msg.getCredentialsId();
            return validateCredentials(credentialsId, DeviceCredentialsType.LWM2M_CREDENTIALS, msg.hasCertificateTbsHash() ? msg.getCertificateTbsHash() : null);
        } else if (transportApiRequestMsg.hasProvisionDeviceRequestMsg()) {
            return handle(transportApiRequestMsg.getProvisionDeviceRequestMsg());
        } else if (transportApiRequestMsg.hasResourceRequestMsg()) {
            return handle(transportApiRequestMsg.getResourceRequestMsg());
        } else if (transportApiRequestMsg.hasSnmpDevicesRequestMsg()) {
            return handle(transportApiRequestMsg.getSnmpDevicesRequestMsg());
        } else if (transportApiRequestMsg.hasDeviceRequestMsg()) {
            return handle(transportApiRequestMsg.getDeviceRequestMsg());
        } else if (transportApiRequestMsg.hasDeviceCredentialsRequestMsg()) {
            return handle(transportApiRequestMsg.getDeviceCredentialsRequestMsg());
        } else if (transportApiRequestMsg.hasOtaPackageRequestMsg()) {
            return handle(transportApiRequestMsg.getOtaPackageRequestMsg());
        } else if (transportApiRequestMsg.hasGetAllQueueRoutingInfoRequestMsg()) {
            return handle(transportApiRequestMsg.getGetAllQueueRoutingInfoRequestMsg());
        }
        return getEmptyTransportApiResponse();
    }

    private TransportApiResponseMsg validateCredentials(String credentialsId, DeviceCredentialsType credentialsType) {
        return validateCredentials(credentialsId, credentialsType, null);
    }

    private TransportApiResponseMsg validateCredentials(String credentialsId, DeviceCredentialsType credentialsType, String certificateTbsHash) {
        DeviceCredentials credentials = deviceCredentialsService.findDeviceCredentialsByCredentialsId(credentialsId);
        if (credentials != null && credentials.getCredentialsType() == credentialsType) {
            return getDeviceInfo(credentials, certificateTbsHash);
        } else {
            return getEmptyTransportApiResponse();
        }
    }

    private TransportApiResponseMsg validateX509Credentials(String credentialsId) {
        DeviceCredentials credentials = deviceCredentialsService.findDeviceCredentialsByCredentialsId(credentialsId);
        if (credentials == null || credentials.getCredentialsType() != DeviceCredentialsType.X509_CERTIFICATE) {
            return getEmptyTransportApiResponse();
        }
        String certificateTbsHash = getCertificateTbsHash(credentials.getCredentialsValue());
        if (certificateTbsHash == null) {
            log.debug("[{}] Rejected X.509 credentials with an invalid certificate", credentials.getDeviceId());
            return getEmptyTransportApiResponse();
        }
        return getDeviceInfo(credentials, certificateTbsHash);
    }

    private static String getCertificateTbsHash(String certificateValue) {
        try {
            return StringUtils.isEmpty(certificateValue) ? null : EncryptionUtil.getCertificateTbsHash(certificateValue);
        } catch (CertificateException e) {
            return null;
        }
    }

    private TransportApiResponseMsg validateCredentials(TransportProtos.ValidateBasicMqttCredRequestMsg mqtt) {
        DeviceCredentials credentials;
        if (StringUtils.isEmpty(mqtt.getUserName())) {
            credentials = checkMqttCredentials(mqtt, EncryptionUtil.getSha3Hash(mqtt.getClientId()));
            if (credentials != null) {
                return getDeviceInfo(credentials);
            } else {
                return getEmptyTransportApiResponse();
            }
        } else {
            credentials = deviceCredentialsService.findDeviceCredentialsByCredentialsId(
                    EncryptionUtil.getSha3Hash("|", mqtt.getClientId(), mqtt.getUserName()));
            if (checkIsMqttCredentials(credentials)) {
                var validationResult = validateMqttCredentials(mqtt, credentials);
                if (VALID.equals(validationResult)) {
                    return getDeviceInfo(credentials);
                } else if (PASSWORD_MISMATCH.equals(validationResult)) {
                    return getEmptyTransportApiResponse();
                } else {
                    return validateUserNameCredentials(mqtt);
                }
            } else {
                return validateUserNameCredentials(mqtt);
            }
        }
    }

    protected TransportApiResponseMsg validateOrCreateDeviceX509Certificate(String certificateChain, boolean skipValidityCheck) {
        List<String> chain = X509_CERTIFICATE_TRIM_CHAIN_PATTERN.matcher(certificateChain).results().map(match ->
                EncryptionUtil.certTrimNewLines(match.group())).collect(Collectors.toList());
        if (chain.isEmpty()) {
            return getEmptyTransportApiResponse();
        }
        String deviceCertificateHash = EncryptionUtil.getSha3Hash(chain.get(0));
        String deviceCertificateTbsHash = getCertificateTbsHash(chain.get(0));
        if (deviceCertificateTbsHash == null) {
            log.debug("Rejected certificate chain with an invalid device certificate");
            return getEmptyTransportApiResponse();
        }
        for (int i = 0; i < chain.size(); i++) {
            String certificateValue = chain.get(i);
            String certificateHash = EncryptionUtil.getSha3Hash(certificateValue);
            // Only the leaf: the client proves it holds the leaf's private key, not the keys of the CAs in the chain
            if (certificateHash.equals(deviceCertificateHash)) {
                DeviceCredentials credentials = deviceCredentialsService.findDeviceCredentialsByCredentialsId(certificateHash);
                if (credentials != null && DeviceCredentialsType.X509_CERTIFICATE.equals(credentials.getCredentialsType())) {
                    return getDeviceInfo(credentials, deviceCertificateTbsHash);
                }
            }
            DeviceProfile deviceProfile = deviceProfileService.findDeviceProfileByProvisionDeviceKey(certificateHash);
            if (deviceProfile != null && DeviceProfileProvisionType.X509_CERTIFICATE_CHAIN.equals(deviceProfile.getProvisionType())) {
                // Before provisioning, which would bind the revoked certificate to a device or create one for it
                if (hasRevokedCertificate(deviceProfile.getTenantId(), chain.subList(0, Math.max(i, 1)))) {
                    log.debug("[{}][{}] Rejected revoked device certificate [{}]", deviceProfile.getTenantId(), deviceProfile.getId(), deviceCertificateHash);
                    return getEmptyTransportApiResponse();
                }
                if (!skipValidityCheck && hasExpiredCertificate(chain.subList(1, Math.max(i, 1)))) {
                    log.debug("[{}][{}] Rejected certificate chain with an expired certificate [{}]", deviceProfile.getTenantId(), deviceProfile.getId(), deviceCertificateHash);
                    return getEmptyTransportApiResponse();
                }
                String updatedDeviceProvisionSecret = chain.get(0);
                ProvisionRequest provisionRequest = createProvisionRequest(updatedDeviceProvisionSecret);
                try {
                    ProvisionResponse provisionResponse = deviceProvisionService.provisionDeviceViaX509Chain(deviceProfile, provisionRequest);
                    if (ProvisionResponseStatus.SUCCESS.equals(provisionResponse.getResponseStatus())) {
                        return getDeviceInfo(provisionResponse.getDeviceCredentials(), deviceCertificateTbsHash);
                    }
                } catch (ProvisionFailedException e) {
                    log.debug("[{}][{}] Failed to provision device with cert chain: {}", deviceProfile.getTenantId(), deviceProfile.getId(), provisionRequest, e);
                    return getEmptyTransportApiResponse();
                }
            } else if (deviceProfile != null) {
                log.warn("[{}][{}] Device Profile provision configuration mismatched: expected {}, actual {}", deviceProfile.getTenantId(), deviceProfile.getId(), DeviceProfileProvisionType.X509_CERTIFICATE_CHAIN, deviceProfile.getProvisionType());
            }
        }
        return getEmptyTransportApiResponse();
    }

    // The device certificate and the certificates between it and the one of the profile
    private boolean hasRevokedCertificate(TenantId tenantId, List<String> certificates) {
        for (String certificateValue : certificates) {
            String certificateTbsHash = getCertificateTbsHash(certificateValue);
            if (certificateTbsHash == null || deviceCertificateRevocationService.isRevoked(tenantId, certificateTbsHash)) {
                return true;
            }
        }
        return false;
    }

    // The certificates between the device certificate and the one of the profile
    private static boolean hasExpiredCertificate(List<String> certificates) {
        for (String certificateValue : certificates) {
            try {
                EncryptionUtil.readCertificate(certificateValue).checkValidity();
            } catch (CertificateException e) {
                return true;
            }
        }
        return false;
    }

    private TransportApiResponseMsg validateUserNameCredentials(TransportProtos.ValidateBasicMqttCredRequestMsg mqtt) {
        DeviceCredentials credentials = deviceCredentialsService.findDeviceCredentialsByCredentialsId(mqtt.getUserName());
        if (credentials != null) {
            switch (credentials.getCredentialsType()) {
                case ACCESS_TOKEN:
                    return getDeviceInfo(credentials);
                case MQTT_BASIC:
                    if (VALID.equals(validateMqttCredentials(mqtt, credentials))) {
                        return getDeviceInfo(credentials);
                    } else {
                        return getEmptyTransportApiResponse();
                    }
            }
        }
        return getEmptyTransportApiResponse();
    }

    private DeviceCredentials checkMqttCredentials(TransportProtos.ValidateBasicMqttCredRequestMsg clientCred, String credId) {
        return checkMqttCredentials(clientCred, deviceCredentialsService.findDeviceCredentialsByCredentialsId(credId));
    }

    private DeviceCredentials checkMqttCredentials(TransportProtos.ValidateBasicMqttCredRequestMsg clientCred, DeviceCredentials deviceCredentials) {
        if (deviceCredentials != null && deviceCredentials.getCredentialsType() == DeviceCredentialsType.MQTT_BASIC) {
            if (VALID.equals(validateMqttCredentials(clientCred, deviceCredentials))) {
                return deviceCredentials;
            }
        }
        return null;
    }

    private BasicCredentialsValidationResult validateMqttCredentials(TransportProtos.ValidateBasicMqttCredRequestMsg clientCred, DeviceCredentials deviceCredentials) {
        BasicMqttCredentials dbCred = JacksonUtil.fromString(deviceCredentials.getCredentialsValue(), BasicMqttCredentials.class);
        if (!StringUtils.isEmpty(dbCred.getClientId()) && !dbCred.getClientId().equals(clientCred.getClientId())) {
            return BasicCredentialsValidationResult.HASH_MISMATCH;
        }
        if (!StringUtils.isEmpty(dbCred.getUserName()) && !dbCred.getUserName().equals(clientCred.getUserName())) {
            return BasicCredentialsValidationResult.HASH_MISMATCH;
        }
        if (!StringUtils.isEmpty(dbCred.getPassword())) {
            if (StringUtils.isEmpty(clientCred.getPassword())) {
                return BasicCredentialsValidationResult.PASSWORD_MISMATCH;
            } else {
                return dbCred.getPassword().equals(clientCred.getPassword()) ? VALID : BasicCredentialsValidationResult.PASSWORD_MISMATCH;
            }
        }
        return VALID;
    }

    private TransportApiResponseMsg handle(GetOrCreateDeviceFromGatewayRequestMsg requestMsg) {
        DeviceId gatewayId = toDeviceId(requestMsg);
        Device gateway = deviceService.findDeviceById(TenantId.SYS_TENANT_ID, gatewayId);
        String deviceName = requestMsg.getDeviceName();
        if (gateway == null) {
            log.debug("[{}] Gateway not found, device [{}] is not allowed", gatewayId, deviceName);
            return gatewayDeviceAccessDenied();
        }
        Lock lock = deviceCreationLocks.computeIfAbsent(deviceName, k -> new ReentrantLock());
        lock.lock();
        try {
            Device device = findOrCreateDevice(requestMsg, gateway, gatewayId);
            if (device == null) {
                return gatewayDeviceAccessDenied();
            }
            updateLastConnectedGateway(device, gatewayId);
            return buildResponse(device);
        } catch (JsonProcessingException e) {
            log.warn("[{}] Failed to process device [{}]", gatewayId, deviceName, e);
            throw new RuntimeException(e);
        } catch (EntitiesLimitExceededException e) {
            return buildLimitErrorResponse(e, gatewayId);
        } finally {
            lock.unlock();
        }
    }

    private boolean isGatewayAllowedToAccessDevice(Device gateway, Device device) {
        if (gateway.getId().equals(device.getId())) {
            return true;
        }
        CustomerId gatewayCustomerId = gateway.getCustomerId();
        boolean tenantGateway = gatewayCustomerId == null || gatewayCustomerId.isNullUid();
        if (!tenantGateway && ownersCacheService.getOwners(device.getTenantId(), device.getId(), device).contains(gatewayCustomerId)) {
            return true;
        }
        // Keeps devices that tenant gateways served before this check, when no Created relation was required
        if (tenantGateway && isLastConnectedGateway(gateway, device)) {
            return true;
        }
        return relationService.checkRelation(gateway.getTenantId(), gateway.getId(), device.getId(), GATEWAY_CREATED_RELATION, RelationTypeGroup.COMMON);
    }

    private boolean isLastConnectedGateway(Device gateway, Device device) {
        JsonNode additionalInfo = device.getAdditionalInfo();
        return additionalInfo != null && additionalInfo.has(DataConstants.LAST_CONNECTED_GATEWAY)
                && gateway.getId().toString().equals(additionalInfo.get(DataConstants.LAST_CONNECTED_GATEWAY).asText());
    }

    private void logGatewayDeviceAccessDenied(Device gateway, Device device) {
        if (deniedGatewaysLogged.asMap().putIfAbsent(gateway.getId(), Boolean.TRUE) == null) {
            log.warn("[{}][{}] Gateway [{}] is not allowed to access device [{}][{}]. Further denials for this gateway are logged on debug level for 1 minute",
                    gateway.getTenantId(), gateway.getId(), gateway.getName(), device.getId(), device.getName());
        } else {
            log.debug("[{}][{}] Gateway [{}] is not allowed to access device [{}][{}]",
                    gateway.getTenantId(), gateway.getId(), gateway.getName(), device.getId(), device.getName());
        }
    }

    private TransportApiResponseMsg gatewayDeviceAccessDenied() {
        return TransportApiResponseMsg.newBuilder()
                .setGetOrCreateDeviceResponseMsg(GetOrCreateDeviceFromGatewayResponseMsg.newBuilder()
                        .setError(TransportProtos.TransportApiRequestErrorCode.GATEWAY_DEVICE_ACCESS_DENIED))
                .build();
    }

    private DeviceId toDeviceId(GetOrCreateDeviceFromGatewayRequestMsg requestMsg) {
        return new DeviceId(new UUID(
                requestMsg.getGatewayIdMSB(),
                requestMsg.getGatewayIdLSB()
        ));
    }

    // Returns null when the gateway is not allowed to access the existing device
    private Device findOrCreateDevice(GetOrCreateDeviceFromGatewayRequestMsg requestMsg,
                                      Device gateway,
                                      DeviceId gatewayId) throws JsonProcessingException {
        TenantId tenantId = gateway.getTenantId();
        String deviceName = requestMsg.getDeviceName();
        Device device = deviceService.findDeviceByTenantIdAndName(tenantId, deviceName);
        if (device != null) {
            if (isGatewayAllowedToAccessDevice(gateway, device)) {
                return device;
            }
            logGatewayDeviceAccessDenied(gateway, device);
            return null;
        }
        String[] topicPath = requestMsg.getDeviceName().split(DEVICE_NAME_SPLIT_SEPARATOR);
        device = tryRenameSparkplugDevice(requestMsg, gateway, topicPath);
        if (device != null) {
            return device;
        }
        device = createNewDevice(requestMsg, gateway, gatewayId, topicPath);
        pushCreatedEvent(device, gateway);
        return device;
    }

    private Device tryRenameSparkplugDevice(GetOrCreateDeviceFromGatewayRequestMsg requestMsg, Device gateway, String[] topicPath) {
        if (!requestMsg.getIsSparkplug()) {
            return null;
        }

        if (topicPath.length != 3) {
            return null;
        }

        String deviceId = topicPath[2];
        Device existingDevice = deviceService.findDeviceByTenantIdAndName(gateway.getTenantId(), deviceId);

        if (existingDevice == null) {
            return null;
        }

        // Security check: verify that the device was created by this gateway
        boolean isRelated = false;

            // Security check: verify that the device was originally created by this gateway
            isRelated = relationService.checkRelation(
                    gateway.getTenantId(),
                    gateway.getId(),
                    existingDevice.getId(),
                    GATEWAY_CREATED_RELATION,
                    RelationTypeGroup.COMMON
            );

        if (!isRelated) {
            log.debug("[{}] Device [{}] exists but is not related to gateway. " +
                            "Skipping rename and allowing creation of Sparkplug device [{}].",
                    gateway.getId(),
                    existingDevice.getId(),
                    requestMsg.getDeviceName());

            return null;
        }

        // Logic for renaming the device if it's related and no naming conflicts exist
        boolean changed = false;
        String newName = requestMsg.getDeviceName();
        if (!newName.equals(existingDevice.getName())) {
            existingDevice.setName(newName);

            if (StringUtils.isEmpty(existingDevice.getLabel())) {
                existingDevice.setLabel(deviceId);
            }

            changed = true;
        }

        return changed ? deviceService.saveDevice(existingDevice) : existingDevice;
    }

    private Device createNewDevice(GetOrCreateDeviceFromGatewayRequestMsg requestMsg,
                                   Device gateway,
                                   DeviceId gatewayId,  String[] topicPath) {
        TenantId tenantId = gateway.getTenantId();
        Device device = new Device();
        device.setTenantId(tenantId);
        device.setName(requestMsg.getDeviceName());
        if (requestMsg.getIsSparkplug() && topicPath.length == 3) {
            device.setLabel(topicPath[2]);
        }
        device.setType(requestMsg.getDeviceType());
        device.setCustomerId(gateway.getCustomerId());
        DeviceProfile profile =
                deviceProfileCache.findOrCreateDeviceProfile(tenantId, requestMsg.getDeviceType());
        device.setDeviceProfileId(profile.getId());
        ObjectNode additionalInfo = JacksonUtil.newObjectNode();
        additionalInfo.put(DataConstants.LAST_CONNECTED_GATEWAY, gatewayId.toString());
        device.setAdditionalInfo(additionalInfo);
        device = deviceService.saveDevice(device);
        if (StringUtils.isNotBlank(requestMsg.getEntityGroup())) {
            Customer customer = customerService.findCustomerById(tenantId, gateway.getCustomerId());
            String description = SPARKLING_AUTOGENERATED_GROUP_DESCRIPTION;
            EntityGroup groupSparkplugDevice;
            if (customer != null) {
                groupSparkplugDevice = entityGroupService.findOrCreateEntityGroup(tenantId, gateway.getCustomerId(), EntityType.DEVICE, requestMsg.getEntityGroup(), description, null);
            } else {
                groupSparkplugDevice = entityGroupService.findOrCreateEntityGroup(tenantId, tenantId, EntityType.DEVICE, requestMsg.getEntityGroup(), description, null);
            }
            entityGroupService.addEntityToEntityGroup(tenantId, groupSparkplugDevice.getId(), device.getId());
        }
        relationService.saveRelation(
                tenantId,
                new EntityRelation(gateway.getId(), device.getId(), GATEWAY_CREATED_RELATION)
        );
        return device;
    }

    private void updateLastConnectedGateway(Device device, DeviceId gatewayId) {
        String gatewayIdStr = gatewayId.toString();
        JsonNode info = device.getAdditionalInfo();
        ObjectNode objectNode = (info instanceof ObjectNode)
                ? (ObjectNode) info
                : JacksonUtil.newObjectNode();
        if (!objectNode.has(DataConstants.LAST_CONNECTED_GATEWAY)
                || !gatewayIdStr.equals(objectNode.get(DataConstants.LAST_CONNECTED_GATEWAY).asText())) {
            objectNode.put(DataConstants.LAST_CONNECTED_GATEWAY, gatewayIdStr);
            device.setAdditionalInfo(objectNode);
            deviceService.saveDevice(device);
        }
    }

    private void pushCreatedEvent(Device device, Device gateway) {
        TenantId tenantId = gateway.getTenantId();
        CustomerId customerId = gateway.getCustomerId();
        TbMsgMetaData metaData = new TbMsgMetaData();
        metaData.putValue("gatewayId", gateway.getId().toString());
        if (customerId != null && !customerId.isNullUid()) {
            metaData.putValue("customerId", customerId.toString());
        }
        JsonNode entityNode = JacksonUtil.valueToTree(device);
        TbMsg msg = TbMsg.newMsg()
                .type(TbMsgType.ENTITY_CREATED)
                .originator(device.getId())
                .customerId(customerId)
                .copyMetaData(metaData)
                .dataType(TbMsgDataType.JSON)
                .data(JacksonUtil.toString(entityNode))
                .build();
        tbClusterService.pushMsgToRuleEngine(tenantId, device.getId(), msg, null);
    }

    private TransportApiResponseMsg buildResponse(Device device) throws JsonProcessingException {
        GetOrCreateDeviceFromGatewayResponseMsg.Builder builder =
                GetOrCreateDeviceFromGatewayResponseMsg.newBuilder()
                        .setDeviceInfo(ProtoUtils.toDeviceInfoProto(device));
        DeviceProfile profile =
                deviceProfileCache.get(device.getTenantId(), device.getDeviceProfileId());
        if (profile != null) {
            builder.setDeviceProfile(ProtoUtils.toProto(profile));
        }
        return TransportApiResponseMsg.newBuilder()
                .setGetOrCreateDeviceResponseMsg(builder.build())
                .build();
    }

    private TransportApiResponseMsg buildLimitErrorResponse(EntitiesLimitExceededException e,
                                                            DeviceId gatewayId) {
        log.warn("[{}][{}] API limit exception: [{}]",
                e.getTenantId(), gatewayId, e.getMessage());
        return TransportApiResponseMsg.newBuilder()
                .setGetOrCreateDeviceResponseMsg(
                        GetOrCreateDeviceFromGatewayResponseMsg.newBuilder()
                                .setError(TransportProtos.TransportApiRequestErrorCode.ENTITY_LIMIT)
                )
                .build();
    }

    private TransportApiResponseMsg handle(ProvisionDeviceRequestMsg requestMsg) {
        ProvisionResponse provisionResponse;
        try {
            provisionResponse = deviceProvisionService.provisionDevice(
                    new ProvisionRequest(
                            requestMsg.getDeviceName(),
                            requestMsg.getCredentialsType() != null ? DeviceCredentialsType.valueOf(requestMsg.getCredentialsType().name()) : null,
                            new ProvisionDeviceCredentialsData(requestMsg.getCredentialsDataProto().getValidateDeviceTokenRequestMsg().getToken(),
                                    requestMsg.getCredentialsDataProto().getValidateBasicMqttCredRequestMsg().getClientId(),
                                    requestMsg.getCredentialsDataProto().getValidateBasicMqttCredRequestMsg().getUserName(),
                                    requestMsg.getCredentialsDataProto().getValidateBasicMqttCredRequestMsg().getPassword(),
                                    requestMsg.getCredentialsDataProto().getValidateDeviceX509CertRequestMsg().getHash()),
                            new ProvisionDeviceProfileCredentials(
                                    requestMsg.getProvisionDeviceCredentialsMsg().getProvisionDeviceKey(),
                                    requestMsg.getProvisionDeviceCredentialsMsg().getProvisionDeviceSecret()),
                            requestMsg.getGateway()));
        } catch (ProvisionFailedException e) {
            return getTransportApiResponseMsg(new DeviceCredentials(), TransportProtos.ResponseStatus.valueOf(e.getMessage()));
        }
        return getTransportApiResponseMsg(provisionResponse.getDeviceCredentials(), TransportProtos.ResponseStatus.SUCCESS);
    }

    private TransportApiResponseMsg getTransportApiResponseMsg(DeviceCredentials deviceCredentials, TransportProtos.ResponseStatus status) {
        if (!status.equals(TransportProtos.ResponseStatus.SUCCESS)) {
            return TransportApiResponseMsg.newBuilder().setProvisionDeviceResponseMsg(TransportProtos.ProvisionDeviceResponseMsg.newBuilder().setStatus(status).build()).build();
        }
        TransportProtos.ProvisionDeviceResponseMsg.Builder provisionResponse = TransportProtos.ProvisionDeviceResponseMsg.newBuilder()
                .setCredentialsType(TransportProtos.CredentialsType.valueOf(deviceCredentials.getCredentialsType().name()))
                .setStatus(status);
        switch (deviceCredentials.getCredentialsType()) {
            case ACCESS_TOKEN:
                provisionResponse.setCredentialsValue(deviceCredentials.getCredentialsId());
                break;
            case MQTT_BASIC:
            case X509_CERTIFICATE:
            case LWM2M_CREDENTIALS:
                provisionResponse.setCredentialsValue(deviceCredentials.getCredentialsValue());
                break;
        }

        return TransportApiResponseMsg.newBuilder()
                .setProvisionDeviceResponseMsg(provisionResponse.build())
                .build();
    }

    private TransportApiResponseMsg handle(GetEntityProfileRequestMsg requestMsg) {
        EntityType entityType = EntityType.valueOf(requestMsg.getEntityType());
        UUID entityUuid = new UUID(requestMsg.getEntityIdMSB(), requestMsg.getEntityIdLSB());
        GetEntityProfileResponseMsg.Builder builder = GetEntityProfileResponseMsg.newBuilder();
        if (entityType.equals(EntityType.DEVICE_PROFILE)) {
            DeviceProfileId deviceProfileId = new DeviceProfileId(entityUuid);
            DeviceProfile deviceProfile = deviceProfileCache.find(deviceProfileId);
            builder.setDeviceProfile(ProtoUtils.toProto(deviceProfile));
        } else if (entityType.equals(EntityType.TENANT)) {
            TenantId tenantId = TenantId.fromUUID(entityUuid);
            TenantProfile tenantProfile = tenantProfileCache.get(tenantId);
            ApiUsageState state = apiUsageStateService.getApiUsageState(tenantId);
            builder.setTenantProfile(ProtoUtils.toProto(tenantProfile));
            builder.setApiState(ProtoUtils.toProto(state));
        } else {
            throw new RuntimeException("Invalid entity profile request: " + entityType);
        }
        return TransportApiResponseMsg.newBuilder().setEntityProfileResponseMsg(builder).build();
    }

    private TransportApiResponseMsg handle(GetDeviceRequestMsg requestMsg) {
        DeviceId deviceId = new DeviceId(new UUID(requestMsg.getDeviceIdMSB(), requestMsg.getDeviceIdLSB()));
        Device device = deviceService.findDeviceById(TenantId.SYS_TENANT_ID, deviceId);

        TransportApiResponseMsg responseMsg;
        if (device != null) {
            UUID deviceProfileId = device.getDeviceProfileId().getId();
            responseMsg = TransportApiResponseMsg.newBuilder()
                    .setDeviceResponseMsg(TransportProtos.GetDeviceResponseMsg.newBuilder()
                            .setDeviceProfileIdMSB(deviceProfileId.getMostSignificantBits())
                            .setDeviceProfileIdLSB(deviceProfileId.getLeastSignificantBits())
                            .setDeviceTransportConfiguration(ByteString.copyFrom(
                                    JacksonUtil.writeValueAsBytes(device.getDeviceData().getTransportConfiguration())
                            )))
                    .build();
        } else {
            responseMsg = TransportApiResponseMsg.getDefaultInstance();
        }
        return responseMsg;
    }

    private TransportApiResponseMsg handle(GetDeviceCredentialsRequestMsg requestMsg) {
        DeviceId deviceId = new DeviceId(new UUID(requestMsg.getDeviceIdMSB(), requestMsg.getDeviceIdLSB()));
        DeviceCredentials deviceCredentials = deviceCredentialsService.findDeviceCredentialsByDeviceId(TenantId.SYS_TENANT_ID, deviceId);

        return TransportApiResponseMsg.newBuilder()
                .setDeviceCredentialsResponseMsg(TransportProtos.GetDeviceCredentialsResponseMsg.newBuilder()
                        .setDeviceCredentialsData(ProtoUtils.toProto(deviceCredentials)))
                .build();
    }

    private TransportApiResponseMsg handle(GetResourceRequestMsg requestMsg) {
        TenantId tenantId = TenantId.fromUUID(new UUID(requestMsg.getTenantIdMSB(), requestMsg.getTenantIdLSB()));
        ResourceType resourceType = ResourceType.valueOf(requestMsg.getResourceType());
        String resourceKey = requestMsg.getResourceKey();
        TransportProtos.GetResourceResponseMsg.Builder builder = TransportProtos.GetResourceResponseMsg.newBuilder();
        TbResource resource = resourceService.findResourceByTenantIdAndKey(tenantId, resourceType, resourceKey);

        if (resource == null && !tenantId.equals(TenantId.SYS_TENANT_ID)) {
            resource = resourceService.findResourceByTenantIdAndKey(TenantId.SYS_TENANT_ID, resourceType, resourceKey);
        }

        if (resource != null) {
            builder.setResource(ProtoUtils.toProto(resource));
        }

        return TransportApiResponseMsg.newBuilder().setResourceResponseMsg(builder).build();
    }

    private TransportApiResponseMsg handle(GetSnmpDevicesRequestMsg requestMsg) {
        PageLink pageLink = new PageLink(requestMsg.getPageSize(), requestMsg.getPage());
        PageData<UUID> result = deviceService.findDevicesIdsByDeviceProfileTransportType(DeviceTransportType.SNMP, pageLink);

        GetSnmpDevicesResponseMsg responseMsg = GetSnmpDevicesResponseMsg.newBuilder()
                .addAllIds(result.getData().stream()
                        .map(UUID::toString)
                        .collect(Collectors.toList()))
                .setHasNextPage(result.hasNext())
                .build();

        return TransportApiResponseMsg.newBuilder()
                .setSnmpDevicesResponseMsg(responseMsg)
                .build();
    }

    TransportApiResponseMsg getDeviceInfo(DeviceCredentials credentials) {
        return getDeviceInfo(credentials, null);
    }

    TransportApiResponseMsg getDeviceInfo(DeviceCredentials credentials, String certificateTbsHash) {
        Device device = deviceService.findDeviceById(TenantId.SYS_TENANT_ID, credentials.getDeviceId());
        if (device == null) {
            log.trace("[{}] Failed to lookup device by id", credentials.getDeviceId());
            return getEmptyTransportApiResponse();
        }
        if (certificateTbsHash != null && deviceCertificateRevocationService.isRevoked(device.getTenantId(), certificateTbsHash)) {
            log.debug("[{}][{}] Rejected revoked device certificate [{}]", device.getTenantId(), device.getId(), certificateTbsHash);
            return getEmptyTransportApiResponse();
        }
        try {
            ValidateDeviceCredentialsResponseMsg.Builder builder = ValidateDeviceCredentialsResponseMsg.newBuilder();
            builder.setDeviceInfo(ProtoUtils.toDeviceInfoProto(device));
            DeviceProfile deviceProfile = deviceProfileCache.get(device.getTenantId(), device.getDeviceProfileId());
            if (deviceProfile != null) {
                builder.setDeviceProfile(ProtoUtils.toProto(deviceProfile));
            } else {
                log.warn("[{}] Failed to find device profile [{}] for device. ", device.getId(), device.getDeviceProfileId());
            }
            if (!StringUtils.isEmpty(credentials.getCredentialsValue())) {
                builder.setCredentialsBody(credentials.getCredentialsValue());
            }
            return TransportApiResponseMsg.newBuilder()
                    .setValidateCredResponseMsg(builder.build()).build();
        } catch (JsonProcessingException e) {
            log.warn("[{}] Failed to lookup device by id", credentials.getDeviceId(), e);
            return getEmptyTransportApiResponse();
        }
    }

    private TransportApiResponseMsg getEmptyTransportApiResponse() {
        return TransportApiResponseMsg.newBuilder()
                .setValidateCredResponseMsg(ValidateDeviceCredentialsResponseMsg.getDefaultInstance()).build();
    }

    private TransportApiResponseMsg handle(TransportProtos.LwM2MRequestMsg requestMsg) {
        if (requestMsg.hasRegistrationMsg()) {
            return handleRegistration(requestMsg.getRegistrationMsg());
        } else {
            throw new RuntimeException("Not supported!");
        }
    }

    private TransportApiResponseMsg handle(TransportProtos.GetOtaPackageRequestMsg requestMsg) {
        TenantId tenantId = TenantId.fromUUID(new UUID(requestMsg.getTenantIdMSB(), requestMsg.getTenantIdLSB()));
        DeviceId deviceId = new DeviceId(new UUID(requestMsg.getDeviceIdMSB(), requestMsg.getDeviceIdLSB()));
        OtaPackageType otaPackageType = OtaPackageType.valueOf(requestMsg.getType());
        Device device = deviceService.findDeviceById(tenantId, deviceId);
        if (device == null) {
            return getEmptyTransportApiResponse();
        }

        OtaPackageInfo otaPackageInfo = otaPackageService.findOtaPackageInfoByDeviceIdAndType(deviceId, otaPackageType);

        TransportProtos.GetOtaPackageResponseMsg.Builder builder = TransportProtos.GetOtaPackageResponseMsg.newBuilder();

        if (otaPackageInfo == null) {
            builder.setResponseStatus(TransportProtos.ResponseStatus.NOT_FOUND);
        } else if (otaPackageInfo.hasUrl()) {
            builder.setResponseStatus(TransportProtos.ResponseStatus.FAILURE);
            log.trace("[{}] Can`t send OtaPackage with URL data!", otaPackageInfo.getId());
        } else {
            OtaPackageId otaPackageId = otaPackageInfo.getId();

            builder.setResponseStatus(TransportProtos.ResponseStatus.SUCCESS);
            builder.setOtaPackageIdMSB(otaPackageId.getId().getMostSignificantBits());
            builder.setOtaPackageIdLSB(otaPackageId.getId().getLeastSignificantBits());
            builder.setType(otaPackageInfo.getType().name());
            builder.setTitle(otaPackageInfo.getTitle());
            builder.setVersion(otaPackageInfo.getVersion());
            builder.setFileName(otaPackageInfo.getFileName());
            builder.setContentType(otaPackageInfo.getContentType());
            if (!otaPackageDataCache.has(otaPackageId.toString())) {
                OtaPackage otaPackage = otaPackageService.findOtaPackageById(tenantId, otaPackageId);
                otaPackageDataCache.put(otaPackageId.toString(), otaPackage.getData().array());
            }
        }

        return TransportApiResponseMsg.newBuilder()
                .setOtaPackageResponseMsg(builder.build())
                .build();
    }

    private TransportApiResponseMsg handleRegistration(TransportProtos.LwM2MRegistrationRequestMsg msg) {
        TenantId tenantId = TenantId.fromUUID(UUID.fromString(msg.getTenantId()));
        String deviceName = msg.getEndpoint();
        Lock deviceCreationLock = deviceCreationLocks.computeIfAbsent(deviceName, id -> new ReentrantLock());
        deviceCreationLock.lock();
        try {
            Device device = deviceService.findDeviceByTenantIdAndName(tenantId, deviceName);
            if (device == null) {
                device = new Device();
                device.setTenantId(tenantId);
                device.setName(deviceName);
                device.setType("LwM2M");
                device = deviceService.saveDevice(device);
            }
            TransportProtos.LwM2MRegistrationResponseMsg registrationResponseMsg =
                    TransportProtos.LwM2MRegistrationResponseMsg.newBuilder()
                            .setDeviceInfo(ProtoUtils.toDeviceInfoProto(device)).build();
            TransportProtos.LwM2MResponseMsg responseMsg = TransportProtos.LwM2MResponseMsg.newBuilder().setRegistrationMsg(registrationResponseMsg).build();
            return TransportApiResponseMsg.newBuilder().setLwM2MResponseMsg(responseMsg).build();
        } catch (JsonProcessingException e) {
            log.warn("[{}][{}] Failed to lookup device by name", tenantId, deviceName, e);
            throw new RuntimeException(e);
        } finally {
            deviceCreationLock.unlock();
        }
    }

    private TransportApiResponseMsg handle(TransportProtos.GetAllQueueRoutingInfoRequestMsg requestMsg) {
        List<Queue> queues = queueService.findAllQueues();
        return TransportApiResponseMsg.newBuilder()
                .addAllGetQueueRoutingInfoResponseMsgs(queues.stream()
                        .map(queue -> TransportProtos.GetQueueRoutingInfoResponseMsg.newBuilder()
                                .setTenantIdMSB(queue.getTenantId().getId().getMostSignificantBits())
                                .setTenantIdLSB(queue.getTenantId().getId().getLeastSignificantBits())
                                .setQueueIdMSB(queue.getId().getId().getMostSignificantBits())
                                .setQueueIdLSB(queue.getId().getId().getLeastSignificantBits())
                                .setQueueName(queue.getName())
                                .setQueueTopic(queue.getTopic())
                                .setPartitions(queue.getPartitions())
                                .setDuplicateMsgToAllPartitions(queue.isDuplicateMsgToAllPartitions())
                                .build()).collect(Collectors.toList())).build();
    }

    private ProvisionRequest createProvisionRequest(String certificateValue) {
        return new ProvisionRequest(null, DeviceCredentialsType.X509_CERTIFICATE,
                new ProvisionDeviceCredentialsData(null, null, null, null, certificateValue),
                null, null);
    }

}
