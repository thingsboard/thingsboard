// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
package org.thingsboard.server.service.subscription;

import org.apache.commons.lang3.RandomStringUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.apache.commons.lang3.RandomUtils;
import org.thingsboard.server.common.data.id.DeviceId;
import org.thingsboard.server.common.data.id.EntityId;
import org.thingsboard.server.common.data.kv.BasicTsKvEntry;
import org.thingsboard.server.common.data.kv.LongDataEntry;
import org.thingsboard.server.common.data.kv.TsKvEntry;
import org.thingsboard.server.common.data.page.PageData;
import org.thingsboard.server.common.data.query.EntityData;
import org.thingsboard.server.common.data.query.EntityKeyType;
import org.thingsboard.server.common.data.query.TsValue;
import org.thingsboard.server.service.ws.WebSocketService;
import org.thingsboard.server.service.ws.WebSocketSessionRef;
import org.thingsboard.server.service.ws.telemetry.cmd.v2.CmdUpdate;
import org.thingsboard.server.service.ws.telemetry.cmd.v2.EntityDataUpdate;
import org.thingsboard.server.service.ws.telemetry.sub.TelemetrySubscriptionUpdate;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;

@ExtendWith(MockitoExtension.class)
public class TbEntityDataSubCtxTest {

    private final DeviceId deviceId = new DeviceId(UUID.randomUUID());

    private final Integer cmdId = RandomUtils.secure().randomInt();
    private final Integer subscriptionId = RandomUtils.secure().randomInt();
    private final String serviceId = RandomStringUtils.secure().nextAlphanumeric(10);
    private final String sessionId = RandomStringUtils.secure().nextAlphanumeric(10);

    private final int maxEntitiesPerDataSubscription = 100;

    private TbEntityDataSubCtx subCtx;
    @Mock
    private WebSocketService webSocketService;
    @Mock
    private WebSocketSessionRef webSocketSessionRef;

    @BeforeEach
    public void setUp() {
        lenient().when(webSocketSessionRef.getSessionId()).thenReturn(sessionId);
        subCtx = new TbEntityDataSubCtx(serviceId, webSocketService, mock(), mock(), mock(), mock(), webSocketSessionRef, cmdId, maxEntitiesPerDataSubscription);

        Map<Integer, EntityId> subToEntityIdMap = new HashMap<>();
        subToEntityIdMap.put(subscriptionId, deviceId);
        ReflectionTestUtils.setField(subCtx, "subToEntityIdMap", subToEntityIdMap);

        long now = System.currentTimeMillis();
        long oldTs = now - 1_000_000;

        Map<String, TsValue> latestCtxValues = new HashMap<>();
        latestCtxValues.put("key", new TsValue(oldTs, "15"));
        Map<EntityKeyType, Map<String, TsValue>> latest = new HashMap<>();
        latest.put(EntityKeyType.TIME_SERIES, latestCtxValues);

        EntityData entityData = new EntityData();
        entityData.setEntityId(deviceId);
        entityData.setLatest(latest);

        PageData<EntityData> data = new PageData<>(List.of(entityData), 1, 1, true);
        ReflectionTestUtils.setField(subCtx, "data", data);
    }

    @Test
    public void testSendLatestWsMsg() {
        long ts = System.currentTimeMillis();
        List<TsKvEntry> telemetry = List.of(
                new BasicTsKvEntry(ts - 50000, new LongDataEntry("key", 42L), 34L),
                new BasicTsKvEntry(ts - 20000, new LongDataEntry("key", 17L), 78L)
        );

        TelemetrySubscriptionUpdate subUpdate = new TelemetrySubscriptionUpdate(subscriptionId, telemetry);

        subCtx.sendWsMsg(sessionId, subUpdate, EntityKeyType.TIME_SERIES, true);

        Map<EntityKeyType, Map<String, TsValue>> expectedLatest = new HashMap<>();
        Map<String, TsValue> expectedLatestCtxValues = new HashMap<>();
        expectedLatestCtxValues.put("key", new TsValue(ts - 20000, "17")); // use latest telemetry
        expectedLatest.put(EntityKeyType.TIME_SERIES, expectedLatestCtxValues);

        EntityData expectedEntityData = new EntityData();
        expectedEntityData.setEntityId(deviceId);
        expectedEntityData.setLatest(expectedLatest);

        List<EntityData> expected = List.of(expectedEntityData);

        ArgumentCaptor<CmdUpdate> cmdUpdateCaptor = ArgumentCaptor.forClass(CmdUpdate.class);
        then(webSocketService).should().sendUpdate(eq(sessionId), cmdUpdateCaptor.capture());
        CmdUpdate cmdUpdate = cmdUpdateCaptor.getValue();
        assertThat(cmdUpdate).isInstanceOf(EntityDataUpdate.class);
        EntityDataUpdate entityDataUpdate = (EntityDataUpdate) cmdUpdate;
        assertThat(entityDataUpdate.getCmdId()).isEqualTo(cmdId);
        assertThat(entityDataUpdate.getData()).isNull();
        assertThat(entityDataUpdate.getUpdate()).isEqualTo(expected);
        assertThat(entityDataUpdate.getAllowedEntities()).isEqualTo(maxEntitiesPerDataSubscription);
    }

