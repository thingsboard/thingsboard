// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.integration.api.converter.wrapper;

import com.fasterxml.jackson.databind.JsonNode;
import com.google.common.collect.ImmutableMap;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.integration.api.data.ContentType;
import org.thingsboard.server.common.data.exception.ThingsboardErrorCode;
import org.thingsboard.server.common.data.util.TbPair;
import org.thingsboard.server.exception.ThingsboardRuntimeException;

import java.util.Base64;
import java.util.Map;

public class ThingsStackConverterUnwrapper extends AbstractConverterUnwrapper {

    // Proto3 JSON writes 64-bit integers as strings, so these numeric fields arrive as "868100000" and are parsed back to numbers.
    private static final ImmutableMap<String, String> INT64_KEYS_MAPPING = ImmutableMap.of(
            "frequency", "/uplink_message/settings/frequency"
    );

    // Map 64-bit integer (int64, uint64) fields in INT64_KEYS_MAPPING, not here.
    private static final ImmutableMap<String, String> KEYS_MAPPING;

    static {
        KEYS_MAPPING = new ImmutableMap.Builder<String, String>()
                .put("deviceId", "/end_device_ids/device_id")
                .put("applicationId", "/end_device_ids/application_ids/application_id")
                .put("eui", "/end_device_ids/dev_eui")
                .put("joinEui", "/end_device_ids/join_eui")
                .put("devAddr", "/end_device_ids/dev_addr")
                .put("correlationIds", "/correlation_ids")
                .put("receivedAt", "/received_at")
                .put("sessionKeyId", "/uplink_message/session_key_id")
                .put("fPort", "/uplink_message/f_port")
                .put("fCnt", "/uplink_message/f_cnt")
                .put("data", "/uplink_message/frm_payload")
                .put("decoded", "/uplink_message/decoded_payload")
                .put("rxMetadata", "/uplink_message/rx_metadata")
                .put("bandwidth", "/uplink_message/settings/data_rate/lora/bandwidth")
                .put("spreadingFactor", "/uplink_message/settings/data_rate/lora/spreading_factor")
                .put("dataRateIndex", "/uplink_message/settings/data_rate_index")
                .put("codeRate", "/uplink_message/settings/coding_rate")
                .put("timestamp", "/uplink_message/settings/timestamp")
                .put("time", "/uplink_message/settings/time")
                .put("consumedAirtime", "/uplink_message/consumed_airtime")
                .put("latitude", "/uplink_message/locations/user/latitude")
                .put("longitude", "/uplink_message/locations/user/longitude")
                .put("altitude", "/uplink_message/locations/user/altitude")
                .put("source", "/uplink_message/locations/user/source")
                .put("brandId", "/uplink_message/version_ids/brand_id")
                .put("modelId", "/uplink_message/version_ids/model_id")
                .put("hardwareVersion", "/uplink_message/version_ids/hardware_version")
                .put("firmwareVersion", "/uplink_message/version_ids/firmware_version")
                .put("bandId", "/uplink_message/version_ids/band_id")
                .put("netId", "/uplink_message/network_ids/net_id")
                .put("nsId", "/uplink_message/network_ids/ns_id")
                .put("tenantId", "/uplink_message/network_ids/tenant_id")
                .put("clusterId", "/uplink_message/network_ids/cluster_id")
                .put("clusterAddress", "/uplink_message/network_ids/cluster_address")
                .put("tenantAddress", "/uplink_message/network_ids/tenant_address")
                .put("attributes", "/uplink_message/attributes")
                .put("uplinkMessageReceivedAt", "/uplink_message/received_at")
                .put("simulated", "/simulated")
                .put("rssi", "")
                .put("snr", "")
                .put("channel", "")
                .putAll(INT64_KEYS_MAPPING)
                .build();
    }

    @Override
    protected void addGatewayAdditionalInfo(Map<String, Object> kvMap, JsonNode payloadJson) {
        super.addGatewayAdditionalInfo(kvMap, payloadJson);
        JsonNode rxMetadata = findByMaxRssi(payloadJson.at(getGatewayInfoPath()));
        if (rxMetadata != null && rxMetadata.has("channel_index")) {
            kvMap.put("channel", rxMetadata.get("channel_index").asInt());
        }
        // The Things Stack moved the coding rate from the settings into the LoRa data rate
        JsonNode loraCodingRate = payloadJson.at("/uplink_message/settings/data_rate/lora/coding_rate");
        if (!kvMap.containsKey("codeRate") && loraCodingRate.isTextual()) {
            kvMap.put("codeRate", loraCodingRate.asText());
        }
    }

    @Override
    protected String getGatewayInfoPath() {
        return "/uplink_message/rx_metadata";
    }

    @Override
    protected TbPair<byte[], ContentType> getPayload(JsonNode payloadJson) {
        var uplink = payloadJson.get("uplink_message");
        if (uplink == null || !uplink.isObject()) {
            throw new ThingsboardRuntimeException("The Things Stack message has no uplink_message. The integration accepts only uplinks: subscribe it to v3/+/devices/+/up.", ThingsboardErrorCode.BAD_REQUEST_PARAMS);
        }
        if (uplink.has("decoded_payload")) {
            var decoded = uplink.get("decoded_payload");
            return TbPair.of(JacksonUtil.writeValueAsBytes(decoded), ContentType.JSON);
        } else if (uplink.has("frm_payload")) {
            var data = uplink.get("frm_payload").textValue();
            return TbPair.of(Base64.getDecoder().decode(data), ContentType.BINARY);
        } else {
            return TbPair.of(EMPTY_BYTE_ARRAY, ContentType.BINARY);
        }
    }

    @Override
    protected void postMapping(Map<String, Object> kvMap) {
        INT64_KEYS_MAPPING.keySet().forEach(key -> kvMap.computeIfPresent(key, (k, value) -> value instanceof String str ? parseLong(str, value) : value));
        long ts = 0;
        if (kvMap.containsKey("uplinkMessageReceivedAt")) {
            var uplinkMessageReceivedAtTs = parseDateToTimestamp(kvMap.get("uplinkMessageReceivedAt").toString());
            kvMap.put("uplinkMessageReceivedAtTs", uplinkMessageReceivedAtTs);
            ts = uplinkMessageReceivedAtTs;
        }
        if (kvMap.containsKey("time")) {
            var timeTs = parseDateToTimestamp(kvMap.get("time").toString());
            kvMap.put("timeTs", timeTs);
        }
        if (kvMap.containsKey("receivedAt")) {
            var receivedAtTs = parseDateToTimestamp(kvMap.get("receivedAt").toString());
            kvMap.put("receivedAtTs", receivedAtTs);
            if (ts == 0) {
                ts = receivedAtTs;
            }
        }
        if (ts == 0) {
            ts = System.currentTimeMillis();
        }
        kvMap.put("ts", ts);
    }

    private static Object parseLong(String str, Object defaultValue) {
        try {
            return Long.parseLong(str);
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    @Override
    protected ImmutableMap<String, String> getKeysMapping() {
        return KEYS_MAPPING;
    }
}
