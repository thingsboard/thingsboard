// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.common.data.notification.rule.trigger;

import lombok.Builder;
import lombok.Data;
import org.thingsboard.server.common.data.id.EntityId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.notification.rule.trigger.config.NotificationRuleTriggerType;
import org.thingsboard.server.common.data.secret.PlainTextCredentialFinding;

import java.io.Serial;
import java.util.List;

@Data
@Builder
public class PlainTextCredentialsTrigger implements NotificationRuleTrigger {

    @Serial
    private static final long serialVersionUID = -2591620362467130587L;

    /** Tenant whose configuration has the findings; {@link TenantId#SYS_TENANT_ID} for system settings. */
    private final TenantId tenantId;
    /** Total number of findings. */
    private final int count;
    /** First findings, at most the configured number of rows. */
    private final List<PlainTextCredentialFinding> findings;

    @Override
    public NotificationRuleTriggerType getType() {
        return NotificationRuleTriggerType.PLAIN_TEXT_CREDENTIALS;
    }

    @Override
    public EntityId getOriginatorEntityId() {
        return tenantId;
    }

}