    @Test
    public void shouldSendOnlyChangedEntity_whenEntityFieldValueChanged() {
        DeviceId otherId = new DeviceId(UUID.randomUUID());
        setCurrentData(entityWithFields(deviceId, "name", "Thermostat"), entityWithFields(otherId, "name", "Pump"));
        Map<String, TsValue> changedFields = Map.of("name", new TsValue(2L, "Thermostat 2"));

        subCtx.onSameEntities(Map.of(
                deviceId, new EntityData(deviceId, false, false, Map.of(EntityKeyType.ENTITY_FIELD, changedFields), null),
                otherId, entityWithFields(otherId, "name", "Pump")));

        ArgumentCaptor<CmdUpdate> cmdUpdateCaptor = ArgumentCaptor.forClass(CmdUpdate.class);
        then(webSocketService).should().sendUpdate(eq(sessionId), cmdUpdateCaptor.capture());
        EntityDataUpdate update = (EntityDataUpdate) cmdUpdateCaptor.getValue();
        assertThat(update.getCmdId()).isEqualTo(cmdId);
        assertThat(update.getData()).isNull();
        assertThat(update.getUpdate()).singleElement().satisfies(entityData -> {
            assertThat(entityData.getEntityId()).isEqualTo(deviceId);
            assertThat(entityData.getLatest()).isEqualTo(Map.of(EntityKeyType.ENTITY_FIELD, changedFields));
        });
        assertThat(currentFields(deviceId)).isEqualTo(changedFields);
    }

    @Test
    public void shouldSendNothing_whenEntityFieldValuesUnchanged() {
        setCurrentData(entityWithFields(deviceId, "name", "Thermostat"));

        subCtx.onSameEntities(Map.of(deviceId, entityWithFields(deviceId, "name", "Thermostat")));

        then(webSocketService).should(never()).sendUpdate(any(), any());
    }

    @Test
    public void shouldSkipEntity_whenFreshEntityFieldsMissingOrEmpty() {
        DeviceId otherId = new DeviceId(UUID.randomUUID());
        setCurrentData(entityWithFields(deviceId, "name", "Thermostat"), entityWithFields(otherId, "name", "Pump"));

        subCtx.onSameEntities(Map.of(otherId, new EntityData(otherId, false, false, new HashMap<>(Map.of(EntityKeyType.ENTITY_FIELD, Map.of())), null)));

        then(webSocketService).should(never()).sendUpdate(any(), any());
        assertThat(currentFields(deviceId)).containsOnlyKeys("name");
        assertThat(currentFields(otherId)).containsOnlyKeys("name");
    }

    private void setCurrentData(EntityData... entities) {
        ReflectionTestUtils.setField(subCtx, "data", new PageData<>(List.of(entities), 1, entities.length, false));
    }

    @SuppressWarnings("unchecked")
    private Map<String, TsValue> currentFields(EntityId entityId) {
        PageData<EntityData> data = (PageData<EntityData>) ReflectionTestUtils.getField(subCtx, "data");
        return data.getData().stream().filter(entityData -> entityData.getEntityId().equals(entityId))
                .findFirst().orElseThrow().getLatest().get(EntityKeyType.ENTITY_FIELD);
    }

    private static EntityData entityWithFields(EntityId entityId, String key, String value) {
        Map<EntityKeyType, Map<String, TsValue>> latest = new HashMap<>();
        latest.put(EntityKeyType.ENTITY_FIELD, new HashMap<>(Map.of(key, new TsValue(1L, value))));
        return new EntityData(entityId, false, false, latest, null);
    }

}
