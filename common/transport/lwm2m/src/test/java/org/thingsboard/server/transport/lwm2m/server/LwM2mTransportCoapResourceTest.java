// SPDX-FileCopyrightText: Copyright The Thingsboard Authors
// SPDX-License-Identifier: Apache-2.0
package org.thingsboard.server.transport.lwm2m.server;

import org.eclipse.californium.core.CoapClient;
import org.eclipse.californium.core.CoapResponse;
import org.eclipse.californium.core.CoapServer;
import org.eclipse.californium.core.coap.BlockOption;
import org.eclipse.californium.core.coap.CoAP;
import org.eclipse.californium.core.coap.Request;
import org.eclipse.californium.core.config.CoapConfig;
import org.eclipse.californium.core.network.CoapEndpoint;
import org.eclipse.californium.elements.config.Configuration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.thingsboard.server.cache.ota.OtaPackageDataCache;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.Arrays;
import java.util.Random;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.thingsboard.server.transport.lwm2m.server.ota.DefaultLwM2MOtaUpdateService.FIRMWARE_UPDATE_COAP_RESOURCE;

class LwM2mTransportCoapResourceTest {

    private static final int BLOCK_SIZE = 64;

    private final UUID otaPackageId = UUID.randomUUID();

    private OtaPackageDataCache otaPackageDataCache;
    private CoapServer server;
    private CoapClient client;

    @BeforeEach
    void setUp() {
        CoapConfig.register();
        otaPackageDataCache = mock(OtaPackageDataCache.class);
        Configuration serverConfig = Configuration.createStandardWithoutFile();
        serverConfig.set(CoapConfig.BLOCKWISE_STRICT_BLOCK2_OPTION, true);
        server = new CoapServer(serverConfig);
        server.addEndpoint(createEndpoint(serverConfig));
        server.add(new LwM2mTransportCoapResource(otaPackageDataCache, FIRMWARE_UPDATE_COAP_RESOURCE));
        server.start();

        client = new CoapClient(server.getEndpoints().get(0).getUri() + "/" + FIRMWARE_UPDATE_COAP_RESOURCE + "/" + otaPackageId);
        client.setEndpoint(createEndpoint(Configuration.createStandardWithoutFile()));
        client.setTimeout(3000L);
    }

    @AfterEach
    void tearDown() {
        client.shutdown();
        client.getEndpoint().destroy();
        server.destroy();
    }

    @ParameterizedTest
    @ValueSource(ints = {1, BLOCK_SIZE - 1, BLOCK_SIZE, BLOCK_SIZE + 1, 2 * BLOCK_SIZE, 10 * BLOCK_SIZE, 5000})
    void testDownloadWithBlock2Option(int size) throws Exception {
        byte[] data = mockOtaPackage(size);
        client.useEarlyNegotiation(BLOCK_SIZE);

        CoapResponse response = client.get();

        assertThat(response).isNotNull();
        assertThat(response.getCode()).isEqualTo(CoAP.ResponseCode.CONTENT);
        assertThat(response.getPayload()).isEqualTo(data);
    }

    @Test
    void testDownloadSingleBlock() throws Exception {
        byte[] data = mockOtaPackage(3 * BLOCK_SIZE);
        Request request = Request.newGet();
        request.getOptions().setBlock2(BlockOption.size2Szx(BLOCK_SIZE), false, 1);

        CoapResponse response = client.advanced(request);

        assertThat(response).isNotNull();
        assertThat(response.getCode()).isEqualTo(CoAP.ResponseCode.CONTENT);
        assertThat(response.getPayload()).isEqualTo(Arrays.copyOfRange(data, BLOCK_SIZE, 2 * BLOCK_SIZE));
    }

    @Test
    void testDownloadWithoutBlock2Option() throws Exception {
        byte[] data = mockOtaPackage(5000);

        CoapResponse response = client.get();

        assertThat(response).isNotNull();
        assertThat(response.getCode()).isEqualTo(CoAP.ResponseCode.CONTENT);
        assertThat(response.getPayload()).isEqualTo(data);
    }

    @Test
    void testDownloadWhenOtaPackageIsNotInCache() throws Exception {
        CoapResponse response = client.get();

        assertThat(response).as("response of the server").isNotNull();
        assertThat(response.getCode()).isEqualTo(CoAP.ResponseCode.NOT_FOUND);
    }

    private byte[] mockOtaPackage(int size) {
        byte[] data = new byte[size];
        new Random(size).nextBytes(data);
        given(otaPackageDataCache.get(otaPackageId.toString())).willReturn(data);
        return data;
    }

    private static CoapEndpoint createEndpoint(Configuration config) {
        return CoapEndpoint.builder()
                .setConfiguration(config)
                .setInetSocketAddress(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0))
                .build();
    }

}
