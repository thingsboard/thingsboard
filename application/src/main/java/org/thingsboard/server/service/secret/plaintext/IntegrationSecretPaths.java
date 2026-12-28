// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.secret.plaintext;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.thingsboard.server.common.data.integration.IntegrationType;
import org.thingsboard.server.common.data.integration.template.FormFieldType;
import org.thingsboard.server.common.data.integration.template.TemplateField;
import org.thingsboard.server.service.integration.template.IntegrationConfigPojoRegistry;
import org.thingsboard.server.service.integration.template.IntegrationPojoSpec;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * JSON paths of integration configuration fields marked with {@code @TemplateField(secret = true, type = PASSWORD)},
 * in the form {@code <INTEGRATION_TYPE>:$.<path inside the configuration column>}.
 * Polymorphic fields contribute the paths of all their subtypes.
 */
@Component
@RequiredArgsConstructor
public class IntegrationSecretPaths {

    private static final String CONFIGURATION_PREFIX = "configuration";
    private static final int MAX_DEPTH = 10;

    private final IntegrationConfigPojoRegistry registry;

    private volatile String[] paths;

    public String[] get() {
        String[] result = paths;
        if (result == null) {
            result = collect().toArray(String[]::new);
            paths = result;
        }
        return result;
    }

    List<String> collect() {
        Set<String> out = new TreeSet<>();
        for (IntegrationType type : IntegrationType.values()) {
            for (IntegrationPojoSpec spec : registry.getSpecs(type)) {
                String prefix = spec.jsonPathPrefix();
                if (!prefix.equals(CONFIGURATION_PREFIX) && !prefix.startsWith(CONFIGURATION_PREFIX + ".")) {
                    continue; // only the configuration column is scanned
                }
                String inConfig = "$" + prefix.substring(CONFIGURATION_PREFIX.length());
                List<String> fieldPaths = new ArrayList<>();
                walk(spec.rootClass(), inConfig, fieldPaths, 0);
                fieldPaths.forEach(p -> out.add(type.name() + ":" + p));
            }
        }
        return new ArrayList<>(out);
    }

    private static void walk(Class<?> clazz, String prefix, List<String> out, int depth) {
        if (depth > MAX_DEPTH) {
            return;
        }
        for (Class<?> c = clazz; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) {
                    continue;
                }
                String path = prefix + "." + f.getName();
                TemplateField tf = f.getAnnotation(TemplateField.class);
                if (tf != null) {
                    // secret = true also marks identifiers (username, access key ID) that are typed as plain
                    // text fields: only password-typed fields hold credentials
                    if (tf.secret() && tf.type() == FormFieldType.PASSWORD) {
                        out.add(tf.path().isEmpty() ? path : prefix + "." + tf.path());
                    }
                    continue;
                }
                Class<?> declared = f.getType();
                JsonSubTypes subTypes = declared.getAnnotation(JsonSubTypes.class);
                if (declared.getAnnotation(JsonTypeInfo.class) != null && subTypes != null) {
                    for (JsonSubTypes.Type sub : subTypes.value()) {
                        walk(sub.value(), path, out, depth + 1);
                    }
                } else if (hasTemplateFields(declared)) {
                    walk(declared, path, out, depth + 1);
                }
            }
        }
    }

    private static boolean hasTemplateFields(Class<?> clazz) {
        for (Class<?> c = clazz; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (!Modifier.isStatic(f.getModifiers()) && f.getAnnotation(TemplateField.class) != null) {
                    return true;
                }
            }
        }
        return false;
    }

}
