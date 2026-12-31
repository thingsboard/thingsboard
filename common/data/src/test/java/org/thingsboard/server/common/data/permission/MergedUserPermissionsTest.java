// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.common.data.permission;

import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class MergedUserPermissionsTest {

    @Test
    void shouldAllowEverythingExceptAi_whenTheRoleAllowsAll() {
        MergedUserPermissions permissions = new MergedUserPermissions(Map.of(Resource.ALL, Set.of(Operation.ALL)), Collections.emptyMap());

        assertThat(permissions.hasGenericPermissionExceptAi(Operation.ALL)).isTrue();
        assertThat(permissions.hasGenericPermissionExceptAi(Operation.READ)).isTrue();
    }

    @Test
    void shouldAllowEverythingExceptAi_whenAllIsAllowedAndTheAiResourcesAreExcluded() {
        MergedUserPermissions permissions = new MergedUserPermissions(expandedExceptAi(Operation.ALL), Collections.emptyMap());

        assertThat(permissions.hasGenericPermission(Resource.ALL, Operation.ALL)).isFalse();
        assertThat(permissions.hasGenericPermissionExceptAi(Operation.ALL)).isTrue();
        assertThat(permissions.hasGenericPermissionExceptAi(Operation.READ)).isTrue();
    }

    @Test
    void shouldNotAllowEverything_whenAnotherResourceIsExcluded() {
        Map<Resource, Set<Operation>> generic = expandedExceptAi(Operation.ALL);
        generic.get(Resource.DEVICE).remove(Operation.WRITE);

        MergedUserPermissions permissions = new MergedUserPermissions(generic, Collections.emptyMap());

        assertThat(permissions.hasGenericPermissionExceptAi(Operation.ALL)).isFalse();
        assertThat(permissions.hasGenericPermissionExceptAi(Operation.READ)).isTrue();
    }

    @Test
    void shouldAllowReadOnly_whenReadIsAllowedOnEverythingExceptAi() {
        MergedUserPermissions permissions = new MergedUserPermissions(expandedExceptAi(Operation.READ), Collections.emptyMap());

        assertThat(permissions.hasGenericPermissionExceptAi(Operation.READ)).isTrue();
        assertThat(permissions.hasGenericPermissionExceptAi(Operation.ALL)).isFalse();
    }

    static Map<Resource, Set<Operation>> expandedExceptAi(Operation allowed) {
        Map<Resource, Set<Operation>> generic = new HashMap<>();
        for (Resource resource : Resource.values()) {
            Set<Operation> valid = Resource.operationsByResource.get(resource);
            if (resource == Resource.ALL || MergedUserPermissions.AI_RESOURCES.contains(resource) || valid == null) {
                continue;
            }
            Set<Operation> operations = new HashSet<>(valid);
            if (allowed == Operation.ALL) {
                if (operations.size() > 1) {
                    operations.remove(Operation.ALL);
                }
            } else {
                operations.retainAll(Set.of(allowed));
            }
            if (!operations.isEmpty()) {
                generic.put(resource, operations);
            }
        }
        return generic;
    }

}
