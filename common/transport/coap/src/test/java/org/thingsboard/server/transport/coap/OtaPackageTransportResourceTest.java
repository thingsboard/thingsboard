// SPDX-FileCopyrightText: Copyright The Thingsboard Authors
// SPDX-License-Identifier: Apache-2.0
package org.thingsboard.server.transport.coap;

import org.eclipse.californium.core.CoapClient;
import org.eclipse.californium.core.CoapResponse;
import org.eclipse.californium.core.CoapServer;
import org.eclipse.californium.core.coap.CoAP;
import org.eclipse.californium.core.config.CoapConfig;
import org.eclipse.californium.core.network.CoapEndpoint;
import org.eclipse.californium.elements.config.Configuration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.thingsboard.server.cache.ota.CaffeineOtaPackageCache;
import org.thingsboard.server.cache.ota.OtaPackageDataCache;
import org.thingsboard.server.common.data.DeviceProfile;
import org.thingsboard.server.common.data.DeviceTransportType;
import org.thingsboard.server.common.data.id.CustomerId;
import org.thingsboard.server.common.data.id.DeviceId;
import org.thingsboard.server.common.data.id.DeviceProfileId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.ota.OtaPackageType;
import org.thingsboard.server.common.transport.TransportService;
import org.thingsboard.server.common.transport.TransportServiceCallback;
import org.thingsboard.server.common.transport.auth.TransportDeviceInfo;
import org.thingsboard.server.common.transport.auth.ValidateDeviceCredentialsResponse;
import org.thingsboard.server.gen.transport.TransportProtos;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.Arrays;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.Mockito.mock;

class OtaPackageTransportResourceTest {

    private static final int BLOCK_SIZE = 1024;

    private final UUID otaPackageId = UUID.randomUUID();

    private OtaPackageDataCache otaPackageDataCache;
    private ExecutorService executor;
    private CoapServer server;
    private CoapClient client;

    @BeforeEach
    void setUp() {
        otaPackageDataCache = new CaffeineOtaPackageCache(new ConcurrentMapCacheManager());
        executor = Executors.newSingleThreadExecutor();

        TransportService transportService = mock(TransportService.class);
        willAnswer(invocation -> {
            TransportServiceCallback<ValidateDeviceCredentialsResponse> callback = invocation.getArgument(2);
            callback.onSuccess(ValidateDeviceCredentialsResponse.builder()
                    .deviceInfo(createDeviceInfo())
                    .deviceProfile(new DeviceProfile())
                    .build());
            return null;
        }).given(transportService).process(any(DeviceTransportType.class), any(TransportProtos.ValidateDeviceTokenRequestMsg.class), any());
        willAnswer(invocation -> {
            TransportServiceCallback<TransportProtos.GetOtaPackageResponseMsg> callback = invocation.getArgument(2);
            callback.onSuccess(TransportProtos.GetOtaPackageResponseMsg.newBuilder()
                    .setResponseStatus(TransportProtos.ResponseStatus.SUCCESS)
                    .setOtaPackageIdMSB(otaPackageId.getMostSignificantBits())
                    .setOtaPackageIdLSB(otaPackageId.getLeastSignificantBits())
                    .build());
            return null;
        }).given(transportService).process(any(TransportProtos.SessionInfoProto.class), any(TransportProtos.GetOtaPackageRequestMsg.class), any());

        CoapTransportContext transportContext = mock(CoapTransportContext.class);
        given(transportContext.getTransportService()).willReturn(transportService);
        given(transportContext.getNodeId()).willReturn("test");
        given(transportContext.getOtaPackageDataCache()).willReturn(otaPackageDataCache);
        given(transportContext.getExecutor()).willReturn(executor);

        CoapConfig.register();
        Configuration serverConfig = Configuration.createStandardWithoutFile();
        serverConfig.set(CoapConfig.BLOCKWISE_STRICT_BLOCK2_OPTION, true);
        server = new CoapServer(serverConfig);
        server.addEndpoint(createEndpoint(serverConfig));
        server.add(new OtaPackageTransportResource(transportContext, OtaPackageType.FIRMWARE));
        server.start();
    }

    @AfterEach
    void tearDown() {
        client.shutdown();
        client.getEndpoint().destroy();
        server.destroy();
        executor.shutdownNow();
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 6, 7, BLOCK_SIZE - 1, BLOCK_SIZE, BLOCK_SIZE + 1, 2 * BLOCK_SIZE, 7 * BLOCK_SIZE + 2})
    void testDownload(int size) throws Exception {
        byte[] data = putOtaPackage(size);

        assertContent(download(""), data);
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 6, 7, BLOCK_SIZE - 1, BLOCK_SIZE})
    void testDownloadLastChunk(int lastChunkSize) throws Exception {
        byte[] data = putOtaPackage(BLOCK_SIZE + lastChunkSize);

        assertContent(download("?size=" + BLOCK_SIZE + "&chunk=1"), Arrays.copyOfRange(data, BLOCK_SIZE, data.length));
    }

    @Test
    void testDownloadChunkBehindTheEnd() throws Exception {
        putOtaPackage(BLOCK_SIZE);

        assertNotFound(download("?size=" + BLOCK_SIZE + "&chunk=1"));
    }

    @Test
    void testDownloadWhenOtaPackageIsNotInCache() throws Exception {
        assertNotFound(download(""));
    }

    private CoapResponse download(String query) throws Exception {
        client = new CoapClient(server.getEndpoints().get(0).getUri() + "/fw/token" + query);
        client.setEndpoint(createEndpoint(Configuration.createStandardWithoutFile()));
        client.setTimeout(3000L);
        client.useEarlyNegotiation(BLOCK_SIZE);
        return client.get();
    }

    private void assertContent(CoapResponse response, byte[] expected) {
        assertThat(response).as("response of the server").isNotNull();
        assertThat(response.getCode()).isEqualTo(CoAP.ResponseCode.CONTENT);
        assertThat(response.getPayload()).isEqualTo(expected);
    }

    private void assertNotFound(CoapResponse response) {
        assertThat(response).as("response of the server").isNotNull();
        assertThat(response.getCode()).isEqualTo(CoAP.ResponseCode.NOT_FOUND);
    }

    private byte[] putOtaPackage(int size) {
        byte[] data = new byte[size];
        new Random(size).nextBytes(data);
        otaPackageDataCache.put(otaPackageId.toString(), data);
        return data;
    }

    private static TransportDeviceInfo createDeviceInfo() {
        TransportDeviceInfo deviceInfo = new TransportDeviceInfo();
        deviceInfo.setTenantId(TenantId.fromUUID(UUID.randomUUID()));
        deviceInfo.setCustomerId(new CustomerId(UUID.randomUUID()));
        deviceInfo.setDeviceId(new DeviceId(UUID.randomUUID()));
        deviceInfo.setDeviceProfileId(new DeviceProfileId(UUID.randomUUID()));
        deviceInfo.setDeviceName("Test device");
        deviceInfo.setDeviceType("default");
        return deviceInfo;
    }

    private static CoapEndpoint createEndpoint(Configuration config) {
        return CoapEndpoint.builder()
                .setConfiguration(config)
                .setInetSocketAddress(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0))
                .build();
    }

}
