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
import java.util.Properties;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Collectors;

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
        // first: a jar that is built without a git repository is not stamped, and the test is skipped
        Instant commitTime = commitTime();
        URL uiFile = getClass().getClassLoader().getResource(UI_FILE);
        assertThat(uiFile).as("%s on the classpath", UI_FILE).isNotNull();
        assumeTrue("jar".equals(uiFile.getProtocol()), "ui-ngx is on the classpath as a directory, not as a jar");
        File uiJar = new File(((JarURLConnection) uiFile.openConnection()).getJarFileURL().toURI());

        Set<LocalDateTime> times;
        try (JarFile jar = new JarFile(uiJar)) {
            times = jar.stream().map(JarEntry::getTimeLocal).collect(Collectors.toSet());
        }
        assertThat(times)
                .as("The entries of %s have to carry one time, that of the commit: its files are no longer stamped", uiJar)
                .hasSize(1);

        // a jar entry holds a local time without a zone, in steps of two seconds: Maven writes the time in UTC
        LocalDateTime utc = LocalDateTime.ofInstant(commitTime, ZoneOffset.UTC);
        LocalDateTime expected = utc.minusSeconds(utc.getSecond() % 2);
        LocalDateTime actual = times.iterator().next();
        // the jar comes from the local repository when only this module is built
        assumeTrue(expected.equals(actual), uiJar + " is of another commit: its entries carry " + actual
                + ", the commit is of " + expected + ". Build ui-ngx again to run this check");
    }

    // written by the execution get-the-git-infos in the pom.xml of this module
    private Instant commitTime() throws IOException {
        Properties git = new Properties();
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("git.properties")) {
            assumeTrue(in != null, "no git.properties: not built from a git repository");
            git.load(in);
        }
        String commitTime = git.getProperty("git.commit.time");
        assumeTrue(commitTime != null, "no commit in git.properties: not built from a git repository");
        return OffsetDateTime.parse(commitTime).toInstant();
    }

}
