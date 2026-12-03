// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.common.data.variable;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class VariablePlaceholdersTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void findsWholeValuePlaceholder() throws Exception {
        assertThat(VariablePlaceholders.findInWidgetSettings(dashboard("{\"url\": \"${tbvar:api.url}\"}")))
                .containsExactly("api.url");
    }

    @Test
    void findsPlaceholderInsideLongerText() throws Exception {
        assertThat(VariablePlaceholders.findInWidgetSettings(dashboard("{\"title\": \"Status of ${tbvar:site_name} (live)\"}")))
                .containsExactly("site_name");
    }

    @Test
    void findsSeveralPlaceholdersInOneString() throws Exception {
        assertThat(VariablePlaceholders.findInWidgetSettings(dashboard("{\"url\": \"https://${tbvar:host}:${tbvar:port}/${tbvar:host}/x\"}")))
                .containsExactlyInAnyOrder("host", "port");
    }

    @Test
    void walksNestedObjectsAndArrays() throws Exception {
        String settings = "{\"a\": {\"b\": [\"${tbvar:in-array}\", {\"c\": \"${tbvar:deep.0}\"}, 5, true, null]}, \"n\": 1}";
        assertThat(VariablePlaceholders.findInWidgetSettings(dashboard(settings)))
                .containsExactlyInAnyOrder("in-array", "deep.0");
    }

    @Test
    void collectsAcrossWidgets() throws Exception {
        JsonNode config = MAPPER.readTree("{\"widgets\": {" +
                "\"w1\": {\"config\": {\"settings\": {\"x\": \"${tbvar:one}\"}}}," +
                "\"w2\": {\"config\": {\"settings\": {\"y\": \"${tbvar:two}\"}}}," +
                "\"w3\": {\"config\": {}}," +
                "\"w4\": {}}}");
        assertThat(VariablePlaceholders.findInWidgetSettings(config)).containsExactlyInAnyOrder("one", "two");
    }

    @Test
    void supportsWidgetsAsArray() throws Exception {
        JsonNode config = MAPPER.readTree("{\"widgets\": [{\"config\": {\"settings\": {\"x\": \"${tbvar:one}\"}}}]}");
        assertThat(VariablePlaceholders.findInWidgetSettings(config)).containsExactly("one");
    }

    @Test
    void ignoresPlaceholdersOutsideOfSettings() throws Exception {
        JsonNode config = MAPPER.readTree("{" +
                "\"description\": \"${tbvar:dashboard_level}\"," +
                "\"states\": {\"default\": {\"name\": \"${tbvar:state_name}\"}}," +
                "\"entityAliases\": {\"a\": {\"alias\": \"${tbvar:alias}\"}}," +
                "\"widgets\": {\"w1\": {" +
                "  \"config\": {\"title\": \"${tbvar:widget_title}\", \"datasources\": [{\"name\": \"${tbvar:ds}\"}]," +
                "    \"settings\": {\"x\": \"${tbvar:inside}\"}}," +
                "  \"typeFullFqn\": \"${tbvar:fqn}\"}}}");
        assertThat(VariablePlaceholders.findInWidgetSettings(config)).containsExactly("inside");
    }

    @Test
    void ignoresMalformedPlaceholders() throws Exception {
        String settings = "{\"a\": \"${tbvar:Upper}\", \"b\": \"${tbvar:}\", \"c\": \"$var:x}\", \"d\": \"${tbvar:-x}\", " +
                "\"e\": \"${secret:s;type:TEXT}\", \"f\": \"${tbvar:ok\"}";
        assertThat(VariablePlaceholders.findInWidgetSettings(dashboard(settings))).isEmpty();
    }

    @Test
    void ignoresDataKeyPatterns() throws Exception {
        // ${key:N} formats a data key with N decimals: neither a key named "var" nor one named "tbvar" may be taken for a variable
        String settings = "{\"a\": \"<b>${var:2}</b>\", \"b\": \"${var:abc}\", \"c\": \"${var:temperature}\", " +
                "\"d\": \"${tbvar:0}\", \"e\": \"${tbvar:12}\"}";
        assertThat(VariablePlaceholders.findInWidgetSettings(dashboard(settings))).isEmpty();
    }

    @Test
    void handlesMissingOrEmptyConfiguration() throws Exception {
        assertThat(VariablePlaceholders.findInWidgetSettings(null)).isEmpty();
        assertThat(VariablePlaceholders.findInWidgetSettings(MAPPER.readTree("{}"))).isEmpty();
        assertThat(VariablePlaceholders.findInWidgetSettings(MAPPER.readTree("\"text\""))).isEmpty();
        assertThat(VariablePlaceholders.findInWidgetSettings(MAPPER.readTree("{\"widgets\": \"x\"}"))).isEmpty();
    }

    @Test
    void validatesNames() {
        assertThat(VariablePlaceholders.isValidName("a")).isTrue();
        assertThat(VariablePlaceholders.isValidName("abc.def_g-h0")).isTrue();
        assertThat(VariablePlaceholders.isValidName("0abc")).isFalse();
        assertThat(VariablePlaceholders.isValidName("2")).isFalse();
        assertThat(VariablePlaceholders.isValidName("a".repeat(255))).isTrue();
        assertThat(VariablePlaceholders.isValidName("a".repeat(256))).isFalse();
        assertThat(VariablePlaceholders.isValidName("")).isFalse();
        assertThat(VariablePlaceholders.isValidName(null)).isFalse();
        assertThat(VariablePlaceholders.isValidName("Abc")).isFalse();
        assertThat(VariablePlaceholders.isValidName(".abc")).isFalse();
        assertThat(VariablePlaceholders.isValidName("_abc")).isFalse();
        assertThat(VariablePlaceholders.isValidName("a b")).isFalse();
        assertThat(VariablePlaceholders.isValidName("a}")).isFalse();
    }

    private static JsonNode dashboard(String settings) throws Exception {
        return MAPPER.readTree("{\"widgets\": {\"w1\": {\"config\": {\"settings\": " + settings + "}}}}");
    }

}
