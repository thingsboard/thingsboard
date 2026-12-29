// SPDX-FileCopyrightText: Copyright The Thingsboard Authors
// SPDX-License-Identifier: Apache-2.0
package org.thingsboard.server.transport.lwm2m.server.client;

import org.eclipse.leshan.core.endpoint.EndpointUriUtil;
import org.eclipse.leshan.core.link.Link;
import org.eclipse.leshan.core.peer.IpPeer;
import org.eclipse.leshan.server.registration.Registration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.thingsboard.server.common.data.exception.TenantNotFoundException;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.transport.TransportDeviceProfileCache;
import org.thingsboard.server.common.transport.TransportService;
import org.thingsboard.server.gen.transport.TransportProtos.SessionInfoProto;
import org.thingsboard.server.transport.lwm2m.config.LwM2MTransportServerConfig;
import org.thingsboard.server.transport.lwm2m.server.LwM2mTransportContext;
import org.thingsboard.server.transport.lwm2m.server.model.LwM2MModelConfigService;
import org.thingsboard.server.transport.lwm2m.server.session.LwM2MSessionManager;
import org.thingsboard.server.transport.lwm2m.server.store.TbLwM2MClientStore;
import org.thingsboard.server.transport.lwm2m.server.store.TbMainSecurityStore;

