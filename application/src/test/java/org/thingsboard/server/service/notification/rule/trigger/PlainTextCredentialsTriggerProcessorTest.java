// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.notification.rule.trigger;

import org.junit.jupiter.api.Test;
import org.thingsboard.server.common.data.secret.PlainTextCredentialFinding;
import org.thingsboard.server.common.data.secret.PlainTextCredentialPlace;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PlainTextCredentialsTriggerProcessorTest {

    private static final PlainTextCredentialFinding RULE_NODE = PlainTextCredentialFinding.builder()
            .place(PlainTextCredentialPlace.RULE_NODE).entityName("Root").ruleNodeName("Send mail").path("$.password").build();
    private static final PlainTextCredentialFinding MAIL = PlainTextCredentialFinding.builder()
            .place(PlainTextCredentialPlace.MAIL_SETTINGS).path("$.password").build();

    @Test
    void formatsAllFindingsWhenUnderLimit() {
        assertThat(PlainTextCredentialsTriggerProcessor.formatFindings(List.of(RULE_NODE, MAIL), 2))
                .isEqualTo("Rule node 'Send mail' in 'Root', Mail server settings");
    }

    @Test
    void addsRestCountWhenTruncated() {
        assertThat(PlainTextCredentialsTriggerProcessor.formatFindings(List.of(RULE_NODE), 5))
                .isEqualTo("Rule node 'Send mail' in 'Root' and 4 more");
        assertThat(PlainTextCredentialsTriggerProcessor.formatFindings(List.of(), 3)).isEqualTo("3 fields");
    }

}
