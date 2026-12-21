// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.edge.rpc.processor.menu;

import org.thingsboard.edge.rpc.EdgeVersionComparator;
import org.thingsboard.server.common.data.menu.CustomMenuConfig;
import org.thingsboard.server.common.data.menu.CustomMenuItem;
import org.thingsboard.server.common.data.menu.MenuItem;
import org.thingsboard.server.gen.edge.v1.EdgeVersion;

import java.util.ArrayList;
import java.util.List;

/**
 * Adapts a custom menu for edges that read a section's pages as a list of one kind only.
 */
final class CustomMenuEdgeCompatibility {

    private CustomMenuEdgeCompatibility() {
    }

    static boolean supportsMixedSections(EdgeVersion edgeVersion) {
        return EdgeVersionComparator.INSTANCE.compare(edgeVersion, EdgeVersion.V_4_4_2) > 0;
    }

    /**
     * Moves every page whose kind differs from its section's (a built-in page in a custom section or a custom link
     * in a built-in section) to the top level, right after that section, and drops empty items. Such pages of a hidden
     * section are dropped too: lifted to the top level they would become visible.
     */
    static void splitMixedSections(CustomMenuConfig config) {
        if (config == null || config.getItems() == null) {
            return;
        }
        List<MenuItem> items = new ArrayList<>();
        for (MenuItem item : config.getItems()) {
            if (item == null) {
                continue;
            }
            items.add(item);
            List<MenuItem> pages = item.getPages();
            if (pages == null) {
                continue;
            }
            List<MenuItem> kept = new ArrayList<>();
            for (MenuItem page : pages) {
                if (page == null) {
                    continue;
                }
                if (isCustom(page) == isCustom(item)) {
                    kept.add(page);
                } else if (item.isVisible()) {
                    items.add(page);
                }
            }
            item.setPages(kept);
        }
        config.setItems(items);
    }

    private static boolean isCustom(MenuItem item) {
        return item instanceof CustomMenuItem;
    }

}
