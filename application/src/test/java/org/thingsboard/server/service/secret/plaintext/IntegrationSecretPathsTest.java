// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.secret.plaintext;

import org.junit.jupiter.api.Test;
import org.thingsboard.server.service.integration.template.IntegrationConfigPojoRegistry;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class IntegrationSecretPathsTest {

    private final IntegrationSecretPaths paths = new IntegrationSecretPaths(new IntegrationConfigPojoRegistry());

    @Test
    void collectsSecretFieldsOfAllIntegrationTypesAndSubtypes() {
        List<String> collected = paths.collect();

        assertThat(collected)
                .contains("MQTT:$.clientConfiguration.credentials.password")
                .contains("TTN:$.clientConfiguration.credentials.password")
                .allSatisfy(path -> assertThat(path).matches("[A-Z0-9_]+:\\$\\.[A-Za-z0-9_.]+"))
                .doesNotHaveDuplicates();
        // secret = true identifiers typed as plain text are not credentials
        assertThat(collected).noneMatch(path -> path.endsWith(".username") || path.endsWith("AccessKeyId"));
        // password-typed certificates stay: the SQL skips public certificates by their value
        assertThat(collected).contains("MQTT:$.clientConfiguration.credentials.caCert");
        // the integration "secret" column and name are not configuration fields
        assertThat(collected).noneMatch(path -> path.endsWith(":$.name") || path.endsWith(":$.secret"));
        assertThat(paths.get()).containsExactlyElementsOf(collected);
    }

}
