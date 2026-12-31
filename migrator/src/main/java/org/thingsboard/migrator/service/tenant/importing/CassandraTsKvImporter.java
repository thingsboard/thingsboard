// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.migrator.service.tenant.importing;

import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Service;
import org.thingsboard.migrator.MigrationService;
import org.thingsboard.migrator.utils.CassandraService;
import org.thingsboard.migrator.utils.Storage;
import org.thingsboard.migrator.utils.TsKvFiles;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static java.lang.String.format;
import static org.thingsboard.migrator.service.tenant.exporting.CassandraTsKvExporter.TS_KV_PARTITIONS_TABLE;
import static org.thingsboard.migrator.service.tenant.exporting.CassandraTsKvExporter.TS_KV_TABLE;

@Service
@RequiredArgsConstructor
@ConditionalOnExpression("'${mode}' == 'TENANT_DATA_IMPORT' and ${import.cassandra.enabled} == true")
@Order(2)
public class CassandraTsKvImporter extends MigrationService {

    private final Storage storage;
    private final CassandraService cassandraService;

    private final Map<PartitionKey, Set<Long>> partitions = new WeakHashMap<>();

    // Position of a row counts rows across all files, like skip_lines
    private long nextPosition;
    private final AtomicLong failedInserts = new AtomicLong();
    // Once the executor is done, every row before this position is imported
    private final AtomicLong firstFailedPosition = new AtomicLong(Long.MAX_VALUE);

    @Value("${import.cassandra.ttl_days:730}")
    private int tsKvTtlDays;

    @Value("${import.cassandra.skip_lines:0}")
    private long tsKvSkipLines;

    @Override
    protected void start() throws Exception {
        log.info("Starting CassandraTsKvImporter...");
        List<TsKvFiles.Part> parts = TsKvFiles.listForImport(storage);
        if (parts.stream().allMatch(part -> part.rows() != null)) {
            long totalRows = parts.stream().mapToLong(TsKvFiles.Part::rows).sum();
            log.info("Importing {} time-series files with {} rows in total", parts.size(), totalRows);
            reportTotal(TS_KV_TABLE, totalRows);
        }
        if (tsKvSkipLines > 0) {
            log.info("Skipping first {} lines. Initial processed counter will start from {}...", tsKvSkipLines, tsKvSkipLines);
            reportProcessed(TS_KV_TABLE, tsKvSkipLines, null);
        }
        // skip_lines counts across all files in order, like the processed counter
        long toSkip = tsKvSkipLines;
        nextPosition = tsKvSkipLines;
        for (TsKvFiles.Part part : parts) {
            if (failedInserts.get() > 0) {
                break;
            }
            if (part.rows() != null && toSkip >= part.rows()) {
                log.info("Skipping file {} ({} rows)", part.name(), part.rows());
                toSkip -= part.rows();
                continue;
            }
            log.info("Importing {}", storage.getFileInfo(part.name()));
            try {
                storage.readAndProcess(part.name(), toSkip, row -> {
                    // after a failure the rest is imported on resume
                    if (failedInserts.get() > 0) {
                        throw new ImportStoppedException();
                    }
                    long position = nextPosition++;
                    try {
                        saveTsKv(row, position);
                    } catch (Throwable e) {
                        onFailure(position, row, e);
                    }
                });
            } catch (ImportStoppedException e) {
                break;
            } catch (Exception e) {
                // e.g. a truncated file; rows already submitted still complete
                onFailure(nextPosition, "file " + part.name(), e);
                break;
            }
            toSkip = 0;
        }
    }

    private void saveTsKv(Map<String, Object> row, long position) {
        String entityType = (String) row.get("entity_type");
        UUID entityId = (UUID) row.get("entity_id");
        String key = (String) row.get("key");
        PartitionKey partitionKey = PartitionKey.of(entityType, entityId, key);
        Long partition = ((Number) row.get("partition")).longValue();
        row.put("partition", partition);
        long ttl = TimeUnit.DAYS.toSeconds(tsKvTtlDays);
        boolean newPartition = partitions.computeIfAbsent(partitionKey, k -> new HashSet<>()).add(partition);
        if (newPartition) {
            String query = "INSERT INTO " + TS_KV_PARTITIONS_TABLE + " (entity_type, entity_id, key, partition) VALUES (?, ?, ?, ?)";
            if (ttl > 0) {
                query += " USING TTL " + ttl;
            }
            String finalQuery = query;
            submit(position, row, () -> {
                cassandraService.execute(finalQuery, entityType, entityId, key, partition);
            });
        }

        Object longV = row.get("long_v");
        if (longV != null && !(longV instanceof Long)) {
            row.put("long_v", ((Number) longV).longValue());
        }
        Object dblV = row.get("dbl_v");
        if (dblV instanceof String string) {
            // NaN and Infinity are exported as strings
            row.put("dbl_v", Double.parseDouble(string));
        } else if (dblV != null && !(dblV instanceof Double)) {
            row.put("dbl_v", ((Number) dblV).doubleValue());
        }
        Number ts = (Number) row.get("ts");
        ts = ts.longValue();
        row.put("ts", ts);

        String columnsStmt = String.join(", ", row.keySet());
        String valuesStmt = StringUtils.removeEnd("?,".repeat(row.size()), ",");
        String query = format("INSERT INTO " + TS_KV_TABLE + " (%s) VALUES (%s)", columnsStmt, valuesStmt);
        if (ttl > 0) {
            query += " USING TTL " + ttl;
        }
        String finalQuery = query;
        submit(position, row, () -> {
            cassandraService.execute(finalQuery, row.values().toArray());
            reportProcessed(TS_KV_TABLE, row);
        });
    }

    private void submit(long position, Map<String, Object> row, Runnable insert) {
        executor.submit(() -> {
            // rows after a failed one are imported on resume
            if (position > firstFailedPosition.get()) {
                return;
            }
            try {
                insert.run();
            } catch (Throwable e) {
                onFailure(position, row, e);
            }
        });
    }

    private void onFailure(long position, Object row, Throwable e) {
        failedInserts.incrementAndGet();
        firstFailedPosition.accumulateAndGet(position, Math::min);
        log.error("Failed to import time-series row at position {}: {}", position, row, e);
    }

    @Override
    protected void afterFinished() throws Exception {
        finishedProcessing(TS_KV_TABLE);
        if (failedInserts.get() > 0) {
            long resumePosition = firstFailedPosition.get();
            throw new IllegalStateException(failedInserts.get() + " time-series inserts failed, see errors above. " +
                    "All rows before position " + resumePosition + " are imported: fix the cause and resume with CASSANDRA_IMPORT_TS_KV_SKIP_LINES=" + resumePosition);
        }
    }

    // Stops reading the file
    private static class ImportStoppedException extends RuntimeException {
        ImportStoppedException() {
            super(null, null, false, false);
        }
    }

    @Data(staticConstructor = "of")
    private static class PartitionKey {
        private final String entityType;
        private final UUID entityId;
        private final String key;
    }

}
