// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.transport.lwm2m.bootstrap.secure;

import org.eclipse.californium.core.coap.Request;
import org.eclipse.californium.elements.EndpointContext;
import org.eclipse.californium.elements.auth.PreSharedKeyIdentity;
import org.eclipse.californium.elements.auth.X509CertPath;
import org.eclipse.leshan.core.peer.IpPeer;
import org.eclipse.leshan.core.peer.X509Identity;
import org.eclipse.leshan.core.request.BootstrapRequest;
import org.eclipse.leshan.server.bootstrap.BootstrapConfig;
import org.eclipse.leshan.server.bootstrap.BootstrapConfigStore;
import org.eclipse.leshan.server.bootstrap.BootstrapSession;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.thingsboard.server.common.transport.TransportService;
import org.thingsboard.server.common.transport.limits.TransportRateLimitService;
import org.thingsboard.server.transport.lwm2m.bootstrap.store.LwM2MBootstrapSecurityStore;
import org.thingsboard.server.transport.lwm2m.server.client.LwM2MTransportUnavailableException;

import java.net.InetSocketAddress;
import java.net.URI;
import java.security.Principal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LwM2mDefaultBootstrapSessionManagerTest {

    private static final String ENDPOINT = "endpoint";
    private static final InetSocketAddress PEER = new InetSocketAddress("10.0.0.1", 5688);
    private static final IpPeer SENDER = new IpPeer(PEER, new X509Identity(ENDPOINT));

    private final LwM2MBootstrapSecurityStore bsSecurityStore = mock(LwM2MBootstrapSecurityStore.class);
    private final TransportRateLimitService rateLimitService = mock(TransportRateLimitService.class);
    private final TbLwM2MDtlsBootstrapCertificateVerifier certificateVerifier = mock(TbLwM2MDtlsBootstrapCertificateVerifier.class);
    private final X509CertPath certPath = mock(X509CertPath.class);
    private LwM2mDefaultBootstrapSessionManager sessionManager;

    @BeforeEach
    void setUp() {
        sessionManager = new LwM2mDefaultBootstrapSessionManager(bsSecurityStore, mock(BootstrapConfigStore.class),
                mock(TransportService.class), rateLimitService, certificateVerifier);
        when(rateLimitService.checkAddress(PEER)).thenReturn(true);
        when(bsSecurityStore.getBootstrapConfigByEndpoint(ENDPOINT)).thenReturn(new BootstrapConfig());
    }

    @Test
    void givenRegisteredCertificate_whenSessionBegins_thenAuthorized() {
        when(certificateVerifier.isRegistered(certPath, PEER)).thenReturn(true);

        BootstrapSession session = begin(certPath);

        assertThat(session.isAuthorized()).isTrue();
        verify(rateLimitService).onAuthSuccess(PEER);
    }

    @Test
    void givenCertificateNotRegistered_whenSessionBegins_thenRejected() {
        when(certificateVerifier.isRegistered(certPath, PEER)).thenReturn(false);

        BootstrapSession session = begin(certPath);

        assertThat(session.isAuthorized()).isFalse();
        verify(rateLimitService).onAuthFailure(PEER);
    }

    @Test
    void givenCoreUnavailable_whenSessionBegins_thenRejectedWithoutCountingFailure() {
        when(certificateVerifier.isRegistered(certPath, PEER)).thenThrow(new LwM2MTransportUnavailableException());

        BootstrapSession session = begin(certPath);

        assertThat(session.isAuthorized()).isFalse();
        verify(rateLimitService, never()).onAuthFailure(any());
        verify(rateLimitService, never()).onAuthSuccess(any());
    }

    @Test
    void givenSessionWithoutCertificate_whenSessionBegins_thenRejected() {
        BootstrapSession session = begin(new PreSharedKeyIdentity("identity"));

        assertThat(session.isAuthorized()).isFalse();
        verify(certificateVerifier, never()).isRegistered(any(), any());
        verify(rateLimitService).onAuthFailure(PEER);
    }

    @Test
    void givenBlockedAddress_whenSessionBegins_thenRejectedWithoutLookup() {
        when(rateLimitService.checkAddress(PEER)).thenReturn(false);

        BootstrapSession session = begin(certPath);

        assertThat(session.isAuthorized()).isFalse();
        verify(certificateVerifier, never()).isRegistered(any(), any());
        verify(rateLimitService, never()).onAuthFailure(any());
        verify(rateLimitService, never()).onAuthSuccess(any());
    }

    @Test
    void givenUnsecuredRequest_whenSessionBegins_thenResultIsNotCounted() {
        begin(null, new IpPeer(PEER));

        verify(certificateVerifier, never()).isRegistered(any(), any());
        verify(rateLimitService, never()).onAuthFailure(any());
        verify(rateLimitService, never()).onAuthSuccess(any());
    }

    private BootstrapSession begin(Principal peerIdentity) {
        return begin(peerIdentity, SENDER);
    }

    private BootstrapSession begin(Principal peerIdentity, IpPeer sender) {
        EndpointContext context = mock(EndpointContext.class);
        when(context.getPeerIdentity()).thenReturn(peerIdentity);
        Request coapRequest = mock(Request.class);
        when(coapRequest.getSourceContext()).thenReturn(context);
        when(coapRequest.getLocalAddress()).thenReturn(new InetSocketAddress("10.0.0.2", 5688));
        return sessionManager.begin(new BootstrapRequest(ENDPOINT, null, null, coapRequest), sender, URI.create("coaps://10.0.0.2:5688"));
    }

}
