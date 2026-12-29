// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.security.system;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.thingsboard.server.common.data.security.model.IpAllowlistSettings;
import org.thingsboard.server.dao.settings.IpAllowlistSettingsService;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SysAdminIpAllowlistEnvironmentCheckTest {

    private final IpAllowlistSettingsService settingsService = mock(IpAllowlistSettingsService.class);
    private final Logger logger = (Logger) LoggerFactory.getLogger(SysAdminIpAllowlistEnvironmentCheck.class);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

    @BeforeEach
    void setUp() {
        appender.start();
        logger.addAppender(appender);
        when(settingsService.getIpAllowlistSettings()).thenReturn(new IpAllowlistSettings());
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
    }

    @Test
    void nativeForwardHeadersStrategyIsReportedAsError() {
        new SysAdminIpAllowlistEnvironmentCheck(settingsService, "", "native", true).check();

        assertThat(appender.list).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.ERROR);
            assertThat(event.getFormattedMessage()).contains("native");
        });
    }

    @Test
    void frameworkStrategyWithSsrfProtectionLogsNothing() {
        new SysAdminIpAllowlistEnvironmentCheck(settingsService, "192.0.2.1", "framework", true).check();

        assertThat(appender.list).isEmpty();
    }

    @Test
    void configuredAllowlistWithoutSsrfProtectionIsReported() {
        IpAllowlistSettings stored = new IpAllowlistSettings();
        stored.setIpAllowlist(List.of("203.0.113.0/24"));
        when(settingsService.getIpAllowlistSettings()).thenReturn(stored);

        new SysAdminIpAllowlistEnvironmentCheck(settingsService, "", "framework", false).check();

        assertThat(appender.list).singleElement().satisfies(event -> assertThat(event.getLevel()).isEqualTo(Level.WARN));
    }

    @Test
    void provisionedAllowlistWithoutSsrfProtectionIsReported() {
        new SysAdminIpAllowlistEnvironmentCheck(settingsService, "192.0.2.1", "framework", false).check();

        assertThat(appender.list).singleElement().satisfies(event -> assertThat(event.getLevel()).isEqualTo(Level.WARN));
    }

    @Test
    void noAllowlistAndNoSsrfProtectionStaysQuiet() {
        new SysAdminIpAllowlistEnvironmentCheck(settingsService, "", "framework", false).check();

        assertThat(appender.list).isEmpty();
    }

}
