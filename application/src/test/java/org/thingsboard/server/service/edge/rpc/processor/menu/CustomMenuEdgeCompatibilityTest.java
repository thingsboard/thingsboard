// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.edge.rpc.processor.menu;

import org.junit.jupiter.api.Test;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.menu.CustomMenuConfig;
import org.thingsboard.server.common.data.menu.CustomMenuItem;
import org.thingsboard.server.common.data.menu.DefaultMenuItem;
import org.thingsboard.server.common.data.menu.MenuItem;
import org.thingsboard.server.gen.edge.v1.EdgeVersion;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

public class CustomMenuEdgeCompatibilityTest {

    private static final String MIXED_MENU = """
            {"items": [
              {"type": "CUSTOM", "name": "My section", "menuItemType": "SECTION", "visible": true, "pages": [
                {"type": "DEFAULT", "id": "dashboards", "visible": true},
                {"type": "CUSTOM", "name": "Docs", "menuItemType": "LINK", "visible": true}
              ]},
              {"type": "DEFAULT", "id": "monitor", "visible": true, "pages": [
                {"type": "DEFAULT", "id": "alarms", "visible": true},
                {"type": "CUSTOM", "name": "Grafana", "menuItemType": "LINK", "visible": true}
              ]},
              {"type": "DEFAULT", "id": "notifications_center", "visible": true}
            ]}""";

    @Test
    public void readsSectionsWithBuiltInAndCustomPages() {
        CustomMenuConfig config = JacksonUtil.fromString(MIXED_MENU, CustomMenuConfig.class);

        List<MenuItem> sectionPages = config.getItems().get(0).getPages();
        assertThat(sectionPages.get(0)).isInstanceOf(DefaultMenuItem.class);
        assertThat(sectionPages.get(1)).isInstanceOf(CustomMenuItem.class);
        List<MenuItem> monitorPages = config.getItems().get(1).getPages();
        assertThat(monitorPages.get(1)).isInstanceOf(CustomMenuItem.class);
    }

    @Test
    public void movesPagesOfTheOtherKindToTheTopLevelAfterTheirSection() {
        CustomMenuConfig config = JacksonUtil.fromString(MIXED_MENU, CustomMenuConfig.class);

        CustomMenuEdgeCompatibility.splitMixedSections(config);

        assertThat(config.getItems()).extracting(CustomMenuEdgeCompatibilityTest::label)
                .containsExactly("My section", "dashboards", "monitor", "Grafana", "notifications_center");
        assertThat(config.getItems().get(0).getPages()).extracting(CustomMenuEdgeCompatibilityTest::label)
                .containsExactly("Docs");
        assertThat(config.getItems().get(2).getPages()).extracting(CustomMenuEdgeCompatibilityTest::label)
                .containsExactly("alarms");
        // An old edge must be able to read the result.
        String json = JacksonUtil.toString(config);
        assertThat(JacksonUtil.fromString(json, CustomMenuConfig.class).getItems()).hasSize(5);
    }

    @Test
    public void leavesMenusWithoutMixedSectionsUnchanged() {
        String menu = """
                {"items": [
                  {"type": "DEFAULT", "id": "monitor", "visible": true, "pages": [{"type": "DEFAULT", "id": "alarms", "visible": true}]},
                  {"type": "CUSTOM", "name": "Docs", "menuItemType": "LINK", "visible": true}
                ]}""";
        CustomMenuConfig config = JacksonUtil.fromString(menu, CustomMenuConfig.class);

        CustomMenuEdgeCompatibility.splitMixedSections(config);

        assertThat(JacksonUtil.toString(config)).isEqualTo(JacksonUtil.toString(JacksonUtil.fromString(menu, CustomMenuConfig.class)));
    }

    @Test
    public void dropsEmptyPages() {
        String menu = """
                {"items": [{"type": "DEFAULT", "id": "monitor", "visible": true, "pages": [null, {"type": "DEFAULT", "id": "alarms", "visible": true}]}]}""";
        CustomMenuConfig config = JacksonUtil.fromString(menu, CustomMenuConfig.class);

        CustomMenuEdgeCompatibility.splitMixedSections(config);

        assertThat(config.getItems()).hasSize(1);
        assertThat(config.getItems().get(0).getPages()).extracting(CustomMenuEdgeCompatibilityTest::label)
                .containsExactly("alarms");
    }

    @Test
    public void sendsMixedSectionsOnlyToEdgesNewerThan442() {
        assertThat(CustomMenuEdgeCompatibility.supportsMixedSections(EdgeVersion.V_4_4_1)).isFalse();
        assertThat(CustomMenuEdgeCompatibility.supportsMixedSections(EdgeVersion.V_4_4_2)).isFalse();
        assertThat(CustomMenuEdgeCompatibility.supportsMixedSections(EdgeVersion.V_3_8_0)).isFalse();
        assertThat(CustomMenuEdgeCompatibility.supportsMixedSections(EdgeVersion.V_4_4_2_1)).isTrue();
        assertThat(CustomMenuEdgeCompatibility.supportsMixedSections(EdgeVersion.V_LATEST)).isTrue();
    }

    @Test
    public void doesNotLiftPagesOutOfHiddenSections() {
        String menu = """
                {"items": [
                  {"type": "CUSTOM", "name": "My section", "menuItemType": "SECTION", "visible": false, "pages": [
                    {"type": "DEFAULT", "id": "dashboards", "visible": true}
                  ]},
                  {"type": "DEFAULT", "id": "monitor", "visible": false, "pages": [
                    {"type": "CUSTOM", "name": "Grafana", "menuItemType": "LINK", "visible": true}
                  ]}
                ]}""";
        CustomMenuConfig config = JacksonUtil.fromString(menu, CustomMenuConfig.class);

        CustomMenuEdgeCompatibility.splitMixedSections(config);

        assertThat(config.getItems()).extracting(CustomMenuEdgeCompatibilityTest::label)
                .containsExactly("My section", "monitor");
        assertThat(config.getItems()).allSatisfy(item -> assertThat(item.getPages()).isEmpty());
    }

    private static String label(MenuItem item) {
        return item instanceof CustomMenuItem customItem ? customItem.getName() : ((DefaultMenuItem) item).getId();
    }

}
