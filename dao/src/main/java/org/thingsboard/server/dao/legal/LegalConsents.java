// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.dao.legal;

import org.thingsboard.server.common.data.StringUtils;
import org.thingsboard.server.common.data.legal.LegalAcceptance;
import org.thingsboard.server.common.data.legal.LegalConsentChannel;
import org.thingsboard.server.common.data.legal.LegalConsentEntry;
import org.thingsboard.server.common.data.legal.ResolvedLegalDocument;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

public final class LegalConsents {

    static final int MAX_HISTORY = 3;
    static final int MAX_KEYS = 30;
    static final int MAX_SNAPSHOT_LENGTH = 200;

    private static final Pattern TAG_PATTERN = Pattern.compile("<[^>]*>");
    private static final Pattern UNSAFE_CHARS_PATTERN = Pattern.compile("[<>{}\\\\]");
    private static final Pattern WHITESPACE_PATTERN = Pattern.compile("[\\s\\p{Cntrl}]+");

    private LegalConsents() {
    }

    public static boolean isAccepted(Map<String, LegalConsentEntry> consent, ResolvedLegalDocument document) {
        return findAcceptance(consent, document) != null;
    }

    public static LegalAcceptance findAcceptance(Map<String, LegalConsentEntry> consent, ResolvedLegalDocument document) {
        LegalConsentEntry entry = consent.get(document.getKey());
        if (entry == null) {
            return null;
        }
        if (matches(entry.getCurrent(), document)) {
            return entry.getCurrent();
        }
        return entry.getHistory().stream().filter(acceptance -> matches(acceptance, document)).findFirst().orElse(null);
    }

    public static List<ResolvedLegalDocument> pending(Map<String, LegalConsentEntry> consent, List<ResolvedLegalDocument> required) {
        return required.stream().filter(document -> !isAccepted(consent, document)).toList();
    }

    public static void record(Map<String, LegalConsentEntry> consent, List<ResolvedLegalDocument> accepted, Set<String> activeKeys,
                              String appTitle, LegalConsentChannel channel, long ts) {
        String appTitleSnapshot = plainText(appTitle);
        for (ResolvedLegalDocument document : accepted) {
            LegalConsentEntry entry = consent.computeIfAbsent(document.getKey(), key -> new LegalConsentEntry());
            List<LegalAcceptance> history = entry.getHistory();
            if (entry.getCurrent() != null) {
                history.add(0, entry.getCurrent());
            }
            history.removeIf(acceptance -> matches(acceptance, document));
            while (history.size() > MAX_HISTORY) {
                history.remove(history.size() - 1);
            }
            entry.setCurrent(new LegalAcceptance(document.getSource(), document.getRevision(), document.getHash(), ts,
                    plainText(document.getTitle()), appTitleSnapshot, channel));
        }
        if (consent.size() > MAX_KEYS) {
            List<String> stale = consent.entrySet().stream()
                    .filter(e -> !activeKeys.contains(e.getKey()))
                    .sorted(Comparator.comparingLong(e -> acceptedTs(e.getValue())))
                    .map(Map.Entry::getKey)
                    .toList();
            for (int i = 0; i < stale.size() && consent.size() > MAX_KEYS; i++) {
                consent.remove(stale.get(i));
            }
        }
    }

    static String plainText(String value) {
        if (value == null) {
            return null;
        }
        // keeps the worst-case record within the user settings size limit: nothing that grows when JSON-escaped
        String text = TAG_PATTERN.matcher(value).replaceAll("");
        text = UNSAFE_CHARS_PATTERN.matcher(text).replaceAll("").replace('"', '\'');
        text = WHITESPACE_PATTERN.matcher(text).replaceAll(" ").trim();
        if (text.length() > MAX_SNAPSHOT_LENGTH) {
            text = text.substring(0, MAX_SNAPSHOT_LENGTH);
        }
        return StringUtils.isEmpty(text) ? null : text;
    }

    private static boolean matches(LegalAcceptance acceptance, ResolvedLegalDocument document) {
        return acceptance != null && acceptance.getRevision() == document.getRevision() && Objects.equals(acceptance.getSource(), document.getSource());
    }

    private static long acceptedTs(LegalConsentEntry entry) {
        return entry.getCurrent() != null ? entry.getCurrent().getAcceptedTs() : 0L;
    }

}
