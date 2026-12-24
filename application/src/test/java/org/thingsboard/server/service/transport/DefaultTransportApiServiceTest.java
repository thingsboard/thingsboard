// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
package org.thingsboard.server.service.transport;


import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.thingsboard.common.util.JacksonUtil;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit4.SpringRunner;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.cache.ota.OtaPackageDataCache;
import org.thingsboard.server.cluster.TbClusterService;
import org.thingsboard.server.common.data.DataConstants;
import org.thingsboard.server.common.data.Device;
import org.thingsboard.server.common.data.DeviceProfile;
import org.thingsboard.server.common.data.DeviceProfileProvisionType;
import org.thingsboard.server.common.data.device.data.DefaultDeviceConfiguration;
import org.thingsboard.server.common.data.device.data.DefaultDeviceTransportConfiguration;
import org.thingsboard.server.common.data.device.data.DeviceData;
import org.thingsboard.server.common.data.device.profile.DeviceProfileData;
import org.thingsboard.server.common.data.device.profile.X509CertificateChainProvisionConfiguration;
import org.thingsboard.server.common.data.id.CustomerId;
import org.thingsboard.server.common.data.id.DeviceId;
import org.thingsboard.server.common.data.id.DeviceProfileId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.relation.EntityRelation;
import org.thingsboard.server.common.data.relation.RelationTypeGroup;
import org.thingsboard.server.common.data.security.DeviceCredentials;
import org.thingsboard.server.common.data.security.DeviceCredentialsType;
import org.thingsboard.server.common.msg.EncryptionUtil;
import org.thingsboard.server.common.msg.TbMsg;
import org.thingsboard.server.dao.customer.CustomerService;
import org.thingsboard.server.dao.device.DeviceCertificateRevocationService;
import org.thingsboard.server.dao.device.DeviceCredentialsService;
import org.thingsboard.server.dao.device.DeviceProfileService;
import org.thingsboard.server.dao.device.DeviceProvisionService;
import org.thingsboard.server.dao.device.DeviceService;
import org.thingsboard.server.dao.device.provision.ProvisionResponse;
import org.thingsboard.server.dao.device.provision.ProvisionResponseStatus;
import org.thingsboard.server.dao.group.EntityGroupService;
import org.thingsboard.server.dao.ota.OtaPackageService;
import org.thingsboard.server.dao.queue.QueueService;
import org.thingsboard.server.dao.relation.RelationService;
import org.thingsboard.server.dao.resource.ResourceService;
import org.thingsboard.server.dao.tenant.TbTenantProfileCache;
import org.thingsboard.server.gen.transport.TransportProtos;
import org.thingsboard.server.queue.common.TbProtoQueueMsg;
import org.thingsboard.server.service.apiusage.TbApiUsageStateService;
import org.thingsboard.server.service.executors.DbCallbackExecutorService;
import org.thingsboard.server.service.profile.TbDeviceProfileCache;
import org.thingsboard.server.service.security.permission.OwnersCacheService;

import java.io.IOException;
import java.security.cert.CertificateException;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.willReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Slf4j
@RunWith(SpringRunner.class)
@ContextConfiguration(classes = DefaultTransportApiServiceTest.TestConfig.class)
public class DefaultTransportApiServiceTest {

    @Configuration
    static class TestConfig {
        @Bean
        public DefaultTransportApiService defaultTransportApiService(TbDeviceProfileCache deviceProfileCache,
                                                                     TbTenantProfileCache tenantProfileCache,
                                                                     TbApiUsageStateService apiUsageStateService,
                                                                     DeviceService deviceService,
                                                                     DeviceProfileService deviceProfileService,
                                                                     RelationService relationService,
                                                                     DeviceCredentialsService deviceCredentialsService,
                                                                     DeviceCertificateRevocationService deviceCertificateRevocationService,
                                                                     TbClusterService tbClusterService,
                                                                     DeviceProvisionService deviceProvisionService,
                                                                     ResourceService resourceService,
                                                                     OtaPackageService otaPackageService,
                                                                     OtaPackageDataCache otaPackageDataCache,
                                                                     QueueService queueService,
                                                                     EntityGroupService entityGroupService,
                                                                     CustomerService customerService,
                                                                     OwnersCacheService ownersCacheService) {
            return new DefaultTransportApiService(deviceProfileCache, tenantProfileCache, apiUsageStateService,
                    deviceService, deviceProfileService, relationService, deviceCredentialsService, deviceCertificateRevocationService, tbClusterService,
                    deviceProvisionService, resourceService, otaPackageService, otaPackageDataCache, queueService,
                    entityGroupService, customerService, ownersCacheService);
        }
    }

