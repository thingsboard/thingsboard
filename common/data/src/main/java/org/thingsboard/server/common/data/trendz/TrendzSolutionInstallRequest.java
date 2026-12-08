// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.common.data.trendz;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.Map;
import java.util.UUID;

public record TrendzSolutionInstallRequest(UUID solutionKey, String minTrendzVersion, Map<UUID, UUID> tbIdMap, JsonNode template) {
}
