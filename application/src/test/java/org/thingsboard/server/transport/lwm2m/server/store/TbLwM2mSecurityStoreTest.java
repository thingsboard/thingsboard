// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.transport.lwm2m.server.store;

import org.eclipse.leshan.core.SecurityMode;
import org.eclipse.leshan.server.security.SecurityInfo;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisClusterConnection;
import org.springframework.data.redis.connection.RedisClusterNode;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.connection.RedisHashCommands;
import org.springframework.data.redis.connection.RedisKeyCommands;
import org.springframework.data.redis.connection.RedisStringCommands;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.integration.redis.util.RedisLockRegistry;
import org.springframework.test.util.ReflectionTestUtils;
import org.thingsboard.server.common.data.JavaSerDesUtil;
import org.thingsboard.server.common.data.id.DeviceId;
import org.thingsboard.server.common.transport.auth.TransportDeviceInfo;
import org.thingsboard.server.common.transport.auth.ValidateDeviceCredentialsResponse;
import org.springframework.integration.support.locks.DistributedLock;
import org.thingsboard.server.transport.lwm2m.secure.TbLwM2MSecurityInfo;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TbLwM2mSecurityStoreTest {

    @Test
    void testInMemoryRemoveByDeviceIdRemovesAllMatchingEndpoints() throws Exception {
        TbInMemorySecurityStore store = new TbInMemorySecurityStore();
        UUID targetDeviceId = UUID.randomUUID();
        UUID otherDeviceId = UUID.randomUUID();

        // Simulate stale endpoint ep1 and current endpoint ep2 for the same device
        store.put(createSecurityInfo("ep1", "psk1", targetDeviceId));
        store.put(createSecurityInfo("ep2", "psk2", targetDeviceId));
        store.put(createSecurityInfo("ep3", "psk3", otherDeviceId));

        store.removeByDeviceId(targetDeviceId);

        assertThat(store.getByEndpoint("ep1")).isNull();
        assertThat(store.getByIdentity("psk1")).isNull();
        assertThat(store.getByEndpoint("ep2")).isNull();
        assertThat(store.getByIdentity("psk2")).isNull();

        // Unrelated device must remain untouched
        assertThat(store.getByEndpoint("ep3")).isNotNull();
        assertThat(store.getByIdentity("psk3")).isNotNull();
    }

    @Test
    void testRedisClusterRemoveByDeviceIdScansMastersAndRemovesAllMatchingEndpoints() {
        RedisConnectionFactory connectionFactory = mock(RedisConnectionFactory.class);
        RedisClusterConnection clusterConnection = mock(RedisClusterConnection.class);
        RedisStringCommands stringCommands = mock(RedisStringCommands.class);
        RedisHashCommands hashCommands = mock(RedisHashCommands.class);
        RedisKeyCommands keyCommands = mock(RedisKeyCommands.class);

        when(connectionFactory.getConnection()).thenReturn(clusterConnection);
        when(clusterConnection.stringCommands()).thenReturn(stringCommands);
        when(clusterConnection.hashCommands()).thenReturn(hashCommands);
        when(clusterConnection.keyCommands()).thenReturn(keyCommands);

        UUID targetDeviceId = UUID.randomUUID();
        UUID otherDeviceId = UUID.randomUUID();

        Map<String, byte[]> redisData = new HashMap<>();
        redisData.put("SEC#EP#ep1", JavaSerDesUtil.encode(createSecurityInfo("ep1", "psk1", targetDeviceId)));
        redisData.put("SEC#EP#ep2", JavaSerDesUtil.encode(createSecurityInfo("ep2", "psk2", targetDeviceId)));
        redisData.put("SEC#EP#ep3", JavaSerDesUtil.encode(createSecurityInfo("ep3", "psk3", otherDeviceId)));

        RedisClusterNode master1 = RedisClusterNode.newRedisClusterNode()
                .listeningAt("127.0.0.1", 7000)
                .withId("master-1")
                .promotedAs(RedisClusterNode.NodeType.MASTER)
                .build();
        RedisClusterNode master2 = RedisClusterNode.newRedisClusterNode()
                .listeningAt("127.0.0.1", 7001)
                .withId("master-2")
                .promotedAs(RedisClusterNode.NodeType.MASTER)
                .build();
        RedisClusterNode replica = RedisClusterNode.newRedisClusterNode()
                .listeningAt("127.0.0.1", 7002)
                .withId("replica-1")
                .promotedAs(RedisClusterNode.NodeType.REPLICA)
                .replicaOf("master-1")
                .build();

        Cursor<byte[]> cursor1 = mockCursor(List.of("SEC#EP#ep1".getBytes(StandardCharsets.UTF_8)));
        Cursor<byte[]> cursor2 = mockCursor(List.of(
                "SEC#EP#ep2".getBytes(StandardCharsets.UTF_8),
                "SEC#EP#ep3".getBytes(StandardCharsets.UTF_8)
        ));

        when(clusterConnection.clusterGetNodes()).thenReturn(List.of(master1, master2, replica));
        when(clusterConnection.scan(eq(master1), any(ScanOptions.class))).thenReturn(cursor1);
        when(clusterConnection.scan(eq(master2), any(ScanOptions.class))).thenReturn(cursor2);
        when(stringCommands.get(any(byte[].class))).thenAnswer(inv -> {
            String key = new String(inv.getArgument(0, byte[].class), StandardCharsets.UTF_8);
            return redisData.get(key);
        });

        TbLwM2mRedisSecurityStore store = new TbLwM2mRedisSecurityStore(connectionFactory);
        RedisLockRegistry mockLockRegistry = mock(RedisLockRegistry.class);
        DistributedLock mockLock = mock(DistributedLock.class);
        doReturn(mockLock).when(mockLockRegistry).obtain(any());
        ReflectionTestUtils.setField(store, "redisLock", mockLockRegistry);

        store.removeByDeviceId(targetDeviceId);

        // Verify replica node was skipped and both matching endpoints were evicted
        verify(clusterConnection, never()).scan(eq(replica), any(ScanOptions.class));
        verify(keyCommands).del("SEC#EP#ep1".getBytes(StandardCharsets.UTF_8));
        verify(keyCommands).del("SEC#EP#ep2".getBytes(StandardCharsets.UTF_8));
        verify(hashCommands).hDel("PSKID#SEC".getBytes(StandardCharsets.UTF_8), "psk1".getBytes(StandardCharsets.UTF_8));
        verify(hashCommands).hDel("PSKID#SEC".getBytes(StandardCharsets.UTF_8), "psk2".getBytes(StandardCharsets.UTF_8));

        // Unrelated endpoint must not be deleted
        verify(keyCommands, never()).del("SEC#EP#ep3".getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void testRemoveByDeviceIdNullIsNoOp() {
        TbInMemorySecurityStore inMemoryStore = new TbInMemorySecurityStore();
        inMemoryStore.removeByDeviceId(null);

        RedisConnectionFactory connectionFactory = mock(RedisConnectionFactory.class);
        TbLwM2mRedisSecurityStore redisStore = new TbLwM2mRedisSecurityStore(connectionFactory);
        redisStore.removeByDeviceId(null);

        verify(connectionFactory, never()).getConnection();
    }

    @Test
    void testRedisClusterRemoveByDeviceIdIgnoresEntriesWithMissingDeviceId() {
        RedisConnectionFactory connectionFactory = mock(RedisConnectionFactory.class);
        RedisClusterConnection clusterConnection = mock(RedisClusterConnection.class);
        RedisStringCommands stringCommands = mock(RedisStringCommands.class);
        RedisHashCommands hashCommands = mock(RedisHashCommands.class);
        RedisKeyCommands keyCommands = mock(RedisKeyCommands.class);

        when(connectionFactory.getConnection()).thenReturn(clusterConnection);
        when(clusterConnection.stringCommands()).thenReturn(stringCommands);
        when(clusterConnection.hashCommands()).thenReturn(hashCommands);
        when(clusterConnection.keyCommands()).thenReturn(keyCommands);

        UUID targetDeviceId = UUID.randomUUID();
        TbLwM2MSecurityInfo incompleteInfo = new TbLwM2MSecurityInfo();
        incompleteInfo.setEndpoint("epWithoutDevice");
        incompleteInfo.setSecurityMode(SecurityMode.NO_SEC);

        Map<String, byte[]> redisData = new HashMap<>();
        redisData.put("SEC#EP#epWithoutDevice", JavaSerDesUtil.encode(incompleteInfo));
        redisData.put("SEC#EP#epTarget", JavaSerDesUtil.encode(createSecurityInfo("epTarget", "pskTarget", targetDeviceId)));

        RedisClusterNode master = RedisClusterNode.newRedisClusterNode()
                .listeningAt("127.0.0.1", 7000)
                .withId("master-1")
                .promotedAs(RedisClusterNode.NodeType.MASTER)
                .build();

        Cursor<byte[]> cursor = mockCursor(List.of(
                "SEC#EP#epWithoutDevice".getBytes(StandardCharsets.UTF_8),
                "SEC#EP#epTarget".getBytes(StandardCharsets.UTF_8)
        ));

        when(clusterConnection.clusterGetNodes()).thenReturn(List.of(master));
        when(clusterConnection.scan(eq(master), any(ScanOptions.class))).thenReturn(cursor);
        when(stringCommands.get(any(byte[].class))).thenAnswer(inv -> {
            String key = new String(inv.getArgument(0, byte[].class), StandardCharsets.UTF_8);
            return redisData.get(key);
        });

        TbLwM2mRedisSecurityStore store = new TbLwM2mRedisSecurityStore(connectionFactory);
        RedisLockRegistry mockLockRegistry = mock(RedisLockRegistry.class);
        DistributedLock mockLock = mock(DistributedLock.class);
        doReturn(mockLock).when(mockLockRegistry).obtain(any());
        ReflectionTestUtils.setField(store, "redisLock", mockLockRegistry);

        store.removeByDeviceId(targetDeviceId);

        verify(keyCommands, never()).del("SEC#EP#epWithoutDevice".getBytes(StandardCharsets.UTF_8));
        verify(keyCommands).del("SEC#EP#epTarget".getBytes(StandardCharsets.UTF_8));
    }



    private TbLwM2MSecurityInfo createSecurityInfo(String endpoint, String pskIdentity, UUID deviceId) {
        TbLwM2MSecurityInfo info = new TbLwM2MSecurityInfo();
        info.setEndpoint(endpoint);
        info.setSecurityMode(SecurityMode.PSK);
        info.setSecurityInfo(SecurityInfo.newPreSharedKeyInfo(endpoint, pskIdentity, "secret".getBytes(StandardCharsets.UTF_8)));

        TransportDeviceInfo deviceInfo = new TransportDeviceInfo();
        deviceInfo.setDeviceId(new DeviceId(deviceId));
        ValidateDeviceCredentialsResponse response = ValidateDeviceCredentialsResponse.builder()
                .deviceInfo(deviceInfo)
                .build();
        info.setMsg(response);
        return info;
    }

    @SuppressWarnings("unchecked")
    private Cursor<byte[]> mockCursor(List<byte[]> keys) {
        Cursor<byte[]> cursor = mock(Cursor.class);
        Iterator<byte[]> it = keys.iterator();
        when(cursor.hasNext()).thenAnswer(inv -> it.hasNext());
        when(cursor.next()).thenAnswer(inv -> it.next());
        return cursor;
    }
}
