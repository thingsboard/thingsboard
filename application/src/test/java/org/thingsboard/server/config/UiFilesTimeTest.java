// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.config;

import org.junit.jupiter.api.Test;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.JarURLConnection;
import java.net.URISyntaxException;
import java.net.URL;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Properties;
import java.util.jar.JarFile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The build gives the UI files the time of the commit that is built: see project.build.outputTimestamp in the root
 * pom.xml. These tests fail when it stops doing so. They need a build from a git repository and are skipped without one.
 */
public class UiFilesTimeTest {

    private static final String OUTPUT_TIMESTAMP = "project.build.outputTimestamp";
    private static final String UI_FILE = "public/assets/locale/locale.constant-en_US.json";

    @Test
    public void outputTimestampIsTheTimeOfTheCommit() throws IOException {
        // passed by Maven: see maven-surefire-plugin in the pom.xml of this module
        String outputTimestamp = System.getProperty(OUTPUT_TIMESTAMP);
        assumeTrue(outputTimestamp != null, OUTPUT_TIMESTAMP + " is not passed: not run by Maven");

        assertThat(outputTimestamp)
                .as("%s has to come from git: see the execution head-commit-time in the root pom.xml", OUTPUT_TIMESTAMP)
                .isEqualTo(commitTime().toString());
    }

    // the Web UI microservice serves these files unpacked, with the time of their jar entries
    @Test
    public void uiJarEntriesCarryTheTimeOfTheCommit() throws IOException, URISyntaxException {
        URL uiFile = getClass().getClassLoader().getResource(UI_FILE);
        assertThat(uiFile).as("%s on the classpath", UI_FILE).isNotNull();
        assumeTrue("jar".equals(uiFile.getProtocol()), "ui-ngx is on the classpath as a directory, not as a jar");
        File uiJar = new File(((JarURLConnection) uiFile.openConnection()).getJarFileURL().toURI());

        // a jar entry holds a local time without a zone, in steps of two seconds: Maven writes the time in UTC
        LocalDateTime utc = LocalDateTime.ofInstant(commitTime(), ZoneOffset.UTC);
        LocalDateTime expected = utc.minusSeconds(utc.getSecond() % 2);
        List<String> others;
        try (JarFile jar = new JarFile(uiJar)) {
            others = jar.stream()
                    .filter(entry -> !expected.equals(entry.getTimeLocal()))
                    .map(entry -> entry.getName() + " " + entry.getTimeLocal())
                    .limit(5)
                    .toList();
        }

        assertThat(others)
                .as("Entries of %s with another time than that of the commit (%s). If the jar is of another commit,"
                        + " build ui-ngx again; otherwise its files are no longer stamped with the time of the commit", uiJar, expected)
                .isEmpty();
    }

    // written by git-commit-id-maven-plugin in this module, in an execution of its own
    private Instant commitTime() throws IOException {
        Properties git = new Properties();
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("git.properties")) {
            assumeTrue(in != null, "no git.properties: not built from a git repository");
            git.load(in);
        }
        return OffsetDateTime.parse(git.getProperty("git.commit.time")).toInstant();
    }

}
