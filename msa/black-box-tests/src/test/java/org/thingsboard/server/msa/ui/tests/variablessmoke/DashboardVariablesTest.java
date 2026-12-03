// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.msa.ui.tests.variablessmoke;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.qameta.allure.Description;
import io.qameta.allure.Epic;
import io.qameta.allure.Feature;
import org.openqa.selenium.support.ui.ExpectedConditions;
import org.openqa.selenium.support.ui.WebDriverWait;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.Dashboard;
import org.thingsboard.server.common.data.id.DashboardId;
import org.thingsboard.server.common.data.id.VariableId;
import org.thingsboard.server.common.data.variable.Variable;
import org.thingsboard.server.msa.ui.base.AbstractDriverBaseTest;
import org.thingsboard.server.msa.ui.pages.DashboardWidgetHelper;
import org.thingsboard.server.msa.ui.pages.LoginPageHelper;
import org.thingsboard.server.msa.ui.pages.SideBarMenuViewHelper;
import org.thingsboard.server.msa.ui.utils.EntityPrototypes;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.thingsboard.server.msa.TestProperties.getBaseUiUrl;
import static org.thingsboard.server.msa.ui.base.AbstractBasePage.random;

@Epic("Variables smoke tests")
@Feature("Variables in widget settings")
public class DashboardVariablesTest extends AbstractDriverBaseTest {

    private static final String HTML_CARD_FQN = "system.cards.html_card";
    private static final String CARD_ELEMENT_ID = "bbt-var";
    private static final String VARIABLE_VALUE = "Hello from variable";
    private static final String CHANGED_VARIABLE_VALUE = "Changed value";
    private static final String DASHBOARD_FIXTURE = "variablesDashboard.json";

    private DashboardWidgetHelper dashboardWidget;
    private SideBarMenuViewHelper sideBarMenuView;
    private String variableName;
    private String placeholder;
    private VariableId variableId;
    private DashboardId dashboardId;

    @BeforeClass
    public void login() {
        new LoginPageHelper(driver).authorizationTenant();
        dashboardWidget = new DashboardWidgetHelper(driver);
        sideBarMenuView = new SideBarMenuViewHelper(driver);
    }

    @BeforeMethod
    public void createVariableAndDashboard() {
        variableName = "bbt-var-" + random();
        placeholder = "${tbvar:" + variableName + "}";

        Variable variable = new Variable();
        variable.setName(variableName);
        variable.setValue(VARIABLE_VALUE);
        variable.setDescription("Created by black-box UI test");
        variableId = testRestClient.saveVariable(variable).getId();

        Dashboard dashboard = EntityPrototypes.defaultDashboardPrototype("Variables dashboard ");
        dashboard.setConfiguration(htmlCardDashboardConfiguration("<div id='" + CARD_ELEMENT_ID + "'>" + placeholder + "</div>"));
        dashboardId = testRestClient.postDashboard(dashboard).getId();
    }

    @AfterMethod
    public void deleteVariableAndDashboard() {
        deleteDashboardById(dashboardId);
        dashboardId = null;
        if (variableId != null) {
            testRestClient.deleteVariable(variableId);
            variableId = null;
        }
    }

    @Test(groups = "smoke")
    @Description("Variable placeholder in HTML card settings is resolved in the browser and is not persisted to the dashboard")
    public void variablePlaceholderIsResolvedInWidgetSettings() {
        openDashboard(dashboardId);

        String cardText = dashboardWidget.waitUntilWidgetContentTextIs(CARD_ELEMENT_ID, VARIABLE_VALUE);

        assertThat(cardText).as("HTML card shows the variable value").isEqualTo(VARIABLE_VALUE);
        assertThat(cardText).as("HTML card does not show the raw placeholder").doesNotContain("${tbvar:");
        assertThat(dashboardWidget.variableNotSetOverlayIsNotPresent()).as("'Variable is not set' overlay is not shown").isTrue();

        String storedCardHtml = getStoredCardHtml(dashboardId);
        assertThat(storedCardHtml).as("Stored dashboard keeps the placeholder").contains(placeholder);
        assertThat(storedCardHtml).as("Resolved value is not persisted to the dashboard").doesNotContain(VARIABLE_VALUE);
    }

