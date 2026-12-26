// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-License-Identifier: Apache-2.0
package org.thingsboard.server.transport.coap;

import org.eclipse.californium.core.coap.CoAP;
import org.eclipse.californium.core.coap.OptionSet;
import org.eclipse.californium.core.coap.Response;
import org.eclipse.californium.core.server.resources.CoapExchange;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.thingsboard.server.common.data.ota.OtaPackageType;

import java.util.concurrent.ExecutorService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OtaPackageTransportResourceTest {

    private OtaPackageTransportResource resource;

    @BeforeEach
    void setUp() {
        CoapTransportContext transportContext = mock(CoapTransportContext.class);
        ExecutorService executor = mock(ExecutorService.class);
        doAnswer(invocation -> {
            ((Runnable) invocation.getArgument(0)).run();
            return null;
        }).when(executor).submit(any(Runnable.class));
        when(transportContext.getExecutor()).thenReturn(executor);
        resource = new OtaPackageTransportResource(transportContext, OtaPackageType.FIRMWARE);
    }

    @Test
    void respondOtaPackageSetsMoreFalseWhenChunkFitsInSingleBlock() {
        byte[] payload = new byte[2];
        CoapExchange exchange = mockExchangeWithBlock2(5, 0);

        resource.respondOtaPackage(exchange, payload);

        ArgumentCaptor<Response> captor = ArgumentCaptor.forClass(Response.class);
        verify(exchange).respond(captor.capture());
        Response response = captor.getValue();
        assertThat(response.getCode()).isEqualTo(CoAP.ResponseCode.CONTENT);
        assertThat(response.getPayload()).isEqualTo(payload);
        assertThat(response.getOptions().getBlock2().getSzx()).isEqualTo(5);
        assertThat(response.getOptions().getBlock2().isM()).isFalse();
        assertThat(response.getOptions().getBlock2().getNum()).isEqualTo(0);
    }

    @Test
    void respondOtaPackageSetsMoreFalseWhenChunkEqualsBlockSize() {
        byte[] payload = new byte[512];
        CoapExchange exchange = mockExchangeWithBlock2(5, 0);

        resource.respondOtaPackage(exchange, payload);

        ArgumentCaptor<Response> captor = ArgumentCaptor.forClass(Response.class);
        verify(exchange).respond(captor.capture());
        assertThat(captor.getValue().getOptions().getBlock2().isM()).isFalse();
    }

    @Test
    void respondOtaPackageSetsMoreTrueWhenChunkExceedsBlockSize() {
        byte[] payload = new byte[1024];
        CoapExchange exchange = mockExchangeWithBlock2(5, 0);

        resource.respondOtaPackage(exchange, payload);

        ArgumentCaptor<Response> captor = ArgumentCaptor.forClass(Response.class);
        verify(exchange).respond(captor.capture());
        assertThat(captor.getValue().getOptions().getBlock2().isM()).isTrue();
    }

    @Test
    void respondOtaPackageRespondsNotFoundWhenDataIsMissingOrEmpty() {
        CoapExchange nullExchange = mockExchangeWithBlock2(5, 0);
        resource.respondOtaPackage(nullExchange, null);
        verify(nullExchange).respond(CoAP.ResponseCode.NOT_FOUND);

        CoapExchange emptyExchange = mockExchangeWithBlock2(5, 0);
        resource.respondOtaPackage(emptyExchange, new byte[0]);
        verify(emptyExchange).respond(CoAP.ResponseCode.NOT_FOUND);
    }

    private CoapExchange mockExchangeWithBlock2(int szx, int num) {
        CoapExchange exchange = mock(CoapExchange.class);
        OptionSet options = new OptionSet().setBlock2(szx, false, num);
        when(exchange.getRequestOptions()).thenReturn(options);
        return exchange;
    }
}