import java.net.InetSocketAddress;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LwM2mClientContextImplTest {

    private static final String NODE_ID = "tb-lwm2m-transport-test";

    @Mock
    private LwM2mTransportContext context;
    @Mock
    private LwM2MTransportServerConfig config;
    @Mock
    private TbMainSecurityStore securityStore;
    @Mock
    private TbLwM2MClientStore clientStore;
    @Mock
    private LwM2MSessionManager sessionManager;
    @Mock
    private TransportDeviceProfileCache deviceProfileCache;
    @Mock
    private LwM2MModelConfigService modelConfigService;
    @Mock
    private TransportService transportService;

    @InjectMocks
    private LwM2mClientContextImpl clientContext;

    @BeforeEach
    void setUp() {
        when(context.getNodeId()).thenReturn(NODE_ID);
    }

    @Test
    void initRestoresClientsAndDropsTheOnesOfDeletedTenants() {
        TenantId deletedTenantId = TenantId.fromUUID(UUID.randomUUID());
        TenantId activeTenantId = TenantId.fromUUID(UUID.randomUUID());
        LwM2mClient deletedTenantClient = storedClient("deleted-tenant-device", deletedTenantId);
        LwM2mClient activeClient = storedClient("active-device", activeTenantId);
        when(clientStore.getAll()).thenReturn(Set.of(deletedTenantClient, activeClient));
        when(context.getTransportService()).thenReturn(transportService);
        doAnswer(invocation -> {
            if (isSessionOf(invocation.getArgument(0), deletedTenantClient)) {
                throw new TenantNotFoundException(deletedTenantId);
            }
            return null;
        }).when(sessionManager).register(any());

        clientContext.init();

        assertThat(clientContext.getLwM2mClients()).containsExactly(activeClient);
        assertThat(clientContext.getClientByDeviceId(deletedTenantClient.getDeviceId())).isNull();
        assertThat(clientContext.getClientByDeviceId(activeClient.getDeviceId())).isSameAs(activeClient);
        verify(clientStore).remove(deletedTenantClient.getEndpoint());
        verify(clientStore, never()).remove(activeClient.getEndpoint());
        verify(clientStore).put(activeClient);
        verify(clientStore, never()).put(deletedTenantClient);
        verify(transportService).deregisterSession(argThat(session -> isSessionOf(session, deletedTenantClient)));
        verify(transportService, never()).deregisterSession(argThat(session -> isSessionOf(session, activeClient)));
        verify(sessionManager).register(argThat(session -> isSessionOf(session, activeClient)));
    }

    @Test
    void initKeepsStoredClientWhenItsSessionCannotBeRestoredForAnotherReason() {
        LwM2mClient client = storedClient("device-while-core-is-unavailable", TenantId.fromUUID(UUID.randomUUID()));
        when(clientStore.getAll()).thenReturn(Set.of(client));
        when(context.getTransportService()).thenReturn(transportService);
        doAnswer(invocation -> {
            throw new RuntimeException(new ExecutionException(new TimeoutException()));
        }).when(sessionManager).register(any());

        clientContext.init();

        assertThat(clientContext.getLwM2mClients()).isEmpty();
        assertThat(clientContext.getClientByDeviceId(client.getDeviceId())).isNull();
        verify(clientStore, never()).remove(any());
        verify(clientStore, never()).put(any());
        verify(transportService).deregisterSession(argThat(session -> isSessionOf(session, client)));
    }

    @Test
    void clientThatFailedToRestoreIsFetchedFromTheStoreAgainOnNextRequest() {
        LwM2mClient client = storedClient("device-restored-later", TenantId.fromUUID(UUID.randomUUID()));
        when(clientStore.getAll()).thenReturn(Set.of(client));
        when(context.getTransportService()).thenReturn(transportService);
        doAnswer(invocation -> {
            throw new RuntimeException(new ExecutionException(new TimeoutException()));
        }).doNothing().when(sessionManager).register(any());
        clientContext.init();

        when(clientStore.get(client.getEndpoint())).thenReturn(client);
        LwM2mClient restored = clientContext.getClientByEndpoint(client.getEndpoint());

        assertThat(restored).isSameAs(client);
        assertThat(clientContext.getLwM2mClients()).containsExactly(client);
        verify(clientStore).put(eq(client));
    }

    @Test
    void clientFetchedOnRequestIsCleanedUpWhenItsSessionCannotBeRestored() {
        LwM2mClient client = storedClient("device-fetched-on-request", TenantId.fromUUID(UUID.randomUUID()));
        when(clientStore.get(client.getEndpoint())).thenReturn(client);
        when(context.getTransportService()).thenReturn(transportService);
        doAnswer(invocation -> {
            throw new RuntimeException(new ExecutionException(new TimeoutException()));
        }).when(sessionManager).register(any());

        assertThatThrownBy(() -> clientContext.getClientByEndpoint(client.getEndpoint())).isInstanceOf(RuntimeException.class);

        assertThat(clientContext.getLwM2mClients()).isEmpty();
        assertThat(clientContext.getClientByDeviceId(client.getDeviceId())).isNull();
        verify(transportService).deregisterSession(argThat(session -> isSessionOf(session, client)));
        verify(clientStore, never()).remove(any());
    }

    @Test
    void clientOfDeletedTenantFetchedOnRequestIsRemovedFromTheStore() {
        TenantId deletedTenantId = TenantId.fromUUID(UUID.randomUUID());
        LwM2mClient client = storedClient("deleted-tenant-device-on-request", deletedTenantId);
        when(clientStore.get(client.getEndpoint())).thenReturn(client);
        when(context.getTransportService()).thenReturn(transportService);
        doAnswer(invocation -> {
            throw new TenantNotFoundException(deletedTenantId);
        }).when(sessionManager).register(any());

        assertThatThrownBy(() -> clientContext.getClientByEndpoint(client.getEndpoint())).isInstanceOf(TenantNotFoundException.class);

        assertThat(clientContext.getClientByDeviceId(client.getDeviceId())).isNull();
        verify(transportService).deregisterSession(argThat(session -> isSessionOf(session, client)));
        verify(clientStore).remove(client.getEndpoint());
    }

    private static boolean isSessionOf(SessionInfoProto session, LwM2mClient client) {
        return session != null && new UUID(session.getDeviceIdMSB(), session.getDeviceIdLSB()).equals(client.getDeviceId());
    }

    private static LwM2mClient storedClient(String endpoint, TenantId tenantId) {
        UUID deviceId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        LwM2mClient client = new LwM2mClient(NODE_ID, endpoint);
        ReflectionTestUtils.setField(client, "tenantId", tenantId);
        ReflectionTestUtils.setField(client, "deviceId", deviceId);
        ReflectionTestUtils.setField(client, "session", SessionInfoProto.newBuilder()
                .setNodeId(NODE_ID)
                .setSessionIdMSB(sessionId.getMostSignificantBits())
                .setSessionIdLSB(sessionId.getLeastSignificantBits())
                .setTenantIdMSB(tenantId.getId().getMostSignificantBits())
                .setTenantIdLSB(tenantId.getId().getLeastSignificantBits())
                .setDeviceIdMSB(deviceId.getMostSignificantBits())
                .setDeviceIdLSB(deviceId.getLeastSignificantBits())
                .setDeviceName(endpoint)
                .build());
        client.setRegistration(new Registration.Builder("reg-" + endpoint, endpoint, new IpPeer(new InetSocketAddress(5683)),
                EndpointUriUtil.createUri("coap://localhost:5685"))
                .objectLinks(new Link[0])
                .build());
        return client;
    }

}
