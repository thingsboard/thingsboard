// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.ws;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class WebSocketSessionRefTest {

    @Test
    void subscriptionIdsStayPositiveAfterOverflow() {
        WebSocketSessionRef sessionRef = WebSocketSessionRef.builder().sessionId("session").build();
        ((AtomicInteger) ReflectionTestUtils.getField(sessionRef, "sessionSubIdSeq")).set(Integer.MAX_VALUE - 1);

        assertThat(sessionRef.nextSubscriptionId()).isEqualTo(Integer.MAX_VALUE);
        assertThat(sessionRef.nextSubscriptionId()).isEqualTo(1);
    }

}