    @MockitoBean
    protected TbDeviceProfileCache deviceProfileCache;
    @MockitoBean
    protected TbTenantProfileCache tenantProfileCache;
    @MockitoBean
    protected TbApiUsageStateService apiUsageStateService;
    @MockitoBean
    protected DeviceService deviceService;
    @MockitoBean
    protected DeviceProfileService deviceProfileService;
    @MockitoBean
    protected RelationService relationService;
    @MockitoBean
    protected DeviceCredentialsService deviceCredentialsService;
    @MockitoBean
    protected DeviceCertificateRevocationService deviceCertificateRevocationService;
    @MockitoBean
    protected DbCallbackExecutorService dbCallbackExecutorService;
    @MockitoBean
    protected TbClusterService tbClusterService;
    @MockitoBean
    protected DeviceProvisionService deviceProvisionService;
    @MockitoBean
    protected ResourceService resourceService;
    @MockitoBean
    protected OtaPackageService otaPackageService;
    @MockitoBean
    protected OtaPackageDataCache otaPackageDataCache;
    @MockitoBean
    protected QueueService queueService;
    @MockitoBean
    protected EntityGroupService groupService;
    @MockitoBean
    protected CustomerService customerService;
    @MockitoBean
    protected OwnersCacheService ownersCacheService;
    @MockitoSpyBean
    DefaultTransportApiService service;

    private static final TenantId TENANT_ID = TenantId.fromUUID(UUID.randomUUID());

    private String certificateChain;
    private String[] chain;

