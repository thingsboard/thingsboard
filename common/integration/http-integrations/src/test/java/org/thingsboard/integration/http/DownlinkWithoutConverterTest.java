// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.integration.http;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.integration.api.AbstractIntegration;
import org.thingsboard.integration.api.IntegrationContext;
import org.thingsboard.integration.api.TbIntegrationInitParams;
import org.thingsboard.integration.api.data.DefaultIntegrationDownlinkMsg;
import org.thingsboard.integration.api.data.IntegrationDownlinkMsg;
import org.thingsboard.integration.http.basic.BasicHttpIntegration;
import org.thingsboard.integration.http.chirpstack.ChirpStackIntegration;
import org.thingsboard.server.common.data.debug.DebugSettings;
import org.thingsboard.server.common.data.event.IntegrationDebugEvent;
import org.thingsboard.server.common.data.id.DeviceId;
import org.thingsboard.server.common.data.id.IntegrationId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.integration.Integration;
import org.thingsboard.server.common.data.integration.IntegrationType;
import org.thingsboard.server.common.data.msg.TbMsgType;
import org.thingsboard.server.common.msg.TbMsg;
import org.thingsboard.server.common.msg.TbMsgMetaData;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class DownlinkWithoutConverterTest {

    private IntegrationContext context;

    @BeforeEach
    void setUp() {
        context = mock(IntegrationContext.class);
    }

    @Test
    void chirpStackDownlinkFailsWithMissingConverterError() throws Exception {
        ObjectNode client = JacksonUtil.newObjectNode();
        client.put("applicationServerUrl", "http://chirpstack.test:8090");
        client.put("applicationServerAPIToken", "test-token");
        AbstractIntegration<?> integration = init(new ChirpStackIntegration(), IntegrationType.CHIRPSTACK, client);

        integration.onDownlinkMsg(downlink(integration));

        assertMissingConverterEvent();
    }

    @Test
    void httpDownlinkFailsWithMissingConverterError() throws Exception {
        AbstractIntegration<?> integration = init(new BasicHttpIntegration<>(), IntegrationType.HTTP, null);

        integration.onDownlinkMsg(downlink(integration));

        assertMissingConverterEvent();
        verify(context, never()).putDownlinkMsg(any());
    }

    private void assertMissingConverterEvent() {
        ArgumentCaptor<IntegrationDebugEvent> captor = ArgumentCaptor.forClass(IntegrationDebugEvent.class);
        verify(context).saveEvent(captor.capture(), any());
        IntegrationDebugEvent event = captor.getValue();
        assertThat(event.getEventType()).isEqualTo("Downlink: ATTRIBUTES_UPDATED");
        assertThat(event.getStatus()).isEqualTo("FAILURE");
        assertThat(event.getError()).isEqualTo("No downlink converter is assigned to the integration.");
    }

    private AbstractIntegration<?> init(AbstractIntegration<?> integration, IntegrationType type, ObjectNode clientConfiguration) throws Exception {
        ObjectNode root = JacksonUtil.newObjectNode();
        root.putObject("metadata");
        if (clientConfiguration != null) {
            root.set("clientConfiguration", clientConfiguration);
        }
        Integration configuration = new Integration();
        configuration.setId(new IntegrationId(UUID.randomUUID()));
        configuration.setTenantId(TenantId.fromUUID(UUID.randomUUID()));
        configuration.setName(type.name());
        configuration.setType(type);
        configuration.setDebugSettings(DebugSettings.failures());
        configuration.setConfiguration(root);
        integration.init(new TbIntegrationInitParams(context, configuration, null, null));
        return integration;
    }

    private static IntegrationDownlinkMsg downlink(AbstractIntegration<?> integration) {
        TbMsg tbMsg = TbMsg.newMsg()
                .type(TbMsgType.ATTRIBUTES_UPDATED)
                .originator(new DeviceId(UUID.randomUUID()))
                .copyMetaData(TbMsgMetaData.EMPTY)
                .data("{\"firmware\":\"1.2\"}")
                .build();
        Integration configuration = integration.getConfiguration();
        return new DefaultIntegrationDownlinkMsg(configuration.getTenantId(), configuration.getId(), tbMsg, "Device 1");
    }

}
