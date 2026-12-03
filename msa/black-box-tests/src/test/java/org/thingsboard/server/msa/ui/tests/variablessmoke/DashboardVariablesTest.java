// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.msa.ui.tests.variablessmoke;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.qameta.allure.Description;
import io.qameta.allure.Epic;
import io.qameta.allure.Feature;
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
import org.thingsboard.server.msa.ui.utils.EntityPrototypes;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.thingsboard.server.msa.TestProperties.getBaseUiUrl;
import static org.thingsboard.server.msa.ui.base.AbstractBasePage.random;

@Epic("Variables smoke tests")
@Feature("Variables in widget settings")
public class DashboardVariablesTest extends AbstractDriverBaseTest {

    private static final String HTML_CARD_FQN = "system.cards.html_card";
    private static final String CARD_ELEMENT_ID = "bbt-var";
    private static final String VARIABLE_VALUE = "Hello from variable";

    private DashboardWidgetHelper dashboardWidget;
    private String variableName;
    private String placeholder;
    private VariableId variableId;
    private DashboardId dashboardId;

    @BeforeClass
    public void login() {
        new LoginPageHelper(driver).authorizationTenant();
        dashboardWidget = new DashboardWidgetHelper(driver);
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
        assertThat(testRestClient.getVariableValues()).as("Deleted variable is not returned by the values API")
                .doesNotContainKey(variableName);

        refreshPage();

        assertIsDisplayed(dashboardWidget.variableNotSetOverlay());
        assertIsDisplayed(dashboardWidget.variableNotSetMessage(variableName));
        assertThat(dashboardWidget.variableNotSetMessage(variableName).getText())
                .as("Overlay names the missing variable")
                .isEqualTo("Variable " + variableName + " is not set on this environment");
        assertThat(getStoredCardHtml(dashboardId)).as("Stored dashboard still keeps the placeholder").contains(placeholder);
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
        String widgetId = UUID.randomUUID().toString();

        ObjectNode settings = JacksonUtil.newObjectNode();
        settings.put("cardHtml", cardHtml);
        settings.put("cardCss", "#" + CARD_ELEMENT_ID + " { font-size: 24px; }");

        ObjectNode functionKey = JacksonUtil.newObjectNode();
        functionKey.put("name", "f(x)");
        functionKey.put("type", "function");
        functionKey.put("label", "Random");
        functionKey.put("color", "#2196f3");
        functionKey.set("settings", JacksonUtil.newObjectNode());
        functionKey.put("funcBody", "return 0;");
        ObjectNode datasource = JacksonUtil.newObjectNode();
        datasource.put("type", "static");
        datasource.put("name", "function");
        datasource.set("dataKeys", JacksonUtil.newArrayNode().add(functionKey));
        ArrayNode datasources = JacksonUtil.newArrayNode().add(datasource);

        ObjectNode widgetConfig = JacksonUtil.newObjectNode();
        widgetConfig.set("datasources", datasources);
        widgetConfig.put("showTitle", false);
        widgetConfig.put("backgroundColor", "rgb(255, 255, 255)");
        widgetConfig.put("color", "rgba(0, 0, 0, 0.87)");
        widgetConfig.put("padding", "8px");
        widgetConfig.put("title", "HTML Card");
        widgetConfig.put("dropShadow", true);
        widgetConfig.set("settings", settings);

        ObjectNode widget = JacksonUtil.newObjectNode();
        widget.put("id", widgetId);
        widget.put("typeFullFqn", HTML_CARD_FQN);
        widget.put("type", "static");
        widget.put("sizeX", 8);
        widget.put("sizeY", 4);
        widget.put("row", 0);
        widget.put("col", 0);
        widget.set("config", widgetConfig);

        ObjectNode widgets = JacksonUtil.newObjectNode();
        widgets.set(widgetId, widget);

        ObjectNode widgetLayout = JacksonUtil.newObjectNode();
        widgetLayout.put("sizeX", 8);
        widgetLayout.put("sizeY", 4);
        widgetLayout.put("row", 0);
        widgetLayout.put("col", 0);
        ObjectNode layoutWidgets = JacksonUtil.newObjectNode();
        layoutWidgets.set(widgetId, widgetLayout);
        ObjectNode gridSettings = JacksonUtil.newObjectNode();
        gridSettings.put("backgroundColor", "#eeeeee");
        gridSettings.put("columns", 24);
        gridSettings.put("margin", 10);
        ObjectNode mainLayout = JacksonUtil.newObjectNode();
        mainLayout.set("widgets", layoutWidgets);
        mainLayout.set("gridSettings", gridSettings);
        ObjectNode layouts = JacksonUtil.newObjectNode();
        layouts.set("main", mainLayout);
        ObjectNode defaultState = JacksonUtil.newObjectNode();
        defaultState.put("name", "Variables dashboard");
        defaultState.put("root", true);
        defaultState.set("layouts", layouts);
        ObjectNode states = JacksonUtil.newObjectNode();
        states.set("default", defaultState);

        ObjectNode configuration = JacksonUtil.newObjectNode();
        configuration.put("description", "");
        configuration.set("widgets", widgets);
        configuration.set("states", states);
        configuration.set("entityAliases", JacksonUtil.newObjectNode());
        configuration.set("filters", JacksonUtil.newObjectNode());
        configuration.set("settings", JacksonUtil.newObjectNode().put("stateControllerId", "entity").put("showTitle", false));
        return configuration;
    }
}