    @Before
    public void setUp() {

        String filePath = "src/test/resources/provision/x509ChainProvisionTest.pem";
        try {
            certificateChain = Files.readString(Paths.get(filePath));
            certificateChain = certTrimNewLinesForChainInDeviceProfile(certificateChain);
            chain = fetchLeafCertificateFromChain(certificateChain);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    @Test
    public void validateExistingDeviceByX509CertificateStrategy() {
        var device = createDevice();

        var deviceCredentials = createDeviceCredentials(chain[0], device.getId());
        when(deviceCredentialsService.findDeviceCredentialsByCredentialsId(any())).thenReturn(deviceCredentials);

        TransportProtos.TransportApiResponseMsg response = mock(TransportProtos.TransportApiResponseMsg.class);
        willReturn(response).given(service).getDeviceInfo(eq(deviceCredentials), any());

        service.validateOrCreateDeviceX509Certificate(certificateChain, false);
        verify(deviceCredentialsService, times(1)).findDeviceCredentialsByCredentialsId(any());
    }

    @Test
    public void provisionDeviceX509Certificate() {
        var deviceProfile = createDeviceProfile(chain[1]);
        when(deviceProfileService.findDeviceProfileByProvisionDeviceKey(any())).thenReturn(deviceProfile);

        var device = createDevice();
        when(deviceService.findDeviceByTenantIdAndName(any(), any())).thenReturn(device);

        var deviceCredentials = createDeviceCredentials(chain[0], device.getId());
        when(deviceCredentialsService.findDeviceCredentialsByCredentialsId(any())).thenReturn(null);
        when(deviceCredentialsService.updateDeviceCredentials(any(), any())).thenReturn(deviceCredentials);

        var provisionResponse = createProvisionResponse(deviceCredentials);
        when(deviceProvisionService.provisionDeviceViaX509Chain(any(), any())).thenReturn(provisionResponse);

        TransportProtos.TransportApiResponseMsg response = mock(TransportProtos.TransportApiResponseMsg.class);
        willReturn(response).given(service).getDeviceInfo(eq(deviceCredentials), any());

        service.validateOrCreateDeviceX509Certificate(certificateChain, false);
        verify(deviceProfileService, times(1)).findDeviceProfileByProvisionDeviceKey(any());
        verify(service, times(1)).getDeviceInfo(any(), eq(leafTbsHash()));
        verify(deviceCredentialsService, times(1)).findDeviceCredentialsByCredentialsId(any());
        verify(deviceProvisionService, times(1)).provisionDeviceViaX509Chain(any(), any());
    }

    @Test
    public void revokedDeviceCertificateIsRejectedBeforeProvisioning() {
        TenantId tenantId = TenantId.fromUUID(UUID.randomUUID());
        var deviceProfile = createDeviceProfile(chain[1]);
        deviceProfile.setTenantId(tenantId);
        when(deviceProfileService.findDeviceProfileByProvisionDeviceKey(any())).thenReturn(deviceProfile);
        when(deviceCertificateRevocationService.isRevoked(tenantId, leafTbsHash())).thenReturn(true);

        TransportProtos.TransportApiResponseMsg response = service.validateOrCreateDeviceX509Certificate(certificateChain, false);

        assertThat(response.getValidateCredResponseMsg().hasDeviceInfo()).isFalse();
        verify(deviceProvisionService, never()).provisionDeviceViaX509Chain(any(), any());
    }

    @Test
    public void revokedCertificateInChainIsRejectedBeforeProvisioning() throws Exception {
        String middle = fetchLeafCertificateFromChain(certTrimNewLinesForChainInDeviceProfile(
                Files.readString(Paths.get("src/test/resources/coap/credentials/client/cert.pem"))))[0];
        TenantId tenantId = TenantId.fromUUID(UUID.randomUUID());
        var deviceProfile = createDeviceProfile(chain[1]);
        deviceProfile.setTenantId(tenantId);
        when(deviceProfileService.findDeviceProfileByProvisionDeviceKey(EncryptionUtil.getSha3Hash(EncryptionUtil.certTrimNewLines(chain[1])))).thenReturn(deviceProfile);
        when(deviceCertificateRevocationService.isRevoked(tenantId, EncryptionUtil.getCertificateTbsHash(middle))).thenReturn(true);

        TransportProtos.TransportApiResponseMsg response = service.validateOrCreateDeviceX509Certificate(chain[0] + "\n" + middle + "\n" + chain[1], false);

        assertThat(response.getValidateCredResponseMsg().hasDeviceInfo()).isFalse();
        verify(deviceCertificateRevocationService).isRevoked(tenantId, EncryptionUtil.getCertificateTbsHash(middle));
        verify(deviceProvisionService, never()).provisionDeviceViaX509Chain(any(), any());
    }

    @Test
    public void certificateInChainAboveProfileCertificateIsNotChecked() throws Exception {
        TenantId tenantId = TenantId.fromUUID(UUID.randomUUID());
        var deviceProfile = createDeviceProfile(chain[1]);
        deviceProfile.setTenantId(tenantId);
        when(deviceProfileService.findDeviceProfileByProvisionDeviceKey(EncryptionUtil.getSha3Hash(EncryptionUtil.certTrimNewLines(chain[1])))).thenReturn(deviceProfile);
        when(deviceProvisionService.provisionDeviceViaX509Chain(any(), any())).thenReturn(new ProvisionResponse(null, ProvisionResponseStatus.FAILURE));

        service.validateOrCreateDeviceX509Certificate(certificateChain, false);

        verify(deviceCertificateRevocationService).isRevoked(tenantId, leafTbsHash());
        verify(deviceCertificateRevocationService, never()).isRevoked(tenantId, EncryptionUtil.getCertificateTbsHash(chain[1]));
        verify(deviceProvisionService).provisionDeviceViaX509Chain(any(), any());
    }

    @Test
    public void expiredCertificateInChainIsRejectedBeforeProvisioning() throws Exception {
        var deviceProfile = createDeviceProfile(chain[1]);
        when(deviceProfileService.findDeviceProfileByProvisionDeviceKey(EncryptionUtil.getSha3Hash(EncryptionUtil.certTrimNewLines(chain[1])))).thenReturn(deviceProfile);

        TransportProtos.TransportApiResponseMsg response = service.validateOrCreateDeviceX509Certificate(chain[0] + "\n" + expiredCertificate() + "\n" + chain[1], false);

        assertThat(response.getValidateCredResponseMsg().hasDeviceInfo()).isFalse();
        verify(deviceProvisionService, never()).provisionDeviceViaX509Chain(any(), any());
    }

    @Test
    public void expiredCertificateInChainIsAcceptedWhenValidityCheckIsSkipped() throws Exception {
        var deviceProfile = createDeviceProfile(chain[1]);
        when(deviceProfileService.findDeviceProfileByProvisionDeviceKey(EncryptionUtil.getSha3Hash(EncryptionUtil.certTrimNewLines(chain[1])))).thenReturn(deviceProfile);
        when(deviceProvisionService.provisionDeviceViaX509Chain(any(), any())).thenReturn(new ProvisionResponse(null, ProvisionResponseStatus.FAILURE));

        service.validateOrCreateDeviceX509Certificate(chain[0] + "\n" + expiredCertificate() + "\n" + chain[1], true);

        verify(deviceProvisionService).provisionDeviceViaX509Chain(any(), any());
    }

    @Test
    public void expiredCertificateInChainAboveProfileCertificateIsNotChecked() throws Exception {
        var deviceProfile = createDeviceProfile(chain[1]);
        when(deviceProfileService.findDeviceProfileByProvisionDeviceKey(EncryptionUtil.getSha3Hash(EncryptionUtil.certTrimNewLines(chain[1])))).thenReturn(deviceProfile);
        when(deviceProvisionService.provisionDeviceViaX509Chain(any(), any())).thenReturn(new ProvisionResponse(null, ProvisionResponseStatus.FAILURE));

        service.validateOrCreateDeviceX509Certificate(certificateChain + "\n" + expiredCertificate(), false);

        verify(deviceProvisionService).provisionDeviceViaX509Chain(any(), any());
    }

    @Test
    public void revokedBoundCertificateIsRejected() {
        var device = createDevice();
        var deviceCredentials = createDeviceCredentials(chain[0], device.getId());
        when(deviceCredentialsService.findDeviceCredentialsByCredentialsId(any())).thenReturn(deviceCredentials);
        when(deviceService.findDeviceById(any(), any())).thenReturn(device);
        when(deviceCertificateRevocationService.isRevoked(device.getTenantId(), leafTbsHash())).thenReturn(true);

        TransportProtos.TransportApiResponseMsg response = service.validateOrCreateDeviceX509Certificate(certificateChain, false);

        assertThat(response.getValidateCredResponseMsg().hasDeviceInfo()).isFalse();
        verify(deviceProvisionService, never()).provisionDeviceViaX509Chain(any(), any());
    }

    @Test
    public void credentialsOfCaCertificateInChainAreNotMatched() {
        // A device whose credentials hold a CA certificate: a leaf signed by that CA must not authenticate as the device
        var device = createDevice();
        String caHash = EncryptionUtil.getSha3Hash(EncryptionUtil.certTrimNewLines(chain[1]));
        var caCredentials = createDeviceCredentials(EncryptionUtil.certTrimNewLines(chain[1]), device.getId());
        when(deviceCredentialsService.findDeviceCredentialsByCredentialsId(caHash)).thenReturn(caCredentials);
        when(deviceService.findDeviceById(any(), any())).thenReturn(device);

        TransportProtos.TransportApiResponseMsg response = service.validateOrCreateDeviceX509Certificate(certificateChain, false);

        assertThat(response.getValidateCredResponseMsg().hasDeviceInfo()).isFalse();
        verify(deviceCredentialsService, never()).findDeviceCredentialsByCredentialsId(caHash);
    }

    @Test
    public void certificateRevokedByAnotherTenantIsAccepted() {
        var device = createDevice();
        var deviceCredentials = createDeviceCredentials(chain[0], device.getId());
        when(deviceService.findDeviceById(any(), any())).thenReturn(device);
        when(deviceCertificateRevocationService.isRevoked(any(), eq(leafTbsHash()))).thenReturn(true);
        when(deviceCertificateRevocationService.isRevoked(device.getTenantId(), leafTbsHash())).thenReturn(false);

        TransportProtos.TransportApiResponseMsg response = service.getDeviceInfo(deviceCredentials, leafTbsHash());

        assertThat(response.getValidateCredResponseMsg().hasDeviceInfo()).isTrue();
        verify(deviceCertificateRevocationService).isRevoked(device.getTenantId(), leafTbsHash());
    }

    @Test
    public void lwm2mCredentialsAreRejectedForRevokedCertificate() throws Exception {
        var device = createDevice();
        DeviceCredentials lwm2mCredentials = new DeviceCredentials();
        lwm2mCredentials.setDeviceId(device.getId());
        lwm2mCredentials.setCredentialsId("lwm2m-endpoint");
        lwm2mCredentials.setCredentialsType(DeviceCredentialsType.LWM2M_CREDENTIALS);
        lwm2mCredentials.setCredentialsValue("{}");
        when(deviceCredentialsService.findDeviceCredentialsByCredentialsId("lwm2m-endpoint")).thenReturn(lwm2mCredentials);
        when(deviceService.findDeviceById(any(), any())).thenReturn(device);
        when(deviceCertificateRevocationService.isRevoked(device.getTenantId(), "revoked-certificate-hash")).thenReturn(true);

        TransportProtos.ValidateDeviceLwM2MCredentialsRequestMsg.Builder request = TransportProtos.ValidateDeviceLwM2MCredentialsRequestMsg.newBuilder()
                .setCredentialsId("lwm2m-endpoint");
        assertThat(validateLwM2M(request.clone().setCertificateTbsHash("revoked-certificate-hash").build()).hasDeviceInfo()).isFalse();
        assertThat(validateLwM2M(request.clone().setCertificateTbsHash("other-certificate-hash").build()).hasDeviceInfo()).isTrue();
        // Transports of previous versions don't send the hash
        assertThat(validateLwM2M(request.build()).hasDeviceInfo()).isTrue();
    }

    private TransportProtos.ValidateDeviceCredentialsResponseMsg validateLwM2M(TransportProtos.ValidateDeviceLwM2MCredentialsRequestMsg msg) throws Exception {
        TransportProtos.TransportApiRequestMsg request = TransportProtos.TransportApiRequestMsg.newBuilder()
                .setValidateDeviceLwM2MCredentialsRequestMsg(msg).build();
        return service.handle(new TbProtoQueueMsg<>(UUID.randomUUID(), request)).get(10, TimeUnit.SECONDS).getValue().getValidateCredResponseMsg();
    }

    private String expiredCertificate() throws IOException {
        return fetchLeafCertificateFromChain(certTrimNewLinesForChainInDeviceProfile(
                Files.readString(Paths.get("src/test/resources/provision/x509ExpiredCertificateTest.pem"))))[0];
    }

    private String leafTbsHash() {
        try {
            return EncryptionUtil.getCertificateTbsHash(chain[0]);
        } catch (CertificateException e) {
            throw new RuntimeException(e);
        }
    }

    @Test
    public void customerGatewayConnectsDeviceOfSameCustomer() throws Exception {
        CustomerId customerId = new CustomerId(UUID.randomUUID());
        Device gateway = createGateway(customerId);
        Device device = createSubDevice(customerId, null);
        device.setAdditionalInfo(null);
        when(ownersCacheService.getOwners(TENANT_ID, device.getId(), device)).thenReturn(Set.of(customerId, TENANT_ID));

        TransportProtos.GetOrCreateDeviceFromGatewayResponseMsg response = connectDevice(gateway, device);

        assertThat(response.hasDeviceInfo()).isTrue();
        assertThat(device.getAdditionalInfo().get(DataConstants.LAST_CONNECTED_GATEWAY).asText()).isEqualTo(gateway.getId().toString());
        verify(deviceService).saveDevice(device);
    }

    @Test
    public void customerGatewayIsDeniedDeviceOfAnotherCustomer() throws Exception {
        Device gateway = createGateway(new CustomerId(UUID.randomUUID()));
        Device device = createSubDevice(new CustomerId(UUID.randomUUID()), gateway.getId());

        assertAccessDenied(connectDevice(gateway, device));
    }

    @Test
    public void customerGatewayIsDeniedTenantDevice() throws Exception {
        Device gateway = createGateway(new CustomerId(UUID.randomUUID()));
        Device device = createSubDevice(null, null);

        assertAccessDenied(connectDevice(gateway, device));
    }

    @Test
    public void parentCustomerGatewayConnectsDeviceOfSubCustomer() throws Exception {
        CustomerId parentCustomerId = new CustomerId(UUID.randomUUID());
        CustomerId subCustomerId = new CustomerId(UUID.randomUUID());
        Device gateway = createGateway(parentCustomerId);
        Device device = createSubDevice(subCustomerId, null);
        when(ownersCacheService.getOwners(TENANT_ID, device.getId(), device)).thenReturn(Set.of(subCustomerId, parentCustomerId, TENANT_ID));

        assertThat(connectDevice(gateway, device).hasDeviceInfo()).isTrue();
    }

    @Test
    public void subCustomerGatewayIsDeniedDeviceOfParentCustomer() throws Exception {
        CustomerId parentCustomerId = new CustomerId(UUID.randomUUID());
        CustomerId subCustomerId = new CustomerId(UUID.randomUUID());
        Device gateway = createGateway(subCustomerId);
        Device device = createSubDevice(parentCustomerId, null);
        when(ownersCacheService.getOwners(TENANT_ID, device.getId(), device)).thenReturn(Set.of(parentCustomerId, TENANT_ID));

        assertAccessDenied(connectDevice(gateway, device));
    }

    @Test
    public void tenantGatewayConnectsDeviceItConnectedBefore() throws Exception {
        Device gateway = createGateway(null);
        Device device = createSubDevice(new CustomerId(UUID.randomUUID()), gateway.getId());

        TransportProtos.GetOrCreateDeviceFromGatewayResponseMsg response = connectDevice(gateway, device);

        assertThat(response.hasDeviceInfo()).isTrue();
        verify(relationService, never()).checkRelation(any(), any(), any(), any(), any());
    }

    @Test
    public void tenantGatewayIsDeniedDeviceConnectedByAnotherGateway() throws Exception {
        Device gateway = createGateway(null);
        Device device = createSubDevice(null, new DeviceId(UUID.randomUUID()));

        assertAccessDenied(connectDevice(gateway, device));
    }

    @Test
    public void gatewayConnectsDeviceWithCreatedRelation() throws Exception {
        Device gateway = createGateway(null);
        Device device = createSubDevice(new CustomerId(UUID.randomUUID()), null);
        when(relationService.checkRelation(TENANT_ID, gateway.getId(), device.getId(), "Created", RelationTypeGroup.COMMON)).thenReturn(true);

        TransportProtos.GetOrCreateDeviceFromGatewayResponseMsg response = connectDevice(gateway, device);

        assertThat(response.hasDeviceInfo()).isTrue();
        verify(deviceService).saveDevice(device);
    }

    @Test
    public void gatewayConnectsItself() throws Exception {
        Device gateway = createGateway(null);

        assertThat(connectDevice(gateway, gateway).hasDeviceInfo()).isTrue();
    }

    @Test
    public void unknownGatewayIsDenied() throws Exception {
        Device gateway = createGateway(null);
        Device device = createSubDevice(null, gateway.getId());
        when(deviceService.findDeviceByTenantIdAndName(TENANT_ID, device.getName())).thenReturn(device);

        assertAccessDenied(requestDevice(gateway.getId(), device.getName()));
    }

    @Test
    public void gatewayCreatesNewDeviceWithCreatedRelation() throws Exception {
        CustomerId customerId = new CustomerId(UUID.randomUUID());
        Device gateway = createGateway(customerId);
        when(deviceService.findDeviceById(TenantId.SYS_TENANT_ID, gateway.getId())).thenReturn(gateway);
        DeviceProfile deviceProfile = new DeviceProfile();
        deviceProfile.setId(new DeviceProfileId(UUID.randomUUID()));
        when(deviceProfileCache.findOrCreateDeviceProfile(TENANT_ID, "default")).thenReturn(deviceProfile);
        Device created = createSubDevice(customerId, gateway.getId());
        when(deviceService.saveDevice(any(Device.class))).thenReturn(created);

        TransportProtos.GetOrCreateDeviceFromGatewayResponseMsg response = requestDevice(gateway.getId(), created.getName());

        assertThat(response.hasDeviceInfo()).isTrue();
        verify(relationService).saveRelation(TENANT_ID, new EntityRelation(gateway.getId(), created.getId(), "Created"));
    }

    private void assertAccessDenied(TransportProtos.GetOrCreateDeviceFromGatewayResponseMsg response) {
        assertThat(response.hasDeviceInfo()).isFalse();
        assertThat(response.getError()).isEqualTo(TransportProtos.TransportApiRequestErrorCode.GATEWAY_DEVICE_ACCESS_DENIED);
        verify(deviceService, never()).saveDevice(any(Device.class));
        verify(relationService, never()).saveRelation(any(), any());
        verify(tbClusterService, never()).pushMsgToRuleEngine(any(TenantId.class), any(), any(TbMsg.class), any());
    }

    private TransportProtos.GetOrCreateDeviceFromGatewayResponseMsg connectDevice(Device gateway, Device device) throws Exception {
        when(deviceService.findDeviceById(TenantId.SYS_TENANT_ID, gateway.getId())).thenReturn(gateway);
        when(deviceService.findDeviceByTenantIdAndName(TENANT_ID, device.getName())).thenReturn(device);
        return requestDevice(gateway.getId(), device.getName());
    }

    private TransportProtos.GetOrCreateDeviceFromGatewayResponseMsg requestDevice(DeviceId gatewayId, String deviceName) throws Exception {
        TransportProtos.TransportApiRequestMsg request = TransportProtos.TransportApiRequestMsg.newBuilder()
                .setGetOrCreateDeviceRequestMsg(TransportProtos.GetOrCreateDeviceFromGatewayRequestMsg.newBuilder()
                        .setGatewayIdMSB(gatewayId.getId().getMostSignificantBits())
                        .setGatewayIdLSB(gatewayId.getId().getLeastSignificantBits())
                        .setDeviceName(deviceName)
                        .setDeviceType("default"))
                .build();
        return service.handle(new TbProtoQueueMsg<>(UUID.randomUUID(), request)).get(10, TimeUnit.SECONDS)
                .getValue().getGetOrCreateDeviceResponseMsg();
    }

    private Device createGateway(CustomerId customerId) {
        Device gateway = createSubDevice(customerId, null);
        ((ObjectNode) gateway.getAdditionalInfo()).put(DataConstants.GATEWAY_PARAMETER, true);
        return gateway;
    }

    private Device createSubDevice(CustomerId customerId, DeviceId lastConnectedGateway) {
        Device device = new Device(new DeviceId(UUID.randomUUID()));
        device.setTenantId(TENANT_ID);
        device.setCustomerId(customerId);
        device.setName("device-" + device.getId());
        device.setType("default");
        device.setDeviceProfileId(new DeviceProfileId(UUID.randomUUID()));
        DeviceData deviceData = new DeviceData();
        deviceData.setConfiguration(new DefaultDeviceConfiguration());
        deviceData.setTransportConfiguration(new DefaultDeviceTransportConfiguration());
        device.setDeviceData(deviceData);
        var additionalInfo = JacksonUtil.newObjectNode();
        if (lastConnectedGateway != null) {
            additionalInfo.put(DataConstants.LAST_CONNECTED_GATEWAY, lastConnectedGateway.toString());
        }
        device.setAdditionalInfo(additionalInfo);
        return device;
    }

    private DeviceProfile createDeviceProfile(String certificateValue) {
        X509CertificateChainProvisionConfiguration provision = new X509CertificateChainProvisionConfiguration();
        provision.setProvisionDeviceSecret(certificateValue);
        provision.setCertificateRegExPattern("([^@]+)");
        provision.setAllowCreateNewDevicesByX509Certificate(true);

        DeviceProfileData deviceProfileData = new DeviceProfileData();
        deviceProfileData.setProvisionConfiguration(provision);

        DeviceProfile deviceProfile = new DeviceProfile();
        deviceProfile.setProfileData(deviceProfileData);
        deviceProfile.setProvisionDeviceKey(EncryptionUtil.getSha3Hash(certificateValue));
        deviceProfile.setProvisionType(DeviceProfileProvisionType.X509_CERTIFICATE_CHAIN);
        return deviceProfile;
    }

    private DeviceCredentials createDeviceCredentials(String certificateValue, DeviceId deviceId) {
        DeviceCredentials deviceCredentials = new DeviceCredentials();
        deviceCredentials.setDeviceId(deviceId);
        deviceCredentials.setCredentialsValue(certificateValue);
        deviceCredentials.setCredentialsId(EncryptionUtil.getSha3Hash(certificateValue));
        deviceCredentials.setCredentialsType(DeviceCredentialsType.X509_CERTIFICATE);
        return deviceCredentials;
    }

    private Device createDevice() {
        Device device = new Device();
        device.setId(new DeviceId(UUID.randomUUID()));
        device.setTenantId(TenantId.fromUUID(UUID.randomUUID()));
        device.setCustomerId(new CustomerId(CustomerId.NULL_UUID));
        device.setDeviceProfileId(new DeviceProfileId(UUID.randomUUID()));
        device.setName("device");
        device.setType("default");
        device.setAdditionalInfo(JacksonUtil.newObjectNode());
        DeviceData deviceData = new DeviceData();
        deviceData.setTransportConfiguration(new DefaultDeviceTransportConfiguration());
        deviceData.setConfiguration(new DefaultDeviceConfiguration());
        device.setDeviceData(deviceData);
        return device;
    }

    private ProvisionResponse createProvisionResponse(DeviceCredentials deviceCredentials) {
        return new ProvisionResponse(deviceCredentials, ProvisionResponseStatus.SUCCESS);
    }

    public static String certTrimNewLinesForChainInDeviceProfile(String input) {
        return input.replaceAll("\n", "")
                .replaceAll("\r", "")
                .replaceAll("-----BEGIN CERTIFICATE-----", "-----BEGIN CERTIFICATE-----\n")
                .replaceAll("-----END CERTIFICATE-----", "\n-----END CERTIFICATE-----\n")
                .trim();
    }

    private String[] fetchLeafCertificateFromChain(String value) {
        List<String> chain = new ArrayList<>();
        String regex = "-----BEGIN CERTIFICATE-----\\s*.*?\\s*-----END CERTIFICATE-----";
        Pattern pattern = Pattern.compile(regex);
        Matcher matcher = pattern.matcher(value);
        while (matcher.find()) {
            chain.add(matcher.group(0));
        }
        return chain.toArray(new String[0]);
    }
}
