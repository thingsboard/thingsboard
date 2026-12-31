// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.integration.api.util;

import com.google.gson.JsonParseException;
import lombok.extern.slf4j.Slf4j;
import org.thingsboard.script.api.TbScriptException;
import org.thingsboard.server.common.data.StringUtils;
import org.thingsboard.server.common.data.id.EntityId;
import org.thingsboard.server.common.msg.tools.TbRateLimitsException;

import javax.script.ScriptException;
import java.io.PrintWriter;
import java.io.StringWriter;

@Slf4j
public class ExceptionUtil {

    @SuppressWarnings("unchecked")
    public static <T extends Exception> T lookupException(Throwable source, Class<T> clazz) {
        Exception e = lookupExceptionInCause(source, clazz);
        if (e != null) {
            return (T) e;
        } else {
            return null;
        }
    }

    public static Exception lookupExceptionInCause(Throwable source, Class<? extends Exception>... clazzes) {
        if (source == null) {
            return null;
        }
        for (Class<?> clazz : clazzes) {
            if (clazz.isAssignableFrom(source.getClass())) {
                return (Exception) source;
            }
        }
        return lookupExceptionInCause(source.getCause(), clazzes);
    }

    /**
     * Returns the text of a script error that is meant for the user, or {@code null} for any other error.
     * <p>
     * The text is composed by the code that throws the error. A {@link TbScriptException} is shown only with the
     * {@code RUNTIME} or {@code COMPILATION} error code, using the {@link ScriptException} it wraps if any (local JS),
     * or its own message. Timeouts, limits and internal faults ({@code TIMEOUT}, {@code OTHER}) are not meant for the user.
     * A {@link ScriptException} outside of a {@link TbScriptException} is shown as is.
     */
    public static String getScriptErrorText(Throwable e) {
        TbScriptException tbScriptException = lookupException(e, TbScriptException.class);
        String text;
        if (tbScriptException == null) {
            ScriptException scriptException = lookupException(e, ScriptException.class);
            text = scriptException != null ? scriptException.getMessage() : null;
        } else if (tbScriptException.getErrorCode() == TbScriptException.ErrorCode.RUNTIME
                || tbScriptException.getErrorCode() == TbScriptException.ErrorCode.COMPILATION) {
            ScriptException scriptException = lookupException(tbScriptException, ScriptException.class);
            text = scriptException != null ? scriptException.getMessage() : tbScriptException.getMessage();
        } else {
            text = null;
        }
        return StringUtils.isNotEmpty(text) ? text : null;
    }

    public static String toString(Throwable e, EntityId componentId, boolean stackTraceEnabled) {
        String scriptErrorText = getScriptErrorText(e);
        if (scriptErrorText != null) {
            return scriptErrorText;
        }
        Exception exception = lookupExceptionInCause(e, JsonParseException.class, TbRateLimitsException.class);
        if (exception != null && StringUtils.isNotEmpty(exception.getMessage())) {
            return exception.getMessage();
        } else {
            if (stackTraceEnabled) {
                StringWriter sw = new StringWriter();
                e.printStackTrace(new PrintWriter(sw));
                return sw.toString();
            } else {
                log.debug("[{}] Unknown error during message processing", componentId, e);
                return "Please contact system administrator";
            }
        }
    }
}
