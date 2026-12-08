// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.solutions;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.User;
import org.thingsboard.server.common.data.exception.ThingsboardErrorCode;
import org.thingsboard.server.common.data.exception.ThingsboardException;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.id.UserId;
import org.thingsboard.server.common.data.trendz.TrendzSolutionInstallInfo;
import org.thingsboard.server.common.data.trendz.TrendzSolutionInstallRequest;
import org.thingsboard.server.service.solutions.data.SolutionInstallContext;
import org.thingsboard.server.service.solutions.data.solution.TenantSolutionTemplateInstructions;
import org.thingsboard.server.service.trendz.TrendzClient;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TrendzSolutionServiceTest {

    private static final UUID ITEM_ID = UUID.fromString("5b1a3c2e-1111-4a6b-9c1d-000000000001");
    private static final String TEMPLATE = "{\"views\": [{\"name\": \"Energy\"}]}";

    private final TenantId tenantId = TenantId.fromUUID(UUID.randomUUID());
    private final User user = new User(new UserId(UUID.randomUUID()));

    @Mock
    private TrendzClient trendzClient;

    @InjectMocks
    private TrendzSolutionService service;

    @TempDir
    private Path tempDir;

    private SolutionInstallContext ctx;

    @BeforeEach
    void setUp() {
        user.setTenantId(tenantId);
        ctx = new SolutionInstallContext(tenantId, "smart-office", ITEM_ID, tempDir, user, new TenantSolutionTemplateInstructions());
    }

    @Test
    void testProvisionTrendzWithoutTemplateDoesNothing() throws ThingsboardException {
        service.provisionTrendz(ctx);

        assertThat(ctx.isHasTrendzEntities()).isFalse();
        verifyNoInteractions(trendzClient);
    }

    @Test
    void testProvisionTrendzSendsUuidOnlyIdMapAndMergesTheReturnedIds() throws Exception {
        writeTemplate();
        UUID deviceOldId = UUID.randomUUID();
        UUID deviceNewId = UUID.randomUUID();
        UUID assetOldId = UUID.randomUUID();
        UUID viewOldId = UUID.randomUUID();
        UUID viewNewId = UUID.randomUUID();
        ctx.getRealIds().put(deviceOldId.toString(), deviceNewId.toString());
        ctx.getRealIds().put("ROOT_RULE_CHAIN", UUID.randomUUID().toString());
        ctx.getRealIds().put(assetOldId.toString(), "not-a-uuid");
        when(trendzClient.installTrendzSolution(any(), eq(user)))
                .thenReturn(new TrendzSolutionInstallInfo(Map.of(viewOldId.toString(), viewNewId.toString())));

        service.provisionTrendz(ctx);

        ArgumentCaptor<TrendzSolutionInstallRequest> captor = ArgumentCaptor.forClass(TrendzSolutionInstallRequest.class);
        verify(trendzClient).installTrendzSolution(captor.capture(), eq(user));
        TrendzSolutionInstallRequest request = captor.getValue();
        assertThat(request.solutionKey()).isEqualTo(ITEM_ID);
        assertThat(request.minTrendzVersion()).isEqualTo("1.16.2");
        assertThat(request.tbIdMap()).containsExactly(Map.entry(deviceOldId, deviceNewId));
        assertThat(request.template()).isEqualTo(JacksonUtil.toJsonNode(TEMPLATE));
        assertThat(ctx.isHasTrendzEntities()).isTrue();
        assertThat(ctx.getRealIds()).containsEntry(viewOldId.toString(), viewNewId.toString());
    }

    @Test
    void testProvisionTrendzFailureKeepsTheContextMarkedForRollback() throws Exception {
        writeTemplate();
        ThingsboardException failure = new ThingsboardException("Install Trendz solution. Bad request.", ThingsboardErrorCode.BAD_REQUEST_PARAMS);
        when(trendzClient.installTrendzSolution(any(), eq(user))).thenThrow(failure);

        assertThatThrownBy(() -> service.provisionTrendz(ctx)).isSameAs(failure);

        assertThat(ctx.isHasTrendzEntities()).isTrue();
    }

    @Test
    void testProvisionTrendzWithoutInstallResultFails() throws Exception {
        writeTemplate();
        when(trendzClient.installTrendzSolution(any(), eq(user))).thenReturn(null);

        assertThatThrownBy(() -> service.provisionTrendz(ctx))
                .isInstanceOf(ThingsboardException.class)
                .hasMessage("Trendz returned no install result");
    }

    @Test
    void testRunTasksSwallowsTrendzFailures() throws ThingsboardException {
        ctx.setHasTrendzEntities(true);
        doThrow(new ThingsboardException("Run Trendz solution tasks. Unexpected error during Trendz request.", ThingsboardErrorCode.GENERAL))
                .when(trendzClient).runTrendzSolution(ITEM_ID, user);

        assertThatCode(() -> service.runTasks(ctx)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @CsvSource({
            "1.16.2,  ,       ",
            "1.17.0,  ,       ",
            "1.16.1,  ,       1.16.2",
            "1.15.10, ,       1.16.2",
            "1.16.2,  1.16.0, ",
            "1.15.10, 1.16.0, 1.16.2",
            "1.17.0,  1.17.0, ",
            "1.16.2,  1.17.0, 1.17.0"
    })
    void testValidateTrendzComparesTheTrendzVersion(String version, String templateMinVersion, String requiredVersion) throws IOException {
        if (templateMinVersion != null) {
            Files.writeString(tempDir.resolve("solution.json"), "{\"minTrendzVersion\": \"" + templateMinVersion + "\"}");
        }
        when(trendzClient.findTrendzVersion()).thenReturn(Optional.of(version));

        assertThat(service.validateTrendz(tempDir))
                .isEqualTo(Optional.ofNullable(requiredVersion).map(TrendzSolutionService::outdatedMessage));
    }

    @Test
    void testValidateTrendzReportsAnUnreachableTrendz() {
        when(trendzClient.findTrendzVersion()).thenReturn(Optional.empty());

        assertThat(service.validateTrendz(tempDir)).contains(TrendzSolutionService.TRENDZ_NOT_REACHABLE_MESSAGE);
    }

    private void writeTemplate() throws IOException {
        Path template = tempDir.resolve("trendz/template.json");
        Files.createDirectories(template.getParent());
        Files.writeString(template, TEMPLATE);
    }

}
