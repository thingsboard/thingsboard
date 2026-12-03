// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.msa.ui.pages;

import org.openqa.selenium.By;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebDriverException;
import org.openqa.selenium.support.ui.ExpectedConditions;

import static org.assertj.core.api.Assertions.fail;

public class DashboardWidgetHelper extends DashboardWidgetElements {
    public DashboardWidgetHelper(WebDriver driver) {
        super(driver);
    }

    /**
     * Waits until the element with the given id inside a widget has exactly the expected (trimmed) text and returns it.
     */
    public String waitUntilWidgetContentTextIs(String elementId, String expectedText) {
        String locator = String.format(WIDGET_CONTENT_ELEMENT_BY_ID, elementId);
        try {
            wait.until(ExpectedConditions.textToBe(By.xpath(locator), expectedText));
        } catch (WebDriverException e) {
            fail("Widget element '" + elementId + "' text is not '" + expectedText + "', actual: '" +
                    widgetContentElement(elementId).getText() + "'");
        }
        return widgetContentElement(elementId).getText();
    }

    public boolean variableNotSetOverlayIsNotPresent() {
        return elementIsNotPresent(VARIABLE_NOT_SET_OVERLAY);
    }
}
