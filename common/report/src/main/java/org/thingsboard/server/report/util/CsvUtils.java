// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
package org.thingsboard.server.report.util;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import lombok.SneakyThrows;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVRecord;
import org.apache.commons.csv.QuoteMode;
import org.apache.commons.io.input.CharSequenceReader;
import org.apache.commons.lang3.StringUtils;

import java.io.ByteArrayOutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class CsvUtils {

    private static final CSVFormat QUOTED_CELL = CSVFormat.DEFAULT.builder().setQuoteMode(QuoteMode.ALL).get();
    private static final String WHITESPACE_CHARS = "\t\n\u000B\f\r \u00A0\u1680\u2000\u2001\u2002\u2003\u2004\u2005\u2006" +
            "\u2007\u2008\u2009\u200A\u2028\u2029\u202F\u205F\u3000\uFEFF";
    private static final String WHITESPACE_CLASS = "[" + WHITESPACE_CHARS + "]";
    private static final String UNIT_PART = "[^=+\\-@*^&|!()'\"<>,;:{}\\[\\]]|(?:\\^-?|[-*])(?=[\\p{L}\\p{N}])";
    private static final String UNIT = "(?!" + WHITESPACE_CLASS + "|[0-9./%*^\\-])(?:/\\((?:" + UNIT_PART + ")++\\)|" + UNIT_PART + ")++";
    private static final String SIGNED_NUMBER = "[+-](?>[.,]?[0-9]+(?:[.,\\p{Zs}][0-9]+)*+\\.?(?:[eE][+-]?[0-9]+)?)";
    private static final Pattern SIGNED_NUMBER_WITH_UNIT = Pattern.compile(
            SIGNED_NUMBER + WHITESPACE_CLASS + "*(?:%" + WHITESPACE_CLASS + "*\\p{L}*|" + UNIT + ")?[)\\]}\"]*+");
    private static final Pattern CELL_PART = Pattern.compile("[^,;\t\r\n]+");
    private static final Pattern CALL_OR_OPERATOR = Pattern.compile("[(|!*^&]");
    private static final Pattern LETTER_OR_DIGIT = Pattern.compile("[\\p{L}\\p{N}]");

    public static List<List<String>> parseCsv(String content, Character delimiter) throws Exception {
        CSVFormat csvFormat = delimiter.equals(',') ? CSVFormat.DEFAULT : CSVFormat.DEFAULT.withDelimiter(delimiter);

        List<CSVRecord> records;
        try (CharSequenceReader reader = new CharSequenceReader(content)) {
            records = csvFormat.parse(reader).getRecords();
        }

        return records.stream()
                .map(record -> Stream.iterate(0, i -> i < record.size(), i -> i + 1)
                        .map(record::get)
                        .collect(Collectors.toList()))
                .collect(Collectors.toList());
    }

    @SneakyThrows
    public static byte[] generateCsv(List<List<String>> rows) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (OutputStreamWriter writer = new OutputStreamWriter(out, StandardCharsets.UTF_8)) {
            for (List<String> row : rows) {
                boolean firstCell = true;
                for (String value : row) {
                    String cell = value != null ? escapeFormulaLikeText(value) : null;
                    CSVFormat format = StringUtils.containsAny(cell, ';', '\t') ? QUOTED_CELL : CSVFormat.DEFAULT;
                    format.print(cell, writer, firstCell);
                    firstCell = false;
                }
                CSVFormat.DEFAULT.println(writer);
            }
        }
        return out.toByteArray();
    }

    private static String escapeFormulaLikeText(String value) {
        String text = CELL_PART.matcher(value).replaceAll(match -> {
            String part = match.group();
            boolean formulaLike = match.start() > 0 ? isFormulaLikeInnerPart(part) : isFormulaLikeText(part);
            return formulaLike ? "'$0" : "$0";
        });
        return isFormulaLikeText(text) ? "'" + text : text;
    }

    private static boolean isFormulaLikeInnerPart(String part) {
        return StringUtils.strip(part, WHITESPACE_CHARS).startsWith("=")
                || (CALL_OR_OPERATOR.matcher(part).find() && isFormulaLikeText(part));
    }

    private static boolean isFormulaLikeText(String value) {
        String text = StringUtils.strip(value, WHITESPACE_CHARS);
        if (text.startsWith("=")) {
            return text.length() > 1;
        }
        return (text.startsWith("+") || text.startsWith("-") || text.startsWith("@"))
                && LETTER_OR_DIGIT.matcher(text).find()
                && !SIGNED_NUMBER_WITH_UNIT.matcher(text).matches();
    }

}
