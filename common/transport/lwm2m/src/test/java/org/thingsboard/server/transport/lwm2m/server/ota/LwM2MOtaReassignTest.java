// SPDX-FileCopyrightText: Copyright The Thingsboard Authors
// SPDX-License-Identifier: Apache-2.0
package org.thingsboard.server.transport.lwm2m.server.ota;

import com.google.common.util.concurrent.Futures;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.thingsboard.server.cache.ota.OtaPackageDataCache;
import org.thingsboard.server.common.data.device.profile.Lwm2mDeviceProfileTransportConfiguration;
import org.thingsboard.server.common.data.device.profile.lwm2m.OtherConfiguration;
import org.thingsboard.server.common.data.ota.OtaPackageKey;
import org.thingsboard.server.common.data.ota.OtaPackageType;
import org.thingsboard.server.common.transport.TransportService;
import org.thingsboard.server.common.transport.TransportServiceCallback;
import org.thingsboard.server.gen.transport.TransportProtos;
import org.thingsboard.server.transport.lwm2m.config.LwM2MTransportServerConfig;
import org.thingsboard.server.transport.lwm2m.server.LwM2mTransportServerHelper;
import org.thingsboard.server.transport.lwm2m.server.LwM2mVersionedModelProvider;
import org.thingsboard.server.transport.lwm2m.server.attributes.LwM2MAttributesService;
import org.thingsboard.server.transport.lwm2m.server.client.LwM2mClient;
import org.thingsboard.server.transport.lwm2m.server.client.LwM2mClientContext;
import org.thingsboard.server.transport.lwm2m.server.downlink.LwM2mDownlinkMsgHandler;
import org.thingsboard.server.transport.lwm2m.server.log.LwM2MTelemetryLogService;
import org.thingsboard.server.transport.lwm2m.server.ota.firmware.FirmwareUpdateResult;
import org.thingsboard.server.transport.lwm2m.server.ota.firmware.LwM2MFirmwareUpdateStrategy;
import org.thingsboard.server.transport.lwm2m.server.ota.software.LwM2MSoftwareUpdateStrategy;
import org.thingsboard.server.transport.lwm2m.server.ota.software.SoftwareUpdateResult;
import org.thingsboard.server.transport.lwm2m.server.store.TbDummyLwM2MClientOtaInfoStore;
import org.thingsboard.server.transport.lwm2m.server.uplink.LwM2mUplinkMsgHandler;

import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.thingsboard.server.common.data.ota.OtaPackageUtil.getAttributeKey;

class LwM2MOtaReassignTest {

    private static final int TIMEOUT = 5000;
    private static final String TITLE = "Test package";
    private static final String VERSION = "2.0";

    private LwM2mClient client;
    private LwM2mDownlinkMsgHandler downlinkHandler;
    private LwM2MAttributesService attributesService;
    private DefaultLwM2MOtaUpdateService otaUpdateService;

