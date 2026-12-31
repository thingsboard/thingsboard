// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
package org.thingsboard.server.common.msg;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EncryptionUtilTest {

    private static final String CERTIFICATE =
            "MIIByjCCAXCgAwIBAgIUfdcNfD36EdAyhhPvvTXVaaNic5wwCgYIKoZIzj0EAwIwLzELMAkGA1UECgwCUUExIDAeBgNVBAMMF1FB" +
            "IENvQVAgSW50ZXJtZWRpYXRlIENBMB4XDTI2MTIyMTExNTU1OFoXDTI3MTIyMTExNTU1OFowJzELMAkGA1UECgwCUUExGDAWBgNV" +
            "BAMMD3FhLWNvYXAtdW5ib3VuZDBZMBMGByqGSM49AgEGCCqGSM49AwEHA0IABKmKqnEDjYz841Kl9jeniuyM7tLASWcDkmGv58Jz" +
            "s2F9mh6q7dVr/WCzTwA2/pPRQLASGU5eb4/79IsZawBQrOOjcjBwMAkGA1UdEwQCMAAwDgYDVR0PAQH/BAQDAgeAMBMGA1UdJQQM" +
            "MAoGCCsGAQUFBwMCMB0GA1UdDgQWBBTNowSAMUF28Bzo3KW8zZjWuxYyzzAfBgNVHSMEGDAWgBQW7LGyMXTErWVXRAqKLWwsfX1u" +
            "HTAKBggqhkjOPQQDAgNIADBFAiEAheicDLQiXt9bmmawzB1dvBE6+hSk+u1dGtvGbPNjTBICIC2TWEROdpjTzWHzpWYeTaFrmJz6" +
            "ippwaluFV+bkDd3D";

    @Test
    void getSha3Hash256Size() {
        assertThat(EncryptionUtil.getSha3Hash("ThingsBoard"))
                .isEqualTo("281c7ba06d0ac2ff651fa968572f26a38c96225ea54644522837b54b9c6144f7");
    }

    @Test
    void getCertificateTbsHashCoversSignedContentOnly() throws Exception {
        X509Certificate certificate = (X509Certificate) CertificateFactory.getInstance("X.509")
                .generateCertificate(new ByteArrayInputStream(Base64.getDecoder().decode(CERTIFICATE)));

        String tbsHash = EncryptionUtil.getCertificateTbsHash(certificate);

        assertThat(tbsHash).isEqualTo(EncryptionUtil.getSha3Hash(Base64.getEncoder().encodeToString(certificate.getTBSCertificate())));
        assertThat(tbsHash).isNotEqualTo(EncryptionUtil.getSha3Hash(CERTIFICATE));
    }

    @Test
    void getCertificateTbsHashIgnoresPemArmor() throws Exception {
        String pem = "-----BEGIN CERTIFICATE-----\n" + CERTIFICATE.replaceAll("(.{64})", "$1\n") + "\n-----END CERTIFICATE-----\n";

        assertThat(EncryptionUtil.getCertificateTbsHash(pem)).isEqualTo(EncryptionUtil.getCertificateTbsHash(CERTIFICATE));
    }

    @Test
    void getCertificateTbsHashRejectsInvalidCertificate() {
        assertThatThrownBy(() -> EncryptionUtil.getCertificateTbsHash("not a certificate")).isInstanceOf(CertificateException.class);
        assertThatThrownBy(() -> EncryptionUtil.getCertificateTbsHash("AAAA")).isInstanceOf(CertificateException.class);
    }

}
