// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.cache.variable;

import org.junit.jupiter.api.Test;
import org.thingsboard.server.cache.TbJsonRedisSerializer;
import org.thingsboard.server.cache.TbRedisSerializer;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.id.VariableId;
import org.thingsboard.server.common.data.variable.Variable;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class VariableRedisCacheTest {

    @Test
    void cachedVariableRoundTripsThroughRedisSerializer() {
        // the serializer VariableRedisCache uses
        TbRedisSerializer<VariableCacheKey, Variable> serializer = new TbJsonRedisSerializer<>(Variable.class);

        Variable variable = new Variable(new VariableId(UUID.randomUUID()));
        variable.setCreatedTime(1700000000000L);
        variable.setTenantId(TenantId.fromUUID(UUID.randomUUID()));
        variable.setName("trendz.base-url");
        variable.setValue("https://trendz.example.com/?a=1&b=\"x\"");
        variable.setDescription("Trendz server");
        VariableCacheKey key = new VariableCacheKey(variable.getTenantId(), variable.getName());

        Variable restored = serializer.deserialize(key, serializer.serialize(variable));

        assertThat(restored).isEqualTo(variable);
        assertThat(restored.getValue()).isEqualTo(variable.getValue());
        assertThat(serializer.deserialize(key, null)).isNull();
    }

    @Test
    void cacheKeyUsesTenantIdAsRedisHashTag() {
        TenantId tenantId = TenantId.fromUUID(UUID.fromString("0b6f6a4e-9a4e-11f0-8de9-0242ac120002"));
        assertThat(new VariableCacheKey(tenantId, "site").toString()).isEqualTo("{" + tenantId + "}_site");
    }

}
