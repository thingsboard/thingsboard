// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-License-Identifier: Apache-2.0
package org.thingsboard.server.transport.lwm2m.utils;

import org.eclipse.californium.elements.config.Configuration;
import org.eclipse.californium.scandium.config.DtlsConfig;
import org.eclipse.californium.scandium.dtls.MaxFragmentLengthExtension;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.eclipse.californium.scandium.config.DtlsConfig.DTLS_MAX_FRAGMENT_LENGTH;
import static org.eclipse.californium.scandium.config.DtlsConfig.DTLS_MAX_TRANSMISSION_UNIT;
import static org.thingsboard.server.transport.lwm2m.utils.LwM2MTransportUtil.setDtlsConnectorConfigMtu;

public class LwM2MTransportUtilDtlsConfigTest {

    @BeforeAll
    public static void registerDtlsConfig() {
        DtlsConfig.register();
    }

    @Test
    public void whenZero_thenCaliforniumDefaultsAreKept() {
        Configuration config = new Configuration();
        Integer defaultMtu = config.get(DTLS_MAX_TRANSMISSION_UNIT);
        MaxFragmentLengthExtension.Length defaultFragmentLength = config.get(DTLS_MAX_FRAGMENT_LENGTH);

        setDtlsConnectorConfigMtu(config, 0, 0);

        assertThat(config.get(DTLS_MAX_TRANSMISSION_UNIT)).isEqualTo(defaultMtu).isNull();
        assertThat(config.get(DTLS_MAX_FRAGMENT_LENGTH)).isEqualTo(defaultFragmentLength).isNull();
    }

    @Test
    public void whenSet_thenMtuAndFragmentLengthAreApplied() {
        Configuration config = new Configuration();

        setDtlsConnectorConfigMtu(config, 1024, 1024);

        assertThat(config.get(DTLS_MAX_TRANSMISSION_UNIT)).isEqualTo(1024);
        assertThat(config.get(DTLS_MAX_FRAGMENT_LENGTH)).isEqualTo(MaxFragmentLengthExtension.Length.BYTES_1024);
    }

    @Test
    public void whenUnsupportedFragmentLength_thenItIsIgnored() {
        Configuration config = new Configuration();

        setDtlsConnectorConfigMtu(config, 0, 1000);

        assertThat(config.get(DTLS_MAX_FRAGMENT_LENGTH)).isNull();
    }

}