    @Test(groups = "smoke")
    @Description("Widget shows the 'Variable is not set' overlay after the referenced variable is deleted")
    public void widgetShowsNotSetOverlayWhenVariableIsDeleted() {
        openDashboard(dashboardId);
        dashboardWidget.waitUntilWidgetContentTextIs(CARD_ELEMENT_ID, VARIABLE_VALUE);

        testRestClient.deleteVariable(variableId);
        variableId = null;
        assertThat(testRestClient.getVariableValues(variableName)).as("Deleted variable is not returned by the values API")
                .doesNotContainKey(variableName);

        refreshPage();

        assertIsDisplayed(dashboardWidget.variableNotSetOverlay());
        assertIsDisplayed(dashboardWidget.variableNotSetMessage(variableName));
        assertThat(dashboardWidget.variableNotSetMessage(variableName).getText())
                .as("Overlay names the missing variable")
                .isEqualTo("Variable " + variableName + " is not set on this environment");
        assertThat(getStoredCardHtml(dashboardId)).as("Stored dashboard still keeps the placeholder").contains(placeholder);
    }

    @Test(groups = "smoke")
    @Description("Widget shows the changed value when the dashboard is opened again without reloading the page")
    public void widgetShowsChangedValueAfterInAppNavigation() {
        openDashboard(dashboardId);
        dashboardWidget.waitUntilWidgetContentTextIs(CARD_ELEMENT_ID, VARIABLE_VALUE);

        // leave the dashboard inside the app, so the loaded values stay in the browser
        // (a script click: the native click on the side menu link is sometimes dropped by ChromeDriver)
        jsClick(sideBarMenuView.dashboardsBtn());
        new WebDriverWait(driver, Duration.ofSeconds(10))
                .until(ExpectedConditions.not(ExpectedConditions.urlContains(dashboardId.getId().toString())));

        Variable variable = new Variable(variableId);
        variable.setName(variableName);
        variable.setValue(CHANGED_VARIABLE_VALUE);
        testRestClient.saveVariable(variable);

        // back to the dashboard, again without reloading the page: the widget must start with the new value
        driver.navigate().back();
        urlContains(dashboardId.getId().toString());
        assertThat(dashboardWidget.waitUntilWidgetContentTextIs(CARD_ELEMENT_ID, CHANGED_VARIABLE_VALUE))
                .as("HTML card shows the changed value").isEqualTo(CHANGED_VARIABLE_VALUE);
    }

    private void openDashboard(DashboardId dashboardId) {
        driver.get(getBaseUiUrl() + "/dashboards/all/" + dashboardId.getId());
        urlContains(dashboardId.getId().toString());
    }

    private String getStoredCardHtml(DashboardId dashboardId) {
        JsonNode widgets = testRestClient.getDashboardById(dashboardId).getConfiguration().get("widgets");
        assertThat(widgets).as("Stored dashboard widgets").isNotNull();
        assertThat(widgets.size()).as("Stored dashboard widget count").isEqualTo(1);
        return widgets.elements().next().get("config").get("settings").get("cardHtml").asText();
    }

    private static JsonNode htmlCardDashboardConfiguration(String cardHtml) {
        JsonNode configuration;
        try (InputStream fixture = DashboardVariablesTest.class.getClassLoader().getResourceAsStream(DASHBOARD_FIXTURE)) {
            assertThat(fixture).as("Dashboard fixture " + DASHBOARD_FIXTURE).isNotNull();
            configuration = JacksonUtil.toJsonNode(new String(fixture.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        ObjectNode settings = (ObjectNode) configuration.get("widgets").elements().next().get("config").get("settings");
        settings.put("cardHtml", cardHtml);
        return configuration;
    }
}
