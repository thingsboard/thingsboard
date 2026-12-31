// SPDX-FileCopyrightText: Copyright The Thingsboard Authors
// SPDX-License-Identifier: Apache-2.0
package org.thingsboard.server.transport.lwm2m.server.ota;

import org.eclipse.leshan.core.request.WriteRequest;
import org.eclipse.leshan.core.request.exception.ClientSleepingException;
import org.eclipse.leshan.core.request.exception.TimeoutException;
import org.eclipse.leshan.core.response.WriteResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.thingsboard.server.cache.ota.OtaPackageDataCache;
import org.thingsboard.server.common.data.device.profile.Lwm2mDeviceProfileTransportConfiguration;
import org.thingsboard.server.common.data.device.profile.lwm2m.OtherConfiguration;
import org.thingsboard.server.common.data.ota.OtaPackageType;
import org.thingsboard.server.common.transport.TransportService;
import org.thingsboard.server.common.transport.TransportServiceCallback;
import org.thingsboard.server.gen.transport.TransportProtos;
import org.thingsboard.server.transport.lwm2m.config.LwM2MTransportServerConfig;
import org.thingsboard.server.transport.lwm2m.server.LwM2mTransportServerHelper;
import org.thingsboard.server.transport.lwm2m.server.LwM2mVersionedModelProvider;
import org.thingsboard.server.transport.lwm2m.server.client.LwM2mClient;
import org.thingsboard.server.transport.lwm2m.server.client.LwM2mClientContext;
import org.thingsboard.server.transport.lwm2m.server.downlink.DownlinkRequestCallback;
import org.thingsboard.server.transport.lwm2m.server.downlink.LwM2mDownlinkMsgHandler;
import org.thingsboard.server.transport.lwm2m.server.log.LwM2MTelemetryLogService;
import org.thingsboard.server.transport.lwm2m.server.ota.firmware.FirmwareUpdateState;
import org.thingsboard.server.transport.lwm2m.server.ota.firmware.LwM2MFirmwareUpdateStrategy;
import org.thingsboard.server.transport.lwm2m.server.ota.software.LwM2MSoftwareUpdateStrategy;
import org.thingsboard.server.transport.lwm2m.server.ota.software.SoftwareUpdateState;
import org.thingsboard.server.transport.lwm2m.server.store.TbDummyLwM2MClientOtaInfoStore;
import org.thingsboard.server.transport.lwm2m.server.uplink.LwM2mUplinkMsgHandler;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.Mockito.mock;

class LwM2MOtaWriteFailureTest {

    private static final String PACKAGE_URL = "coap://localhost/package";

    private final List<DownlinkRequestCallback<WriteRequest, WriteResponse>> writeCallbacks = new CopyOnWriteArrayList<>();
    private final List<String> reportedStates = new CopyOnWriteArrayList<>();

    private LwM2mClient client;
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
        LwM2mDownlinkMsgHandler downlinkHandler = mock(LwM2mDownlinkMsgHandler.class);
        willAnswer(invocation -> writeCallbacks.add(invocation.getArgument(2)))
                .given(downlinkHandler).sendWriteReplaceRequest(any(), any(), any());
        LwM2mTransportServerHelper helper = mock(LwM2mTransportServerHelper.class);
        willAnswer(invocation -> {
            List<TransportProtos.KeyValueProto> telemetry = invocation.getArgument(0);
            telemetry.stream()
                    .filter(kv -> kv.getKey().equals("fw_state") || kv.getKey().equals("sw_state"))
                    .forEach(kv -> reportedStates.add(kv.getKey() + "=" + kv.getStringV()));
            return null;
        }).given(helper).sendParametersOnThingsboardTelemetry(any(), any(), any());

