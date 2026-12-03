// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.msa.ui.pages;

import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebElement;
import org.thingsboard.server.msa.ui.base.AbstractBasePage;

/**
 * Elements rendered inside dashboard widgets in view mode (see ui-ngx widget.component.html).
 */
public class DashboardWidgetElements extends AbstractBasePage {
    public DashboardWidgetElements(WebDriver driver) {
        super(driver);
    }

    protected static final String WIDGET_CONTENT_ELEMENT_BY_ID = "//tb-widget//*[@id='%s']";
    protected static final String VARIABLE_NOT_SET_OVERLAY = "//tb-widget//div[contains(@class,'tb-widget-variables-not-set')]";
    protected static final String VARIABLE_NOT_SET_MESSAGE = VARIABLE_NOT_SET_OVERLAY +
            "//span[normalize-space(text()) = 'Variable %s is not set on this environment']";

    public WebElement widgetContentElement(String elementId) {
        return waitUntilVisibilityOfElementLocated(String.format(WIDGET_CONTENT_ELEMENT_BY_ID, elementId));
    }

    public WebElement variableNotSetOverlay() {
        return waitUntilVisibilityOfElementLocated(VARIABLE_NOT_SET_OVERLAY);
    }

    public WebElement variableNotSetMessage(String variableName) {
        return waitUntilVisibilityOfElementLocated(String.format(VARIABLE_NOT_SET_MESSAGE, variableName));
    }
}
