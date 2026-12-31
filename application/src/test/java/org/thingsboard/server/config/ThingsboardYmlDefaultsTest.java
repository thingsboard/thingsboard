// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

class ThingsboardYmlDefaultsTest {

    @Test
    void tomcatMaxParameterCountDefaultsTo10000() throws IOException {
        assertThat(loadDefaults().getProperty("server.tomcat.max-parameter-count", Integer.class)).isEqualTo(10000);
    }

    @Test
    void auditLogSinkDateFormatDefaultUsesCalendarYear() throws IOException {
        String dateFormat = loadDefaults().getProperty("audit-log.sink.date_format");
        // Year-end days that a week-based year ("YYYY") moves into the neighbouring year
        assertThat(List.of(
                LocalDate.of(2026, 12, 28).format(DateTimeFormatter.ofPattern(dateFormat, Locale.US)),
                LocalDate.of(2027, 1, 1).format(DateTimeFormatter.ofPattern(dateFormat, Locale.GERMANY))
        )).containsExactly("2026.12.28", "2027.01.01");
    }

    private static StandardEnvironment loadDefaults() throws IOException {
        List<PropertySource<?>> sources = new YamlPropertySourceLoader().load("thingsboard", new ClassPathResource("thingsboard.yml"));
        StandardEnvironment environment = new StandardEnvironment();
        sources.forEach(environment.getPropertySources()::addLast);
        return environment;
    }

}
