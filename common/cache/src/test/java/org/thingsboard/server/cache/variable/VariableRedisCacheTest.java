// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.cache.variable;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.jedis.JedisConnectionFactory;
import org.springframework.test.util.ReflectionTestUtils;
import org.thingsboard.server.cache.TBRedisCacheConfiguration;
import org.thingsboard.server.cache.TbRedisSerializer;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.id.VariableId;
import org.thingsboard.server.common.data.variable.Variable;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class VariableRedisCacheTest {

    @Test
    void cachedVariableRoundTripsThroughRedisSerializer() {
        VariableRedisCache cache = new VariableRedisCache(mock(TBRedisCacheConfiguration.class), null, mock(JedisConnectionFactory.class));
        @SuppressWarnings("unchecked")
        TbRedisSerializer<VariableCacheKey, Variable> serializer =
                (TbRedisSerializer<VariableCacheKey, Variable>) ReflectionTestUtils.getField(cache, "valueSerializer");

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
