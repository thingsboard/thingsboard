// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.integration.http.kpn;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.RequestEntity;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestTemplate;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.integration.api.IntegrationContext;
import org.thingsboard.integration.api.TbIntegrationInitParams;
import org.thingsboard.integration.api.converter.TBDownlinkDataConverter;
import org.thingsboard.integration.api.data.DefaultIntegrationDownlinkMsg;
import org.thingsboard.integration.api.data.DownlinkData;
import org.thingsboard.server.common.data.id.DeviceId;
import org.thingsboard.server.common.data.id.IntegrationId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.integration.Integration;
import org.thingsboard.server.common.data.integration.IntegrationType;
import org.thingsboard.server.common.data.msg.TbMsgType;
import org.thingsboard.server.common.msg.TbMsg;
import org.thingsboard.server.common.msg.TbMsgMetaData;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class KpnIntegrationTest {

    private static final TenantId TENANT_ID = TenantId.fromUUID(UUID.randomUUID());
    private static final IntegrationId INTEGRATION_ID = new IntegrationId(UUID.randomUUID());

    private final KpnIntegration<?> integration = new KpnIntegration<>();
    private final IntegrationContext context = mock(IntegrationContext.class);
    private final TBDownlinkDataConverter downlinkConverter = mock(TBDownlinkDataConverter.class);
    private final RestTemplate httpClient = mock(RestTemplate.class);

    @BeforeEach
    void setUp() throws Exception {
        ReflectionTestUtils.setField(integration, "httpClient", httpClient);
        when(downlinkConverter.convertDownLink(any(), any(), any())).thenReturn(List.of(DownlinkData.builder()
                .contentType("JSON")
                .data("{}".getBytes())
                .metadata(Map.of("FPort", "1"))
                .build()));
        when(httpClient.exchange(any(URI.class), eq(HttpMethod.POST), any(HttpEntity.class), eq(ObjectNode.class)))
                .thenReturn(ResponseEntity.ok(JacksonUtil.newObjectNode()
                        .put("access_token", "token")
                        .put("expires_in", 3600)));
        when(httpClient.exchange(any(RequestEntity.class), eq(ObjectNode.class)))
                .thenReturn(new ResponseEntity<>(JacksonUtil.newObjectNode(), HttpStatus.OK));
    }

    @Test
    void downlinkAfterConfigurationUpdateRequestsTokenWithNewCredentials() throws Exception {
        integration.init(initParams("old-id", "old-key"));
        integration.onDownlinkMsg(downlink(Map.of()));

        integration.update(initParams("new-id", "new-key"));
        integration.onDownlinkMsg(downlink(Map.of()));

        ArgumentCaptor<HttpEntity> tokenRequests = ArgumentCaptor.forClass(HttpEntity.class);
        verify(httpClient, times(2)).exchange(any(URI.class), eq(HttpMethod.POST), tokenRequests.capture(), eq(ObjectNode.class));
        ObjectNode secondRequest = (ObjectNode) tokenRequests.getAllValues().get(1).getBody();
        assertThat(secondRequest.get("client_id").asText()).isEqualTo("new-id");
        assertThat(secondRequest.get("client_secret").asText()).isEqualTo("new-key");
    }

    @Test
    void downlinkAfterConfigurationUpdateRequestsSubCustomerAccessAgain() throws Exception {
        integration.init(initParams("old-id", "old-key"));
        integration.onDownlinkMsg(downlink(Map.of("subCustomerId", "sub-customer")));

        integration.update(initParams("new-id", "new-key"));
        integration.onDownlinkMsg(downlink(Map.of("subCustomerId", "sub-customer")));

        ArgumentCaptor<RequestEntity> requests = ArgumentCaptor.forClass(RequestEntity.class);
        verify(httpClient, times(4)).exchange(requests.capture(), eq(ObjectNode.class));
        assertThat(requests.getAllValues())
                .filteredOn(request -> request.getUrl().getPath().endsWith("/context-switch"))
                .hasSize(2);
    }

    private TbIntegrationInitParams initParams(String apiId, String apiKey) {
        Integration configuration = new Integration();
        configuration.setId(INTEGRATION_ID);
        configuration.setTenantId(TENANT_ID);
        configuration.setName("KPN");
        configuration.setType(IntegrationType.KPN);
        configuration.setConfiguration(JacksonUtil.newObjectNode()
                .put("apiId", apiId)
                .put("apiKey", apiKey)
                .put("enableSecurity", false)
                .set("metadata", JacksonUtil.newObjectNode()));
        return new TbIntegrationInitParams(context, configuration, null, downlinkConverter);
    }

    private DefaultIntegrationDownlinkMsg downlink(Map<String, String> metadata) {
        TbMsg msg = TbMsg.newMsg()
                .type(TbMsgType.ATTRIBUTES_UPDATED)
                .originator(new DeviceId(UUID.randomUUID()))
                .copyMetaData(new TbMsgMetaData(metadata))
                .data("{}")
                .build();
        return new DefaultIntegrationDownlinkMsg(TENANT_ID, INTEGRATION_ID, msg, null);
    }

}