        otaUpdateService = new DefaultLwM2MOtaUpdateService(transportService, clientContext, config, mock(LwM2mUplinkMsgHandler.class),
                downlinkHandler, otaPackageDataCache, mock(LwM2MTelemetryLogService.class), helper,
                new TbDummyLwM2MClientOtaInfoStore(), mock(LwM2mVersionedModelProvider.class));
        otaUpdateService.init();
        otaUpdateService.onCurrentFirmwareVersion3Update(client, "1.0");
        otaUpdateService.onCurrentSoftwareVersion3Update(client, "1.0");
    }

    @AfterEach
    void tearDown() {
        otaUpdateService.destroy();
    }

    @ParameterizedTest
    @CsvSource({"FIRMWARE,true", "FIRMWARE,false", "SOFTWARE,true", "SOFTWARE,false"})
    void testStateIsFailedWhenWriteRequestTimesOut(OtaPackageType type, boolean useUrl) {
        startUpdate(type, useUrl);

        timeOut(0);

        assertThat(reportedStates).containsExactly(type.getKeyPrefix() + "_state=FAILED");
    }

    @ParameterizedTest
    @EnumSource(OtaPackageType.class)
    void testStateIsFailedWhenWriteRequestIsRejected(OtaPackageType type) {
        startUpdate(type, false);

        respond(0, WriteResponse.internalServerError("test"));

        assertThat(reportedStates).containsExactly(type.getKeyPrefix() + "_state=FAILED");
    }

    @ParameterizedTest
    @EnumSource(OtaPackageType.class)
    void testStateIsFailedWhenWriteRequestIsNotValid(OtaPackageType type) {
        startUpdate(type, false);

        writeCallbacks.get(0).onValidationError("test", "test");

        assertThat(reportedStates).containsExactly(type.getKeyPrefix() + "_state=FAILED");
    }

    @Test
    void testStateIsFailedWhenBinaryTransferIsInterrupted() {
        startUpdate(OtaPackageType.FIRMWARE, false);
        reportFirmwareState(FirmwareUpdateState.DOWNLOADING);
        timeOut(0);
        assertThat(reportedStates).containsExactly("fw_state=DOWNLOADING", "fw_state=FAILED");

        reportedStates.clear();
        startUpdate(OtaPackageType.SOFTWARE, false);
        reportSoftwareState(SoftwareUpdateState.DOWNLOAD_STARTED);
        timeOut(1);
        assertThat(reportedStates).containsExactly("sw_state=DOWNLOADING", "sw_state=FAILED");
    }

    @Test
    void testStateIsNotChangedWhenClientIsAlreadyDownloadingFromUrl() {
        startUpdate(OtaPackageType.FIRMWARE, true);
        reportFirmwareState(FirmwareUpdateState.DOWNLOADING);

        timeOut(0);

        assertThat(reportedStates).containsExactly("fw_state=DOWNLOADING");
    }

    @ParameterizedTest
    @EnumSource(OtaPackageType.class)
    void testStateIsNotChangedWhenPackageIsAlreadyDelivered(OtaPackageType type) {
        startUpdate(type, false);
        if (type == OtaPackageType.FIRMWARE) {
            reportFirmwareState(FirmwareUpdateState.DOWNLOADED);
        } else {
            reportSoftwareState(SoftwareUpdateState.DELIVERED);
        }

        timeOut(0);

        assertThat(reportedStates).containsExactly(type.getKeyPrefix() + "_state=DOWNLOADED");
    }

    @Test
    void testFailureOfPreviousAttemptIsIgnored() {
        startUpdate(OtaPackageType.FIRMWARE, false);
        startUpdate(OtaPackageType.FIRMWARE, false);

        timeOut(0);

        assertThat(reportedStates).isEmpty();
    }

    @Test
    void testSuccessOfPreviousAttemptDoesNotHideFailure() {
        startUpdate(OtaPackageType.FIRMWARE, false);
        startUpdate(OtaPackageType.FIRMWARE, false);

        respond(0, WriteResponse.success());
        timeOut(1);

        assertThat(reportedStates).containsExactly("fw_state=FAILED");
    }

    @Test
    void testStateIsNotChangedWhenClientIsSleeping() {
        startUpdate(OtaPackageType.FIRMWARE, false);

        writeCallbacks.get(0).onError("test", new ClientSleepingException("test"));

        assertThat(reportedStates).isEmpty();
    }

    private void startUpdate(OtaPackageType type, boolean useUrl) {
        Optional<String> url = useUrl ? Optional.of(PACKAGE_URL) : Optional.empty();
        int expectedWriteRequests = writeCallbacks.size() + 1;
        if (type == OtaPackageType.FIRMWARE) {
            otaUpdateService.onTargetFirmwareUpdate(client, "Test package", "2.0", url, Optional.empty());
        } else {
            otaUpdateService.onTargetSoftwareUpdate(client, "Test package", "2.0", url, Optional.empty());
        }
        await().atMost(5, TimeUnit.SECONDS).until(() -> writeCallbacks.size() == expectedWriteRequests);
    }

    private void reportFirmwareState(FirmwareUpdateState state) {
        otaUpdateService.onCurrentFirmwareStateUpdate(client, (long) state.getCode());
    }

    private void reportSoftwareState(SoftwareUpdateState state) {
        otaUpdateService.onCurrentSoftwareStateUpdate(client, (long) state.getCode());
    }

    private void timeOut(int writeRequest) {
        writeCallbacks.get(writeRequest).onError("test", new TimeoutException(TimeoutException.Type.RESPONSE_TIMEOUT, "test"));
    }

    private void respond(int writeRequest, WriteResponse response) {
        writeCallbacks.get(writeRequest).onSuccess(mock(WriteRequest.class), response);
    }

}
