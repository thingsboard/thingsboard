// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.integration.api.converter;

import com.google.common.util.concurrent.Futures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.thingsboard.integration.api.data.IntegrationMetaData;
import org.thingsboard.script.api.ScriptInvokeService;
import org.thingsboard.script.api.TbScriptException;
import org.thingsboard.server.common.data.id.ConverterId;
import org.thingsboard.server.common.data.id.DeviceId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.script.ScriptLanguage;
import org.thingsboard.server.common.msg.TbMsg;
import org.thingsboard.server.common.msg.TbMsgMetaData;

import javax.script.ScriptException;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ScriptDownlinkEvaluatorTest {

    private final ScriptInvokeService scriptInvokeService = mock(ScriptInvokeService.class);
    private ScriptDownlinkEvaluator evaluator;

    @BeforeEach
    void setUp() {
        when(scriptInvokeService.getLanguage()).thenReturn(ScriptLanguage.TBEL);
        when(scriptInvokeService.eval(any(), any(), any(), any(String[].class))).thenReturn(Futures.immediateFuture(UUID.randomUUID()));
        evaluator = new ScriptDownlinkEvaluator(TenantId.SYS_TENANT_ID, scriptInvokeService, new ConverterId(UUID.randomUUID()), "return {};");
    }

    @Test
    void givenScriptRuntimeError_whenExecuting_thenScriptErrorText() {
        givenInvokeFails(new TbScriptException(UUID.randomUUID(), TbScriptException.ErrorCode.RUNTIME, "",
                "Device is offline", new RuntimeException("Device is offline")));

        assertThatThrownBy(this::execute).isInstanceOf(ScriptException.class)
                .hasMessage("Failed to execute script: Device is offline");
    }

    @ParameterizedTest
    @EnumSource(value = TbScriptException.ErrorCode.class, names = {"TIMEOUT", "OTHER"})
    void givenScriptErrorNotMeantForUser_whenExecuting_thenScriptExceptionWithoutDetails(TbScriptException.ErrorCode errorCode) {
        givenInvokeFails(new TbScriptException(UUID.randomUUID(), errorCode, "", new RuntimeException("Script memory overflow!")));

        assertThatThrownBy(this::execute).isInstanceOf(ScriptException.class)
                .hasMessage("Failed to execute script")
                .hasNoCause();
    }

    private void givenInvokeFails(Exception error) {
        when(scriptInvokeService.invokeScript(any(), any(), any(), any(Object[].class))).thenReturn(Futures.immediateFailedFuture(error));
    }

    private void execute() throws ScriptException {
        TbMsg msg = TbMsg.newMsg()
                .type("ATTRIBUTES_UPDATED")
                .originator(new DeviceId(UUID.randomUUID()))
                .copyMetaData(new TbMsgMetaData())
                .data("{}")
                .build();
        evaluator.execute(msg, new IntegrationMetaData(Map.of()));
    }

}
