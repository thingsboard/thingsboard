// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.install.lts;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.thingsboard.common.util.JacksonUtil;

import static org.assertj.core.api.Assertions.assertThat;

class V4_4_2_1MigrationTest {

    @Test
    void excludedWriteOnOriginatorResourcesAlsoExcludesRuleEngineCall() {
        JsonNode excluded = JacksonUtil.toJsonNode("""
                {"DEVICE":["WRITE"],"ALL":["WRITE","DELETE"],"DASHBOARD":["WRITE"],"ASSET":["WRITE_ATTRIBUTES"]}""");

        assertThat(V4_4_2_1Migration.excludeRuleEngineCallWhereWriteIsExcluded(excluded)).isTrue();

        assertThat(excluded).isEqualTo(JacksonUtil.toJsonNode("""
                {"DEVICE":["WRITE","RULE_ENGINE_CALL"],"ALL":["WRITE","DELETE","RULE_ENGINE_CALL"],
                 "DASHBOARD":["WRITE"],"ASSET":["WRITE_ATTRIBUTES"]}"""));
    }

    @Test
    void isIdempotent() {
        JsonNode excluded = JacksonUtil.toJsonNode("{\"ASSET\":[\"WRITE\"]}");

        assertThat(V4_4_2_1Migration.excludeRuleEngineCallWhereWriteIsExcluded(excluded)).isTrue();
        assertThat(V4_4_2_1Migration.excludeRuleEngineCallWhereWriteIsExcluded(excluded)).isFalse();
        assertThat(excluded).isEqualTo(JacksonUtil.toJsonNode("{\"ASSET\":[\"WRITE\",\"RULE_ENGINE_CALL\"]}"));
    }

    @Test
    void listThatExcludesAllOperationsIsLeftAsIs() {
        JsonNode excluded = JacksonUtil.toJsonNode("{\"DEVICE\":[\"ALL\",\"WRITE\"]}");

        assertThat(V4_4_2_1Migration.excludeRuleEngineCallWhereWriteIsExcluded(excluded)).isFalse();
    }

    @Test
    void noExcludedPermissionsMeansNothingToDo() {
        assertThat(V4_4_2_1Migration.excludeRuleEngineCallWhereWriteIsExcluded(null)).isFalse();
        assertThat(V4_4_2_1Migration.excludeRuleEngineCallWhereWriteIsExcluded(JacksonUtil.newObjectNode())).isFalse();
    }
}
