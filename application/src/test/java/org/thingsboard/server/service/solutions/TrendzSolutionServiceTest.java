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
import org.thingsboard.server.common.data.subscription.SubscriptionEntry;
import org.thingsboard.server.common.data.subscription.SubscriptionErrorCode;
import org.thingsboard.server.common.data.subscription.SubscriptionException;
import org.thingsboard.server.common.data.trendz.TrendzSolutionInstallInfo;
import org.thingsboard.server.common.data.trendz.TrendzSolutionInstallRequest;
import org.thingsboard.server.common.data.wl.WhiteLabelingParams;
import org.thingsboard.server.dao.subscription.SubscriptionService;
import org.thingsboard.server.dao.wl.WhiteLabelingService;
import org.thingsboard.server.exception.TrendzUnavailableException;
import org.thingsboard.server.exception.TrendzUnavailableReason;
import org.thingsboard.server.service.solutions.data.SolutionInstallContext;
import org.thingsboard.server.service.solutions.data.solution.TenantSolutionTemplateInstructions;
import org.thingsboard.server.service.trendz.TrendzClient;
import org.thingsboard.server.service.trendz.TrendzClient.TrendzAccess;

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
import static org.mockito.Mockito.never;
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
    @Mock
    private SubscriptionService subscriptionService;
    @Mock
    private WhiteLabelingService whiteLabelingService;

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

        assertThat(ctx.isTrendzInstalled()).isFalse();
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
        assertThat(ctx.isTrendzInstalled()).isTrue();
        assertThat(ctx.getRealIds()).containsEntry(viewOldId.toString(), viewNewId.toString());
    }

    @Test
    void testProvisionTrendzFailureReportsOneMessageAndKeepsTheContextMarkedForRollback() throws Exception {
        writeTemplate();
        ThingsboardException failure = new ThingsboardException("Install Trendz solution. Bad request.", ThingsboardErrorCode.BAD_REQUEST_PARAMS);
        when(trendzClient.installTrendzSolution(any(), eq(user))).thenThrow(failure);

        assertThatThrownBy(() -> service.provisionTrendz(ctx))
                .isInstanceOf(ThingsboardException.class)
                .hasMessage(TrendzSolutionService.installFailedMessage(TrendzSolutionService.TRENDZ_NAME))
                .hasCause(failure);

        assertThat(ctx.isTrendzInstalled()).isTrue();
    }

    @Test
    void testProvisionTrendzFailureNamesTheWhiteLabeledTrendz() throws Exception {
        writeTemplate();
        WhiteLabelingParams params = new WhiteLabelingParams();
        params.setOverrideTrendzName(true);
        when(subscriptionService.whiteLabelingEnabled(tenantId)).thenReturn(true);
        when(whiteLabelingService.getMergedTenantWhiteLabelingParams(tenantId)).thenReturn(params);
        when(trendzClient.installTrendzSolution(any(), eq(user))).thenReturn(null);

        assertThatThrownBy(() -> service.provisionTrendz(ctx))
                .isInstanceOf(ThingsboardException.class)
                .hasMessage(TrendzSolutionService.installFailedMessage(TrendzSolutionService.ADVANCED_ANALYTICS_NAME))
                .message().doesNotContain(TrendzSolutionService.TRENDZ_NAME);
    }

    @Test
    void testProvisionTrendzWithoutInstallResultFails() throws Exception {
        writeTemplate();
        when(trendzClient.installTrendzSolution(any(), eq(user))).thenReturn(null);

        assertThatThrownBy(() -> service.provisionTrendz(ctx))
                .isInstanceOf(ThingsboardException.class)
                .hasMessage(TrendzSolutionService.installFailedMessage(TrendzSolutionService.TRENDZ_NAME));
    }

    @Test
    void testRunTasksSwallowsTrendzFailures() throws ThingsboardException {
        ctx.setTrendzInstalled(true);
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
            "1.16.2,  1.17.0, 1.17.0",
            "1.16.1,  '99.0.0<img src=x>', 1.16.2",
            "1.17.0,  latest, "
    })
    void testValidateTrendzComparesTheTrendzVersion(String version, String templateMinVersion, String requiredVersion) throws IOException {
        writeTemplate();
        if (templateMinVersion != null) {
            Files.writeString(tempDir.resolve("solution.json"), "{\"minTrendzVersion\": \"" + templateMinVersion + "\"}");
        }
        when(trendzClient.checkTrendzAccess(user)).thenReturn(TrendzAccess.ACCESSIBLE);
        when(trendzClient.findTrendzVersion()).thenReturn(Optional.of(version));

        if (requiredVersion == null) {
            assertThatCode(() -> service.validateTrendz(tempDir, user)).doesNotThrowAnyException();
        } else {
            assertTrendzProblem(TrendzUnavailableReason.OUTDATED, TrendzSolutionService.outdatedMessage(TrendzSolutionService.TRENDZ_NAME, requiredVersion), requiredVersion);
        }
    }

    @Test
    void testValidateTrendzReportsATrendzThatIsNotSynced() throws IOException {
        writeTemplate();
        when(trendzClient.checkTrendzAccess(user)).thenReturn(TrendzAccess.NOT_SYNCED);

        assertTrendzProblem(TrendzUnavailableReason.NOT_SYNCED, TrendzSolutionService.notSyncedMessage(TrendzSolutionService.TRENDZ_NAME), "1.16.2");
        verify(trendzClient, never()).findTrendzVersion();
    }

    @Test
    void testValidateTrendzReportsAnUnreachableTrendz() throws IOException {
        writeTemplate();
        when(trendzClient.checkTrendzAccess(user)).thenReturn(TrendzAccess.UNREACHABLE);
        when(trendzClient.findTrendzVersion()).thenReturn(Optional.empty());

        assertTrendzProblem(TrendzUnavailableReason.UNREACHABLE, TrendzSolutionService.notReachableMessage(TrendzSolutionService.TRENDZ_NAME), "1.16.2");
    }

    @Test
    void testValidateTrendzReportsATrendzThatAnswersItsVersionButFailsAuthenticatedRequests() throws IOException {
        writeTemplate();
        when(trendzClient.checkTrendzAccess(user)).thenReturn(TrendzAccess.UNREACHABLE);
        when(trendzClient.findTrendzVersion()).thenReturn(Optional.of("1.17.0"));

        assertTrendzProblem(TrendzUnavailableReason.UNREACHABLE, TrendzSolutionService.notReachableMessage(TrendzSolutionService.TRENDZ_NAME), "1.16.2");
    }

    @Test
    void testValidateTrendzReportsAnOutdatedTrendzBeforeAFailedAuthenticatedRequest() throws IOException {
        writeTemplate();
        when(trendzClient.checkTrendzAccess(user)).thenReturn(TrendzAccess.UNREACHABLE);
        when(trendzClient.findTrendzVersion()).thenReturn(Optional.of("1.16.1"));

        assertTrendzProblem(TrendzUnavailableReason.OUTDATED, TrendzSolutionService.outdatedMessage(TrendzSolutionService.TRENDZ_NAME, "1.16.2"), "1.16.2");
    }

    @Test
    void testValidateTrendzSkipsASolutionWithoutTrendz() throws IOException {
        Files.writeString(tempDir.resolve("solution.json"), "{\"title\": \"Smart Office\"}");

        assertThatCode(() -> service.validateTrendz(tempDir, user)).doesNotThrowAnyException();
        verifyNoInteractions(subscriptionService, trendzClient);
    }

    @Test
    void testValidateTrendzChecksASolutionFlaggedAsRequiringTrendz() throws IOException {
        Files.writeString(tempDir.resolve("solution.json"), "{\"requiresTrendz\": true}");
        when(trendzClient.checkTrendzAccess(user)).thenReturn(TrendzAccess.NOT_SYNCED);

        assertTrendzProblem(TrendzUnavailableReason.NOT_SYNCED, TrendzSolutionService.notSyncedMessage(TrendzSolutionService.TRENDZ_NAME), "1.16.2");
        verify(subscriptionService).checkTrendzAllowed(tenantId);
    }

    @Test
    void testValidateTrendzRefusesWhenThePlanHasNoTrendz() throws IOException {
        writeTemplate();
        SubscriptionException planRefusal = new SubscriptionException("Trendz feature is disabled!",
                SubscriptionErrorCode.FEATURE_DISABLED, SubscriptionEntry.TRENDZ, 0);
        doThrow(planRefusal).when(subscriptionService).checkTrendzAllowed(tenantId);

        assertThatThrownBy(() -> service.validateTrendz(tempDir, user)).isSameAs(planRefusal);
        verifyNoInteractions(trendzClient);
    }

    @Test
    void testRollbackDeletesTheTrendzContentOfAnInstalledSolution() throws ThingsboardException {
        ctx.setTrendzInstalled(true);

        service.rollback(ctx);

        verify(trendzClient).deleteTrendzSolution(ITEM_ID, user);
    }

    @Test
    void testRollbackLeavesTrendzAloneWhenNothingWasInstalledThere() {
        service.rollback(ctx);

        verifyNoInteractions(trendzClient);
    }

    @Test
    void testDeleteSwallowsTrendzFailures() throws ThingsboardException {
        doThrow(new ThingsboardException("Trendz is down", ThingsboardErrorCode.GENERAL)).when(trendzClient).deleteTrendzSolution(ITEM_ID, user);

        assertThatCode(() -> service.delete(user, ITEM_ID)).doesNotThrowAnyException();
    }

    private void assertTrendzProblem(TrendzUnavailableReason reason, String message, String requiredVersion) {
        assertThatThrownBy(() -> service.validateTrendz(tempDir, user))
                .isInstanceOfSatisfying(TrendzUnavailableException.class, e -> {
                    assertThat(e.getReason()).isEqualTo(reason);
                    assertThat(e.getMessage()).isEqualTo(message);
                    assertThat(e.getRequiredVersion()).isEqualTo(requiredVersion);
                });
    }

    private void writeTemplate() throws IOException {
        Path template = tempDir.resolve("trendz/template.json");
        Files.createDirectories(template.getParent());
        Files.writeString(template, TEMPLATE);
    }

}
