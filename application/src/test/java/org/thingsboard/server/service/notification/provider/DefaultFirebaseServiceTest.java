// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.notification.provider;

import com.google.firebase.messaging.Message;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class DefaultFirebaseServiceTest {

    private static final String FID = "dWmQ3xK8T0yQb1Zr4nV_-a";

    @ParameterizedTest
    @ValueSource(strings = {
            FID,
            // migrated from a legacy Instance ID
            "cWmQ3xK8T0y"
    })
    void sendsToFidAsFid(String target) {
        Message.Builder message = mock(Message.Builder.class, RETURNS_SELF);

        DefaultFirebaseService.setTarget(message, target);

        verify(message).setFid(target);
        verify(message, never()).setToken(anyString());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            FID + ":APA91bGq2mXq8b3k1F0vY9t7Qy4LZp2kR6sW1uE5oN3hJ8dC0aV7xM2iB9fT4gK6lP1zS3rD5eH8jU0wQ7nY2cO4",
            "cWmQ3xK8T0y:APA91bGq2mXq8b3k1F0vY9t7Qy4LZp2kR6sW1uE5oN3hJ8dC0aV7xM2iB9fT4gK6lP1zS3rD5eH8jU0wQ7nY2cO4",
            // issued by GCM
            "APA91bGq2mXq8b3k1F0vY9t7Qy4LZp2kR6sW1uE5oN3hJ8dC0aV7xM2iB9fT4gK6lP1zS3rD5eH8jU0wQ7nY2cO4"
    })
    void sendsToRegistrationTokenAsToken(String target) {
        Message.Builder message = mock(Message.Builder.class, RETURNS_SELF);

        DefaultFirebaseService.setTarget(message, target);

        verify(message).setToken(target);
        verify(message, never()).setFid(anyString());
    }

}
