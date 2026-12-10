// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.common.data.permission;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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

    // Exactly the resources AccessValidator.validate can check as a rule engine originator, and ALL; every other
    // resource must not offer the operation. V4_4_2_1Migration pins the same list for the roles it rewrites.
    @Test
    public void ruleEngineCallIsGrantableOnExactlyTheRuleEngineOriginatorResources() {
        Set<Resource> withRuleEngineCall = Resource.operationsByResource.entrySet().stream()
                .filter(e -> e.getValue().contains(Operation.RULE_ENGINE_CALL))
                .map(Map.Entry::getKey)
                .collect(Collectors.toSet());

        assertThat(withRuleEngineCall).containsExactlyInAnyOrder(Resource.ALL,
                Resource.DEVICE, Resource.ASSET, Resource.ENTITY_VIEW, Resource.CUSTOMER, Resource.EDGE,
                Resource.TENANT, Resource.USER, Resource.DEVICE_PROFILE, Resource.ASSET_PROFILE, Resource.AGENT);
    }

    @Test
    public void ruleEngineOriginatorOperationSetsAreImmutable() {
        assertThatThrownBy(() -> Operation.ruleEngineOriginatorOperations.add(Operation.IMPERSONATE))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> Operation.ruleEngineOriginatorCFOperations.add(Operation.IMPERSONATE))
                .isInstanceOf(UnsupportedOperationException.class);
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
