// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.report.util;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

public class CsvUtilsTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "=1+1", " =1+1", "+1+1", "-1+1",
            "-5 *A1", "-5 (A1)", "-5 SUM(A1)",
            "-5+1", "-5*A1", "-5/A1", "-5%/A1",
            "-5.*A1", "-5.-1", "-5./A1",
            "- item", "-abc", "@john",
            "=>", "=)", "==", "===",
            "-1 234*A1", "-1\u00a0234*A1", "+1 2+3",
            "+380 (44) 123-45-67", "+38-044-123", "-2026-01-02"
    })
    void testFormulaLikeTextGetsApostrophe(String value) {
        assertThat(generateCsv(List.of("a", value))).isEqualTo("a,'" + value + "\r\n");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "-5", "+5", "-5.2", "-1e5", "-.5", "-5.", "+380501234567",
            "-5 °C", "-5°C", "-5. °C", "-3 m/s", "-10%", "-10% RH", "-7 µg/m³",
            "-5 W/(m·K)", "-5 kg/(m·s)", "-5 fl-oz", "-5 m^3", "-5 s^-1",
            "-1 234 kWh", "-1\u00a0234\u00a0kWh", "+380 44 123 45 67",
            "-", "--", "---", "->", "@)", "=",
            "a=1", "x</td><td>y", "", "text"
    })
    void testOtherTextIsUnchanged(String value) {
        assertThat(generateCsv(List.of("a", value))).isEqualTo("a," + value + "\r\n");
    }

    @Test
    void testValuesWithSemicolonOrTabAreQuoted() {
        assertThat(generateCsv(List.of("a;b", "a\tb", "a;\"b\"", "c"))).isEqualTo("\"a;b\",\"a\tb\",\"a;\"\"b\"\"\",c\r\n");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '"', textBlock = """
            b;=1+1;c              | b;'=1+1;c
            x\\n=1+1;c            | x\\n'=1+1;c
            x\\r\\n@SUM(A1)\\r\\ny   | x\\r\\n'@SUM(A1)\\r\\ny
            a\\t=1+1              | a\\t'=1+1
            b,-5*A1               | b,'-5*A1
            b; =1+1               | b;' =1+1
            b;+A1&C1              | b;'+A1&C1
            b;-A1^2               | b;'-A1^2
            b;@a!A1               | b;'@a!A1
            "b;-a|b"              | "b;'-a|b"
            b;=                   | b;'=
            =1;=2                 | '=1;'=2
            =\\n1+1               | '=\\n1+1
            """)
    void testFormulaLikePartGetsApostrophe(String value, String expected) {
        assertThat(generateCsv(List.of("a", unescape(value)))).isEqualTo("a,\"" + unescape(expected) + "\"\r\n");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "b;c", "b;-5;+5", "Low; -5 °C", "a;-;--", "a\n-5",
            "[1,-5]", "[[50.1,-30.5],[50.2,-30.6]]", "(50.1, -30.5)", "{a;-5 °C}", "b;'=1+1",
            "Hello, @john", "Notes:\n- first item\n- second item", "UTC, +02:00", "b;+1+1;c"
    })
    void testOtherPartsAreUnchanged(String value) {
        assertThat(generateCsv(List.of("a", value))).isEqualTo("a,\"" + value + "\"\r\n");
    }

    @Test
    void testNumbersInJsonStringsAreUnchanged() {
        assertThat(generateCsv(List.of("a", "{\"pos\":\"50.1,-30.5\"}", "[\"Kyiv, -5 °C\",\"-5\"]")))
                .isEqualTo("a,\"{\"\"pos\"\":\"\"50.1,-30.5\"\"}\",\"[\"\"Kyiv, -5 °C\"\",\"\"-5\"\"]\"\r\n");
    }

    @Test
    void testMentionInJsonStringIsUnchanged() {
        assertThat(generateCsv(List.of("a", "{\"msg\":\"Hello, @john\"}"))).isEqualTo("a,\"{\"\"msg\"\":\"\"Hello, @john\"\"}\"\r\n");
    }

    @Test
    void testFormulaLikeTextIsQuotedAfterApostrophe() {
        assertThat(generateCsv(List.of("@SUM(1,1)", "\t=1+1", "=1;2", "=\"a\"", "=1\n+1", "\n- item")))
                .isEqualTo("\"'@SUM(1,1)\",\"\t'=1+1\",\"'=1;2\",\"'=\"\"a\"\"\",\"'=1\n+1\",\"'\n- item\"\r\n");
    }

    @Test
    void testOtherCellsKeepTheirQuoting() {
        assertThat(generateCsv(Arrays.asList("-5,2", "-1 234,5", "a\"b", "a\nb", "", null, "a b", "a ")))
                .isEqualTo("\"-5,2\",\"-1 234,5\",\"a\"\"b\",\"a\nb\",,,a b,\"a \"\r\n");
        assertThat(generateCsv(List.of("", "a"))).isEqualTo("\"\",a\r\n");
    }

    @Test
    @Timeout(10)
    void testLongValues() {
        String longUnit = "-5 " + "a".repeat(200_000);
        String longUnitInBrackets = "-5 m/(" + "a".repeat(200_000) + ")";
        String longNumber = "-1" + " 1".repeat(100_000);
        String longFormula = longUnit + "=1";
        String longBrackets = "-5" + ")".repeat(200_000) + "=1";
        String longParts = "a" + ";b".repeat(100_000);
        String longFormulaWithSpaces = "-5%" + " ".repeat(200_000) + "=1";

        assertThat(generateCsv(List.of(longUnit, longUnitInBrackets, longNumber, longFormula, longFormulaWithSpaces, longBrackets, longParts)))
                .isEqualTo(longUnit + "," + longUnitInBrackets + "," + longNumber + ",'" + longFormula + ",'" + longFormulaWithSpaces +
                        ",'" + longBrackets + ",\"" + longParts + "\"\r\n");
    }

    private static String unescape(String value) {
        return value.replace("\\n", "\n").replace("\\r", "\r").replace("\\t", "\t");
    }

    private static String generateCsv(List<String> row) {
        return new String(CsvUtils.generateCsv(List.of(row)), StandardCharsets.UTF_8);
    }

}
