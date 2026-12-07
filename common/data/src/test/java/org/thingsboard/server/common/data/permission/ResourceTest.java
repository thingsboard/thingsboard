// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.common.data.permission;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

public class ResourceTest {

    @Test
    public void everyResourceIsRegisteredInOperationsByResource() {
        Set<Resource> missingEntries = new HashSet<>();

        for (Resource resource : Resource.values()) {
            if (resource == Resource.ALL) {
                continue;
            }
            if (!Resource.operationsByResource.containsKey(resource)) {
                missingEntries.add(resource);
            }
        }

        assertThat(missingEntries)
                .as("Resources with no entry in Resource.operationsByResource " +
                        "(missing resources are silently skipped by role permission expansion)")
                .isEmpty();
    }

    @Test
    public void ruleEngineCallIsGrantableOnEveryRuleEngineOriginatorResource() {
        Set<Resource> originators = Set.of(Resource.DEVICE, Resource.ASSET, Resource.ENTITY_VIEW, Resource.CUSTOMER,
                Resource.EDGE, Resource.TENANT, Resource.USER, Resource.DEVICE_PROFILE, Resource.ASSET_PROFILE, Resource.AGENT);
        for (Resource resource : originators) {
            assertThat(Resource.operationsByResource.get(resource))
                    .as("operations of %s", resource)
                    .contains(Operation.RULE_ENGINE_CALL);
        }
        assertThat(Resource.operationsByResource.get(Resource.ALL)).contains(Operation.RULE_ENGINE_CALL);
    }

    @Test
    public void ruleEngineCallIsNotAddedToSharedOperationSets() {
        assertThat(Operation.defaultEntityOperations).doesNotContain(Operation.RULE_ENGINE_CALL);
        assertThat(Operation.defaultCFEntityOperations).doesNotContain(Operation.RULE_ENGINE_CALL);
        assertThat(Resource.operationsByResource.get(Resource.DASHBOARD)).doesNotContain(Operation.RULE_ENGINE_CALL);
        assertThat(Resource.operationsByResource.get(Resource.RULE_CHAIN)).doesNotContain(Operation.RULE_ENGINE_CALL);
    }

    @Test
    public void ruleEngineCallIsGrantableThroughGroupRoles() {
        assertThat(Operation.RULE_ENGINE_CALL.isAllowedForGroupRole()).isTrue();
        assertThat(Operation.allowedForGroupRoleOperations).contains(Operation.RULE_ENGINE_CALL);
        assertThat(Operation.allowedForGroupOwnerOnlyOperations).doesNotContain(Operation.RULE_ENGINE_CALL);
    }

}
