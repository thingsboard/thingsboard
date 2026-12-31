// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.transport.lwm2m.secure;

import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.asn1.x509.BasicConstraints;
import org.bouncycastle.asn1.x509.Extension;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;
import org.eclipse.californium.scandium.dtls.CertificateMessage;
import org.eclipse.californium.scandium.dtls.CertificateVerificationResult;
import org.eclipse.californium.scandium.dtls.ConnectionId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.thingsboard.server.common.msg.EncryptionUtil;
import org.thingsboard.server.common.transport.limits.TransportRateLimitService;
import org.thingsboard.server.common.transport.util.SslUtil;
import org.thingsboard.server.transport.lwm2m.config.LwM2MTransportServerConfig;
import org.thingsboard.server.transport.lwm2m.server.store.TbLwM2MDtlsSessionStore;
import org.thingsboard.server.transport.lwm2m.server.store.TbMainSecurityStore;

import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.cert.X509Certificate;
import java.util.Date;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.thingsboard.server.transport.lwm2m.server.uplink.LwM2mTypeServer.CLIENT;

class TbLwM2MDtlsCertificateVerifierTest {

    private static final InetSocketAddress PEER = new InetSocketAddress("10.0.0.1", 5686);

    private final LwM2mCredentialsSecurityInfoValidator securityInfoValidator = mock(LwM2mCredentialsSecurityInfoValidator.class);
    private final TbMainSecurityStore securityStore = mock(TbMainSecurityStore.class);
    private final TransportRateLimitService rateLimitService = mock(TransportRateLimitService.class);
    private final ConnectionId cid = new ConnectionId(new byte[]{1, 2, 3, 4});
    private TbLwM2MDtlsCertificateVerifier verifier;
    private KeyPair issuerKeys;
    private X509Certificate issuer;

    @BeforeEach
    void setUp() throws Exception {
        verifier = new TbLwM2MDtlsCertificateVerifier(mock(TbLwM2MDtlsSessionStore.class), mock(LwM2MTransportServerConfig.class),
                securityInfoValidator, securityStore, new LwM2mClientCertificateRegistry(), rateLimitService);
        issuerKeys = generateKeyPair();
        issuer = generateCertificate("CN=issuer", issuerKeys, "CN=issuer", issuerKeys, true);
    }

    @Test
    void givenChain_whenVerified_thenOnlyLeafIsLookedUp() throws Exception {
        X509Certificate leaf = generateCertificate("CN=endpoint", generateKeyPair(), "CN=issuer", issuerKeys, false);
        String leafHash = EncryptionUtil.getSha3Hash(SslUtil.getCertificateString(leaf));
        String issuerHash = EncryptionUtil.getSha3Hash(SslUtil.getCertificateString(issuer));

        CertificateVerificationResult result = verifier.verifyCertificate(cid, null, PEER, true, false, false,
                new CertificateMessage(List.of(leaf, issuer)));

        assertThat(result.getException()).isNotNull();
        verify(securityInfoValidator).getEndpointSecurityInfoByCredentialsId(leafHash, CLIENT, EncryptionUtil.getCertificateTbsHash(leaf));
        verify(securityInfoValidator, never()).getEndpointSecurityInfoByCredentialsId(eq(issuerHash), any(), any());
        verify(securityStore, never()).putX509(any());
        verify(rateLimitService).onAuthFailure(PEER);
    }

    private static KeyPair generateKeyPair() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(256);
        return generator.generateKeyPair();
    }

    private static X509Certificate generateCertificate(String subject, KeyPair subjectKeys, String issuer, KeyPair issuerKeys, boolean ca) throws Exception {
        long now = System.currentTimeMillis();
        var builder = new JcaX509v3CertificateBuilder(new X500Name(issuer), BigInteger.valueOf(now), new Date(now - TimeUnit.DAYS.toMillis(1)),
                new Date(now + TimeUnit.DAYS.toMillis(30)), new X500Name(subject), subjectKeys.getPublic());
        builder.addExtension(Extension.basicConstraints, true, new BasicConstraints(ca));
        return new JcaX509CertificateConverter().getCertificate(builder.build(new JcaContentSignerBuilder("SHA256withECDSA").build(issuerKeys.getPrivate())));
    }

}
