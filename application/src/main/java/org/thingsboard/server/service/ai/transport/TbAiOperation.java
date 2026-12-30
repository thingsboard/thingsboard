// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.ai.transport;

/**
 * A typed channel operation: its frame type (a {@code ChannelProtocol} constant), its request payload DTO, or null, and
 * the capability TB AI must list in its hello for this frame type, or null when every TB AI version knows it.
 */
public record TbAiOperation(String type, Object payload, String capability) {

    public TbAiOperation(String type, Object payload) {
        this(type, payload, null);
    }

}
