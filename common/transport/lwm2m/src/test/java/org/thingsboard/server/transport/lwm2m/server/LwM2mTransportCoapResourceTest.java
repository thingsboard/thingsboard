// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-License-Identifier: Apache-2.0
package org.thingsboard.server.transport.lwm2m.server;

import org.eclipse.californium.core.coap.CoAP;
import org.eclipse.californium.core.coap.OptionSet;
import org.eclipse.californium.core.coap.Response;
import org.eclipse.californium.core.server.resources.CoapExchange;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.thingsboard.server.cache.ota.OtaPackageDataCache;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.thingsboard.server.transport.lwm2m.server.ota.DefaultLwM2MOtaUpdateService.FIRMWARE_UPDATE_COAP_RESOURCE;

class LwM2mTransportCoapResourceTest {

    private OtaPackageDataCache otaPackageDataCache;
    private LwM2mTransportCoapResource resource;

    @BeforeEach
    void setUp() {
        otaPackageDataCache = mock(OtaPackageDataCache.class);
        resource = new LwM2mTransportCoapResource(otaPackageDataCache, FIRMWARE_UPDATE_COAP_RESOURCE);
    }

    @Test
    void sendOtaDataSetsMoreFalseWhenPayloadFitsInSingleBlock() {
        UUID packageId = UUID.randomUUID();
        byte[] payload = new byte[63];
        CoapExchange exchange = mockExchangeWithBlock2(packageId, 2, 0);
        when(otaPackageDataCache.get(packageId.toString())).thenReturn(payload);

        resource.processHandleGet(exchange);

        ArgumentCaptor<Response> captor = ArgumentCaptor.forClass(Response.class);
        verify(exchange).respond(captor.capture());
        Response response = captor.getValue();
        assertThat(response.getCode()).isEqualTo(CoAP.ResponseCode.CONTENT);
        assertThat(response.getPayload()).isEqualTo(payload);
        assertThat(response.getOptions().getBlock2().getSzx()).isEqualTo(2);
        assertThat(response.getOptions().getBlock2().isM()).isFalse();
        assertThat(response.getOptions().getBlock2().getNum()).isEqualTo(0);
    }

    @Test
    void sendOtaDataSetsMoreFalseWhenPayloadEqualsBlockSize() {
        UUID packageId = UUID.randomUUID();
        byte[] payload = new byte[64];
        CoapExchange exchange = mockExchangeWithBlock2(packageId, 2, 0);
        when(otaPackageDataCache.get(packageId.toString())).thenReturn(payload);

        resource.processHandleGet(exchange);

        ArgumentCaptor<Response> captor = ArgumentCaptor.forClass(Response.class);
        verify(exchange).respond(captor.capture());
        assertThat(captor.getValue().getOptions().getBlock2().isM()).isFalse();
    }

    @Test
    void sendOtaDataSetsMoreTrueWhenPayloadExceedsBlockSize() {
        UUID packageId = UUID.randomUUID();
        byte[] payload = new byte[65];
        CoapExchange exchange = mockExchangeWithBlock2(packageId, 2, 0);
        when(otaPackageDataCache.get(packageId.toString())).thenReturn(payload);

        resource.processHandleGet(exchange);

        ArgumentCaptor<Response> captor = ArgumentCaptor.forClass(Response.class);
        verify(exchange).respond(captor.capture());
        assertThat(captor.getValue().getOptions().getBlock2().isM()).isTrue();
    }

    @Test
    void sendOtaDataRespondsNotFoundWhenPackageIsMissing() {
        UUID packageId = UUID.randomUUID();
        CoapExchange exchange = mockExchangeWithBlock2(packageId, 2, 0);
        when(otaPackageDataCache.get(packageId.toString())).thenReturn(null);

        resource.processHandleGet(exchange);

        verify(exchange).respond(CoAP.ResponseCode.NOT_FOUND);
    }

    private CoapExchange mockExchangeWithBlock2(UUID packageId, int szx, int num) {
        CoapExchange exchange = mock(CoapExchange.class);
        OptionSet options = new OptionSet()
                .addUriPath(FIRMWARE_UPDATE_COAP_RESOURCE)
                .addUriPath(packageId.toString())
                .setBlock2(szx, false, num);
        when(exchange.getRequestOptions()).thenReturn(options);
        return exchange;
    }
}
