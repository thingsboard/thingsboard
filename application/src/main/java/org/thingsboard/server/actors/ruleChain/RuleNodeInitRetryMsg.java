// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.actors.ruleChain;

import org.thingsboard.server.common.msg.MsgType;
import org.thingsboard.server.common.msg.TbActorMsg;

/**
 * self-message that triggers another attempt to initialize a rule node
 * whose previous initialization failed with a recoverable error.
 */
public enum RuleNodeInitRetryMsg implements TbActorMsg {
    INSTANCE;

    @Override
    public MsgType getMsgType() {
        return MsgType.RULE_NODE_INIT_RETRY_MSG;
    }
}
