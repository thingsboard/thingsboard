// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.common.data.variable;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds {@code ${tbvar:name}} placeholders in a dashboard configuration.
 */
public final class VariablePlaceholders {

    public static final int NAME_MAX_LENGTH = 255;
    // The name grammar, defined once here and once in ui-ngx variable.models.ts: a lowercase latin letter, then lowercase
    // latin letters, digits, '.', '_' or '-'.
    private static final String NAME_FIRST_CHAR = "[a-z]";
    private static final String NAME_NEXT_CHAR = "[a-z0-9._-]";

    public static final Pattern NAME_PATTERN = Pattern.compile("^" + NAME_FIRST_CHAR + NAME_NEXT_CHAR + "{0," + (NAME_MAX_LENGTH - 1) + "}$");
    public static final Pattern PLACEHOLDER_PATTERN = Pattern.compile("\\$\\{tbvar:(" + NAME_FIRST_CHAR + NAME_NEXT_CHAR + "*)}");

    private static final String WIDGETS = "widgets";
    private static final String CONFIG = "config";
    private static final String SETTINGS = "settings";

    private VariablePlaceholders() {
    }

    public static boolean isValidName(String name) {
        return name != null && NAME_PATTERN.matcher(name).matches();
    }

    /**
     * Returns the names of all variables referenced from {@code widgets[*].config.settings} of the given dashboard
     * configuration. Placeholders anywhere else in the configuration are ignored. Every string value inside the
     * settings is scanned recursively (objects and arrays) and may hold several placeholders.
     */
    public static Set<String> findInWidgetSettings(JsonNode dashboardConfiguration) {
        if (dashboardConfiguration == null || !dashboardConfiguration.isObject()) {
            return Collections.emptySet();
        }
        JsonNode widgets = dashboardConfiguration.get(WIDGETS);
        if (widgets == null || !(widgets.isObject() || widgets.isArray())) {
            return Collections.emptySet();
        }
        Set<String> names = new LinkedHashSet<>();
        for (JsonNode widget : widgets) {
            JsonNode config = widget.get(CONFIG);
            if (config != null && config.isObject()) {
                collect(config.get(SETTINGS), names);
            }
        }
        return names;
    }

    private static void collect(JsonNode node, Set<String> names) {
        if (node == null) {
            return;
        }
        if (node.isTextual()) {
            addNames(node.textValue(), names);
        } else if (node.isContainerNode()) {
            for (JsonNode child : node) {
                collect(child, names);
            }
        }
    }

    private static void addNames(String value, Set<String> names) {
        if (value == null || !value.contains("${tbvar:")) {
            return;
        }
        Matcher matcher = PLACEHOLDER_PATTERN.matcher(value);
        while (matcher.find()) {
            names.add(matcher.group(1));
        }
    }

}
