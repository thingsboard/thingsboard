// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.integration.api.converter;

import com.google.common.util.concurrent.Futures;
import org.junit.jupiter.api.Test;
import org.thingsboard.integration.api.util.ExceptionUtil;
import org.thingsboard.script.api.ScriptInvokeService;
import org.thingsboard.script.api.TbScriptException;
import org.thingsboard.server.common.data.id.ConverterId;
import org.thingsboard.server.common.data.id.TenantId;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AbstractScriptEvaluatorTest {

    private final ScriptInvokeService scriptInvokeService = mock(ScriptInvokeService.class);

    @Test
    void givenCompilationError_whenNextMessage_thenSameErrorTextWithoutCompilingAgain() {
        TbScriptException compilationError = new TbScriptException(UUID.randomUUID(), TbScriptException.ErrorCode.COMPILATION, "",
                "[Error: unexpected end of statement]", new RuntimeException("compile"));
        when(scriptInvokeService.eval(any(), any(), any(), any(String[].class))).thenReturn(Futures.immediateFailedFuture(compilationError));
        ScriptUplinkEvaluator evaluator = newEvaluator();

        assertThatThrownBy(evaluator::validateSuccessfulScriptLazyInit).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(evaluator::validateSuccessfulScriptLazyInit).isInstanceOf(IllegalArgumentException.class)
                .satisfies(e -> assertThat(ExceptionUtil.getScriptErrorText(e)).isEqualTo("[Error: unexpected end of statement]"));
        verify(scriptInvokeService, times(1)).eval(any(), any(), any(), any(String[].class));
    }

    private ScriptUplinkEvaluator newEvaluator() {
        return new ScriptUplinkEvaluator(TenantId.SYS_TENANT_ID, scriptInvokeService, new ConverterId(UUID.randomUUID()), "return {};");
    }

}
