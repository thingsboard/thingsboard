// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
package org.thingsboard.common.util;

public interface RecoveryAware {

    boolean isUnrecoverable();

    /**
     * Returns true if the throwable or any of its causes is flagged as unrecoverable.
     * Single place to decide whether a failure is worth retrying, so the retry layers can't disagree.
     */
    static boolean isUnrecoverable(Throwable t) {
        while (t != null) {
            if (t instanceof RecoveryAware recoveryAware && recoveryAware.isUnrecoverable()) {
                return true;
            }
            Throwable cause = t.getCause();
            t = cause != t ? cause : null;
        }
        return false;
    }

}