    @BeforeEach
    void setUp() {
        client = mock(LwM2mClient.class);
        given(client.getEndpoint()).willReturn("test-endpoint");
        given(client.getSession()).willReturn(TransportProtos.SessionInfoProto.getDefaultInstance());

        OtherConfiguration clientSettings = new OtherConfiguration();
        clientSettings.setFwUpdateStrategy(LwM2MFirmwareUpdateStrategy.OBJ_5_BINARY.code);
        clientSettings.setSwUpdateStrategy(LwM2MSoftwareUpdateStrategy.BINARY.code);
        Lwm2mDeviceProfileTransportConfiguration profile = new Lwm2mDeviceProfileTransportConfiguration();
        profile.setClientLwM2mSettings(clientSettings);
        LwM2mClientContext clientContext = mock(LwM2mClientContext.class);
        given(clientContext.getProfile(any())).willReturn(profile);

        TransportService transportService = mock(TransportService.class);
        willAnswer(invocation -> {
            TransportServiceCallback<TransportProtos.GetOtaPackageResponseMsg> callback = invocation.getArgument(2);
            callback.onSuccess(TransportProtos.GetOtaPackageResponseMsg.newBuilder()
                    .setResponseStatus(TransportProtos.ResponseStatus.SUCCESS)
                    .build());
            return null;
        }).given(transportService).process(any(), any(TransportProtos.GetOtaPackageRequestMsg.class), any());

        OtaPackageDataCache otaPackageDataCache = mock(OtaPackageDataCache.class);
        given(otaPackageDataCache.get(anyString(), anyInt(), anyInt())).willReturn(new byte[]{1});
        LwM2MTransportServerConfig config = mock(LwM2MTransportServerConfig.class);
        given(config.getOtaPoolSize()).willReturn(1);
        downlinkHandler = mock(LwM2mDownlinkMsgHandler.class);
        attributesService = mock(LwM2MAttributesService.class);

        otaUpdateService = new DefaultLwM2MOtaUpdateService(transportService, clientContext, config, mock(LwM2mUplinkMsgHandler.class),
                downlinkHandler, otaPackageDataCache, mock(LwM2MTelemetryLogService.class), mock(LwM2mTransportServerHelper.class),
                new TbDummyLwM2MClientOtaInfoStore(), mock(LwM2mVersionedModelProvider.class));
        ReflectionTestUtils.setField(otaUpdateService, "attributesService", attributesService);
        otaUpdateService.init();
        otaUpdateService.onCurrentFirmwareVersion3Update(client, "1.0");
        otaUpdateService.onCurrentSoftwareVersion3Update(client, "1.0");
    }

    @AfterEach
    void tearDown() {
        otaUpdateService.destroy();
    }

    @ParameterizedTest
    @EnumSource(OtaPackageType.class)
    void testFailedPackageIsSentAgainAfterReassign(OtaPackageType type) {
        assign(type);
        verifyWriteRequests(1);
        reportFailure(type);

        assign(type);
        verifyWriteRequests(2);
    }

    @ParameterizedTest
    @EnumSource(OtaPackageType.class)
    void testFailedPackageIsNotSentAgainAfterRegistration(OtaPackageType type) {
        assign(type);
        verifyWriteRequests(1);
        reportFailure(type);

        register(type);
        verifyNoMoreWriteRequests();
    }

    private void assign(OtaPackageType type) {
        if (type == OtaPackageType.FIRMWARE) {
            otaUpdateService.onTargetFirmwareUpdate(client, TITLE, VERSION, Optional.empty(), Optional.empty());
        } else {
            otaUpdateService.onTargetSoftwareUpdate(client, TITLE, VERSION, Optional.empty(), Optional.empty());
        }
    }

    private void reportFailure(OtaPackageType type) {
        if (type == OtaPackageType.FIRMWARE) {
            otaUpdateService.onCurrentFirmwareResultUpdate(client, (long) FirmwareUpdateResult.UPDATE_FAILED.getCode());
        } else {
            otaUpdateService.onCurrentSoftwareResultUpdate(client, (long) SoftwareUpdateResult.PACKAGE_CHECK_FAILURE.getCode());
        }
    }

    private void register(OtaPackageType type) {
        given(attributesService.getSharedAttributes(any(), any())).willReturn(Futures.immediateFuture(List.of(
                createAttribute(getAttributeKey(type, OtaPackageKey.TITLE), TITLE),
                createAttribute(getAttributeKey(type, OtaPackageKey.VERSION), VERSION))));
        otaUpdateService.init(client);
    }

    private void verifyWriteRequests(int count) {
        verify(downlinkHandler, timeout(TIMEOUT).times(count)).sendWriteReplaceRequest(any(), any(), any());
    }

    private void verifyNoMoreWriteRequests() {
        verify(downlinkHandler, after(500).times(1)).sendWriteReplaceRequest(any(), any(), any());
    }

    private static TransportProtos.TsKvProto createAttribute(String key, String value) {
        return TransportProtos.TsKvProto.newBuilder()
                .setKv(TransportProtos.KeyValueProto.newBuilder()
                        .setKey(key)
                        .setType(TransportProtos.KeyValueType.STRING_V)
                        .setStringV(value))
                .build();
    }

}
