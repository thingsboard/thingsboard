// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.transport.lwm2m.server;

import org.eclipse.californium.scandium.dtls.CertificateMessage;
import org.eclipse.californium.scandium.dtls.CertificateVerificationResult;
import org.eclipse.californium.scandium.dtls.ConnectionId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;
import org.thingsboard.server.common.msg.EncryptionUtil;
import org.thingsboard.server.common.transport.auth.ValidateDeviceCredentialsResponse;
import org.thingsboard.server.common.transport.util.SslUtil;
import org.thingsboard.server.transport.lwm2m.bootstrap.secure.TbLwM2MDtlsBootstrapCertificateVerifier;
import org.thingsboard.server.transport.lwm2m.bootstrap.store.LwM2MBootstrapSecurityStore;
import org.thingsboard.server.transport.lwm2m.config.LwM2MTransportServerConfig;
import org.thingsboard.server.transport.lwm2m.secure.TbLwM2MSecurityInfo;
import org.thingsboard.server.transport.lwm2m.server.client.LwM2MAuthException;

import java.net.InetSocketAddress;
import java.security.cert.CertPath;
import java.security.cert.X509Certificate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
public class LwM2MDtlsBootstrapCertificateVerifierTest extends AbstractLwM2mCertificateVerifierTest {

    @Mock
    private LwM2MTransportServerConfig config;

    @Mock
    private LwM2MBootstrapSecurityStore bsSecurityStore;

    private TbLwM2MDtlsBootstrapCertificateVerifier verifier;

    private X509Certificate victimCert;
    private X509Certificate attackerLeafCert;

    @BeforeEach
    public void setup() throws Exception {
        when(config.getTrustSslCredentials()).thenReturn(null);

        verifier = new TbLwM2MDtlsBootstrapCertificateVerifier(config, bsSecurityStore);
        ReflectionTestUtils.setField(verifier, "skipValidityCheckForClientCert", false);
        verifier.init();

        victimCert = generateSelfSignedEcCert();
        attackerLeafCert = generateSelfSignedEcCert();
    }

    @Test
    public void givenChainWithAttackerLeafAndPinnedVictimCertAtIndex1_whenVerifyCertificate_thenShouldReject() throws Exception {
        String victimHash = EncryptionUtil.getSha3Hash(SslUtil.getCertificateString(victimCert));
        String attackerHash = EncryptionUtil.getSha3Hash(SslUtil.getCertificateString(attackerLeafCert));

        ValidateDeviceCredentialsResponse response = mock(ValidateDeviceCredentialsResponse.class);
        when(response.getCredentials()).thenReturn("{\"client\":{\"securityConfigClientMode\":\"X509\"}}");
        TbLwM2MSecurityInfo victimInfo = mock(TbLwM2MSecurityInfo.class);
        when(victimInfo.getMsg()).thenReturn(response);

        when(bsSecurityStore.getX509ByEndpoint(attackerHash)).thenThrow(new LwM2MAuthException());
        when(bsSecurityStore.getX509ByEndpoint(victimHash)).thenReturn(victimInfo);

        CertPath chain = toCertPath(List.of(attackerLeafCert, victimCert));
        CertificateMessage message = mock(CertificateMessage.class);
        when(message.getCertificateChain()).thenReturn(chain);

        CertificateVerificationResult result = verifier.verifyCertificate(
                mock(ConnectionId.class), null, new InetSocketAddress("127.0.0.1", 5688),
                true, false, false, message);

        assertThat(result.getException()).isNotNull();
    }
}