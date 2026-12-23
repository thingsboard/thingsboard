// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.common.util;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RecoveryAwareTest {

    @Test
    void unrecoverableAnywhereInTheCauseChainIsUnrecoverable() {
        assertThat(RecoveryAware.isUnrecoverable(new Flagged(true, null))).isTrue();
        assertThat(RecoveryAware.isUnrecoverable(new RuntimeException(new RuntimeException(new Flagged(true, null))))).isTrue();
        assertThat(RecoveryAware.isUnrecoverable(new Flagged(false, new Flagged(true, null)))).isTrue();
    }

    @Test
    void recoverableOrUnflaggedErrorsAreRecoverable() {
        assertThat(RecoveryAware.isUnrecoverable(null)).isFalse();
        assertThat(RecoveryAware.isUnrecoverable(new IllegalStateException("No resolvable bootstrap urls"))).isFalse();
        assertThat(RecoveryAware.isUnrecoverable(new RuntimeException(new Flagged(false, null)))).isFalse();
    }

    private static class Flagged extends RuntimeException implements RecoveryAware {

        private final boolean unrecoverable;

        Flagged(boolean unrecoverable, Throwable cause) {
            super(cause);
            this.unrecoverable = unrecoverable;
        }

        @Override
        public boolean isUnrecoverable() {
            return unrecoverable;
        }
    }

}
