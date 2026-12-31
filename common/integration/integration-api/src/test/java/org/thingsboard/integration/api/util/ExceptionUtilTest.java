// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.integration.api.util;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.thingsboard.script.api.TbScriptException;
import org.thingsboard.server.common.data.id.ConverterId;

import javax.script.ScriptException;
import java.util.UUID;
import java.util.concurrent.ExecutionException;

import static org.assertj.core.api.Assertions.assertThat;

public class ExceptionUtilTest {

    private final ConverterId converterId = new ConverterId(UUID.randomUUID());

    @Test
    void givenTbelScriptError_whenStackTraceDisabled_thenReturnsScriptErrorMessage() {
        var tbelError = new TbScriptException(UUID.randomUUID(), TbScriptException.ErrorCode.RUNTIME, "",
                "Device name is missing.", new RuntimeException("Device name is missing."));

        String message = ExceptionUtil.toString(new ExecutionException(tbelError), converterId, false);

        assertThat(message).isEqualTo("Device name is missing.");
    }

    @Test
    void givenJsScriptError_whenStackTraceDisabled_thenReturnsScriptExceptionMessage() {
        var jsError = new TbScriptException(UUID.randomUUID(), TbScriptException.ErrorCode.RUNTIME, "",
                new ScriptException("Error: Device name is missing."));

        String message = ExceptionUtil.toString(new ExecutionException(jsError), converterId, false);

        assertThat(message).isEqualTo("Error: Device name is missing.");
    }

    @Test
    void givenUnknownError_whenStackTraceDisabled_thenHidesDetails() {
        String message = ExceptionUtil.toString(new IllegalStateException("internal"), converterId, false);

        assertThat(message).isEqualTo("Please contact system administrator");
    }

    @Test
    void givenTbelScriptError_whenStackTraceEnabled_thenReturnsScriptErrorMessageOnly() {
        var tbelError = new TbScriptException(UUID.randomUUID(), TbScriptException.ErrorCode.RUNTIME, "",
                "Device name is missing.", new RuntimeException("Device name is missing."));

        String message = ExceptionUtil.toString(new ExecutionException(tbelError), converterId, true);

        assertThat(message).isEqualTo("Device name is missing.");
    }

    @Test
    void givenUnknownError_whenStackTraceEnabled_thenReturnsStackTrace() {
        String message = ExceptionUtil.toString(new IllegalStateException("internal"), converterId, true);

        assertThat(message).startsWith("java.lang.IllegalStateException: internal")
                .contains("\tat ");
    }

    @ParameterizedTest
    @EnumSource(value = TbScriptException.ErrorCode.class, names = {"TIMEOUT", "OTHER"})
    void givenScriptErrorNotMeantForUser_whenStackTraceDisabled_thenHidesDetails(TbScriptException.ErrorCode errorCode) {
        var error = new TbScriptException(UUID.randomUUID(), errorCode, "", new RuntimeException("Script memory overflow!"));

        assertThat(ExceptionUtil.getScriptErrorText(new ExecutionException(error))).isNull();
        assertThat(ExceptionUtil.toString(new ExecutionException(error), converterId, false)).isEqualTo("Please contact system administrator");
    }

    @Test
    void givenScriptErrorWithoutOwnText_thenNoScriptErrorText() {
        var error = new TbScriptException(UUID.randomUUID(), TbScriptException.ErrorCode.RUNTIME, "", "", new RuntimeException("details"));

        assertThat(ExceptionUtil.getScriptErrorText(new ExecutionException(error))).isNull();
    }

    @Test
    void givenScriptErrorWrappedByEvaluator_thenReturnsScriptErrorText() {
        var error = new TbScriptException(UUID.randomUUID(), TbScriptException.ErrorCode.COMPILATION, "",
                "[Error: unexpected end of statement]", new RuntimeException("compile"));
        var evaluatorError = new IllegalArgumentException("Can't compile script: " + error, new ExecutionException(error));

        assertThat(ExceptionUtil.getScriptErrorText(evaluatorError)).isEqualTo("[Error: unexpected end of statement]");
    }

    @Test
    void givenScriptExceptionInsideHiddenScriptError_thenNoScriptErrorText() {
        var error = new TbScriptException(UUID.randomUUID(), TbScriptException.ErrorCode.TIMEOUT, "",
                new RuntimeException("CPU abuse", new ScriptException("Error: internal")));

        assertThat(ExceptionUtil.getScriptErrorText(new ExecutionException(error))).isNull();
    }

}
