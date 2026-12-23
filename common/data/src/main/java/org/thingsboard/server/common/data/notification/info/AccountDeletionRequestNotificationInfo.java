// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.common.data.notification.info;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.thingsboard.server.common.data.id.UserId;

import java.util.Map;

import static org.thingsboard.server.common.data.util.CollectionsUtil.mapOf;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AccountDeletionRequestNotificationInfo implements NotificationInfo {

    private UserId userId;
    private String userEmail;
    private String baseUrl;

    @Override
    public Map<String, String> getTemplateData() {
        return mapOf(
                "userId", userId.toString(),
                "userEmail", userEmail,
                "baseUrl", baseUrl
        );
    }

    @Override
    public UserId getExcludedRecipientId() {
        return userId;
    }

}
