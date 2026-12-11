// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
package org.thingsboard.server.transport.mqtt;

import com.fasterxml.jackson.databind.JsonNode;
import org.eclipse.paho.mqttv5.client.IMqttToken;
import org.eclipse.paho.mqttv5.common.MqttException;
import org.eclipse.paho.mqttv5.common.packet.MqttReturnCode;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.thingsboard.server.common.data.Customer;
import org.thingsboard.server.common.data.DataConstants;
import org.thingsboard.server.common.data.Device;
import org.thingsboard.server.common.data.relation.EntityRelation;
import org.thingsboard.server.dao.service.DaoSqlTest;
import org.thingsboard.server.transport.mqtt.mqttv5.MqttV5TestClient;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DaoSqlTest
public class MqttGatewayDeviceAccessTest extends AbstractMqttIntegrationTest {

    private static final String CONNECT_TOPIC = "v1/gateway/connect";
    private static final String TELEMETRY_TOPIC = "v1/gateway/telemetry";

    private MqttV5TestClient client;

    @Before
    public void beforeTest() throws Exception {
        processBeforeTest(MqttTestConfigProperties.builder()
                .gatewayName("Gateway")
                .build());
    }

    @After
    public void afterTest() throws Exception {
        if (client != null && client.isConnected()) {
            client.disconnectAndWait();
        }
    }

    @Test
    public void customerGatewayIsDeniedDeviceOfAnotherCustomer() throws Exception {
        assignToCustomer(savedGateway, createCustomer("Customer A"));
        Device victim = createDevice("Victim", deviceProfile.getName(), false);
        assignToCustomer(victim, createCustomer("Customer B"));
        connectGateway();

        assertThat(publish(CONNECT_TOPIC, "{\"device\":\"Victim\"}")).isEqualTo(MqttReturnCode.RETURN_CODE_NOT_AUTHORIZED);
        assertThat(publish(TELEMETRY_TOPIC, "{\"Victim\":[{\"temperature\":42}]}")).isEqualTo(MqttReturnCode.RETURN_CODE_NOT_AUTHORIZED);

        assertThat(client.isConnected()).isTrue();
        assertThat(getLastConnectedGateway(victim)).isNull();
    }

    @Test
    public void customerGatewayConnectsDeviceOfSameCustomer() throws Exception {
        Customer customer = createCustomer("Customer A");
        assignToCustomer(savedGateway, customer);
        Device device = createDevice("Customer device", deviceProfile.getName(), false);
        assignToCustomer(device, customer);
        connectGateway();

        assertThat(publish(CONNECT_TOPIC, "{\"device\":\"Customer device\"}")).isEqualTo(MqttReturnCode.RETURN_CODE_SUCCESS);
        await().atMost(10, TimeUnit.SECONDS).until(() -> isLastConnectedGateway(device));
    }

    @Test
    public void tenantGatewayConnectsPreCreatedDeviceOnlyWithCreatedRelation() throws Exception {
        Device device = createDevice("Pre-created device", deviceProfile.getName(), false);
        connectGateway();

        assertThat(publish(CONNECT_TOPIC, "{\"device\":\"Pre-created device\"}")).isEqualTo(MqttReturnCode.RETURN_CODE_NOT_AUTHORIZED);

        doPost("/api/relation", new EntityRelation(savedGateway.getId(), device.getId(), "Created")).andExpect(status().isOk());

        assertThat(publish(CONNECT_TOPIC, "{\"device\":\"Pre-created device\"}")).isEqualTo(MqttReturnCode.RETURN_CODE_SUCCESS);
        await().atMost(10, TimeUnit.SECONDS).until(() -> isLastConnectedGateway(device));
    }

    @Test
    public void gatewayCreatesDeviceAndConnectsItAgain() throws Exception {
        connectGateway();
        assertThat(publish(CONNECT_TOPIC, "{\"device\":\"New device\"}")).isEqualTo(MqttReturnCode.RETURN_CODE_SUCCESS);
        client.disconnectAndWait();

        connectGateway();
        assertThat(publish(CONNECT_TOPIC, "{\"device\":\"New device\"}")).isEqualTo(MqttReturnCode.RETURN_CODE_SUCCESS);
    }

    private void connectGateway() throws Exception {
        client = new MqttV5TestClient();
        client.connectAndWait(gatewayAccessToken);
    }

    private int publish(String topic, String payload) throws Exception {
        IMqttToken token = client.publish(topic, payload.getBytes(StandardCharsets.UTF_8));
        try {
            token.waitForCompletion(TimeUnit.SECONDS.toMillis(30));
        } catch (MqttException e) {
            return e.getReasonCode();
        }
        return token.getReasonCodes()[0];
    }

    private Customer createCustomer(String title) {
        Customer customer = new Customer();
        customer.setTitle(title);
        return doPost("/api/customer", customer, Customer.class);
    }

    private void assignToCustomer(Device device, Customer customer) throws Exception {
        doPost("/api/owner/CUSTOMER/" + customer.getId().getId() + "/DEVICE/" + device.getId().getId()).andExpect(status().isOk());
    }

    private boolean isLastConnectedGateway(Device device) throws Exception {
        return savedGateway.getId().toString().equals(getLastConnectedGateway(device));
    }

    private String getLastConnectedGateway(Device device) throws Exception {
        JsonNode additionalInfo = doGet("/api/device/" + device.getId().getId(), Device.class).getAdditionalInfo();
        return additionalInfo != null && additionalInfo.has(DataConstants.LAST_CONNECTED_GATEWAY)
                ? additionalInfo.get(DataConstants.LAST_CONNECTED_GATEWAY).asText() : null;
    }

}
