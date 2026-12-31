// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.transport.lwm2m.server;

import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.cert.X509v3CertificateBuilder;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.operator.ContentSigner;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;

import java.math.BigInteger;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.cert.CertPath;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.ECGenParameterSpec;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.List;

public abstract class AbstractLwM2mCertificateVerifierTest {

    protected static final String ENDPOINT = "CN=victim-lwm2m-endpoint";
    protected static final long NOT_BEFORE_DAYS = 1L;
    protected static final long VALIDITY_DAYS = 30L;

    protected CertPath toCertPath(List<X509Certificate> certs) throws Exception {
        CertificateFactory cf = CertificateFactory.getInstance("X.509");
        return cf.generateCertPath(certs);
    }

    /**
        Generates a distinct self-signed EC certificate on each call (fresh key pair, serial number, signature,
        and hash) even with the same subject DN and validity window, allowing tests to model an unregistered
        attacker certificate alongside a registered victim certificate.
    **/
    protected X509Certificate generateSelfSignedEcCert() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
        kpg.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair kp = kpg.generateKeyPair();

        Instant now = Instant.now();
        Date notBefore = Date.from(now.minus(NOT_BEFORE_DAYS, ChronoUnit.DAYS));
        Date notAfter = Date.from(now.plus(VALIDITY_DAYS, ChronoUnit.DAYS));

        X500Name name = new X500Name(ENDPOINT);
        X509v3CertificateBuilder builder = new JcaX509v3CertificateBuilder(
                name,
                BigInteger.valueOf(System.nanoTime()),
                notBefore,
                notAfter,
                name,
                kp.getPublic()
        );
        ContentSigner signer = new JcaContentSignerBuilder("SHA256withECDSA").build(kp.getPrivate());
        return new JcaX509CertificateConverter().getCertificate(builder.build(signer));
    }
}
