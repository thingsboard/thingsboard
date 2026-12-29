// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.common.data.permission;

/**
 * How a user may read alarms. {@link Operation#READ} on {@link Resource#ALARM} reads every alarm of the entities the
 * user can read. {@link Operation#READ_BY_ORIGINATOR} reads only the alarms whose originator the user can read. Roles
 * add up, so a user who has both reads every alarm.
 */
public final class AlarmReadPermissions {

    private AlarmReadPermissions() {
    }

    public static boolean canReadAlarms(MergedUserPermissions permissions) {
        return permissions.hasGenericPermission(Resource.ALARM, Operation.READ)
                || permissions.hasGenericPermission(Resource.ALARM, Operation.READ_BY_ORIGINATOR);
    }

    public static boolean isReadByOriginatorOnly(MergedUserPermissions permissions) {
        return !permissions.hasGenericPermission(Resource.ALARM, Operation.READ)
                && permissions.hasGenericPermission(Resource.ALARM, Operation.READ_BY_ORIGINATOR);
    }

}
