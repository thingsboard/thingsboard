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
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.DeviceProfile;
import org.thingsboard.server.common.data.device.credentials.lwm2m.X509ClientCredential;
import org.thingsboard.server.common.msg.EncryptionUtil;
import org.thingsboard.server.common.transport.auth.ValidateDeviceCredentialsResponse;
import org.thingsboard.server.common.transport.util.SslUtil;
import org.thingsboard.server.transport.lwm2m.config.LwM2MTransportServerConfig;
import org.thingsboard.server.transport.lwm2m.secure.LwM2mCredentialsSecurityInfoValidator;
import org.thingsboard.server.transport.lwm2m.secure.TbLwM2MDtlsCertificateVerifier;
import org.thingsboard.server.transport.lwm2m.secure.TbLwM2MSecurityInfo;
import org.thingsboard.server.transport.lwm2m.secure.credentials.LwM2MClientCredentials;
import org.thingsboard.server.transport.lwm2m.server.client.LwM2MAuthException;
import org.thingsboard.server.transport.lwm2m.server.store.TbLwM2MDtlsSessionStore;
import org.thingsboard.server.transport.lwm2m.server.store.TbMainSecurityStore;

import java.net.InetSocketAddress;
import java.security.cert.CertPath;
import java.security.cert.X509Certificate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.thingsboard.server.transport.lwm2m.server.uplink.LwM2mTypeServer.CLIENT;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
public class LwM2MDtlsCertificateVerifierTest extends AbstractLwM2mCertificateVerifierTest {

    @Mock
    private TbLwM2MDtlsSessionStore sessionStorage;

    @Mock
    private LwM2MTransportServerConfig config;

    @Mock
    private LwM2mCredentialsSecurityInfoValidator securityInfoValidator;

    @Mock
    private TbMainSecurityStore securityStore;

    private TbLwM2MDtlsCertificateVerifier verifier;

    private X509Certificate victimCert;
    private X509Certificate attackerLeafCert;

    @BeforeEach
    public void setup() throws Exception {
        when(config.getTrustSslCredentials()).thenReturn(null);

        verifier = new TbLwM2MDtlsCertificateVerifier(sessionStorage, config, securityInfoValidator, securityStore);
        ReflectionTestUtils.setField(verifier, "skipValidityCheckForClientCert", false);
        verifier.init();

        victimCert = generateSelfSignedEcCert();
        attackerLeafCert = generateSelfSignedEcCert();
    }

    @Test
    public void givenChainWithAttackerLeafAndPinnedVictimCertAtIndex1_whenVerifyCertificate_thenShouldRejectAndNotStoreSession() throws Exception {
        String victimPem = SslUtil.getCertificateString(victimCert);
        String victimHash = EncryptionUtil.getSha3Hash(victimPem);
        String attackerHash = EncryptionUtil.getSha3Hash(SslUtil.getCertificateString(attackerLeafCert));

        TbLwM2MSecurityInfo victimSecurityInfo = buildVictimSecurityInfo(victimPem);

        when(securityInfoValidator.getEndpointSecurityInfoByCredentialsId(attackerHash, CLIENT))
                .thenThrow(new LwM2MAuthException());
        when(securityInfoValidator.getEndpointSecurityInfoByCredentialsId(victimHash, CLIENT))
                .thenReturn(victimSecurityInfo);

        CertPath chain = toCertPath(List.of(attackerLeafCert, victimCert));
        CertificateMessage message = mock(CertificateMessage.class);
        when(message.getCertificateChain()).thenReturn(chain);

        CertificateVerificationResult result = verifier.verifyCertificate(
                mock(ConnectionId.class), null, new InetSocketAddress("127.0.0.1", 5686),
                true, false, false, message);

        assertThat(result.getException()).isNotNull();
        verify(sessionStorage, never()).put(any(), any());
        verify(securityStore, never()).putX509(any());
    }

    private TbLwM2MSecurityInfo buildVictimSecurityInfo(String certPem) {
        X509ClientCredential clientCredential = new X509ClientCredential();
        clientCredential.setEndpoint(ENDPOINT);
        clientCredential.setCert(certPem);

        LwM2MClientCredentials clientCredentials = new LwM2MClientCredentials();
        clientCredentials.setClient(clientCredential);

        ValidateDeviceCredentialsResponse response = mock(ValidateDeviceCredentialsResponse.class);
        when(response.getCredentials()).thenReturn(JacksonUtil.toString(clientCredentials));
        when(response.getDeviceProfile()).thenReturn(mock(DeviceProfile.class));
        when(response.hasDeviceInfo()).thenReturn(true);

        TbLwM2MSecurityInfo info = mock(TbLwM2MSecurityInfo.class);
        when(info.getMsg()).thenReturn(response);
        return info;
    }
}