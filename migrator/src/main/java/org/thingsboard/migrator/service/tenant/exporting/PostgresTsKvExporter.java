// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.migrator.service.tenant.exporting;

import com.zaxxer.hikari.HikariDataSource;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.SingleColumnRowMapper;
import org.springframework.stereotype.Service;
import org.thingsboard.migrator.MigrationService;
import org.thingsboard.migrator.Table;
import org.thingsboard.migrator.utils.TsKvWriter;
import org.thingsboard.migrator.utils.TsKvWriterFactory;
import org.thingsboard.migrator.utils.TsPartitioning;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.thingsboard.migrator.service.tenant.exporting.CassandraTsKvExporter.LATEST_KV;
import static org.thingsboard.migrator.utils.TsKvFiles.NAME;

/**
 * Exports time-series history from PostgreSQL/TimescaleDB ts_kv in the CassandraTsKvExporter files format,
 * so that CassandraTsKvImporter can load it into a hybrid setup.
 * History is read for the keys in the exported ts_kv_latest.
 */
@Service
@RequiredArgsConstructor
@ConditionalOnExpression("'${mode}' == 'TENANT_DATA_EXPORT' and ${export.postgres_ts.enabled} == true")
@Order(2)
public class PostgresTsKvExporter extends MigrationService {

    private static final String[] VALUE_COLUMNS = {"bool_v", "str_v", "long_v", "dbl_v", "json_v"};
    private static final RowMapper<TsRow> TS_ROW_MAPPER = (rs, rowNum) -> {
        Object[] values = new Object[VALUE_COLUMNS.length];
        for (int i = 0; i < VALUE_COLUMNS.length; i++) {
            values[i] = rs.getObject(i + 2);
        }
        return new TsRow(rs.getLong(1), values);
    };
    private static final long MAX_RETRY_DELAY_MS = 30_000;

    private final JdbcTemplate jdbcTemplate;
    private final TsKvWriterFactory writerFactory;

    @Value("${export.postgres_ts.partitioning}")
    private String partitioningName;
    @Value("${export.postgres_ts.batch_size}")
    private int batchSize;
    @Value("${export.postgres_ts.max_retries:10}")
    private int maxRetries;
    @Value("${export.postgres_ts.filter.start_ts:}")
    private Long startTs;
    @Value("${export.postgres_ts.filter.end_ts:}")
    private Long endTs;
    @Value("${export.postgres.enabled}")
    private boolean postgresExportEnabled;
    @Value("${export.postgres.delay_between_queries}")
    private int delayBetweenQueries;
    @Value("${export.cassandra.enabled}")
    private boolean cassandraExportEnabled;
    @Value("${skipped_tables}")
    private Set<Table> skippedTables;

    private final AtomicLong failedKeys = new AtomicLong();
    private final Map<String, Optional<Integer>> keyIds = new ConcurrentHashMap<>();
    private final Set<String> missingKeys = ConcurrentHashMap.newKeySet();

    private TsPartitioning partitioning;
    private String firstPageQuery;
    private String nextPageQuery;
    private TsKvWriter writer;

    @PostConstruct
    private void validate() {
        if (cassandraExportEnabled) {
            throw new IllegalStateException("POSTGRES_TS_EXPORT_ENABLED requires CASSANDRA_EXPORT_ENABLED=false: both write the same " + NAME + " files");
        }
        partitioning = TsPartitioning.parse(partitioningName);
        if (batchSize <= 0) {
            throw new IllegalArgumentException("POSTGRES_TS_EXPORT_BATCH_SIZE must be positive, got " + batchSize);
        }
        if (maxRetries < 0) {
            throw new IllegalArgumentException("POSTGRES_TS_EXPORT_MAX_RETRIES must not be negative, got " + maxRetries);
        }
        if (startTs != null && endTs != null && startTs > endTs) {
            throw new IllegalArgumentException("POSTGRES_TS_EXPORT_FILTER_START_TS (" + startTs + ") is greater than POSTGRES_TS_EXPORT_FILTER_END_TS (" + endTs + ")");
        }
        if (postgresExportEnabled) {
            if (skippedTables.contains(Table.LATEST_KV)) {
                throw new IllegalStateException("Time-series keys are taken from the exported " + LATEST_KV + ", remove LATEST_KV from SKIPPED_TABLES");
            }
        } else if (!storage.exists(LATEST_KV)) {
            throw new IllegalStateException(LATEST_KV + ".gz not found in the working directory. Enable POSTGRES_EXPORT_ENABLED or put a previously exported " + LATEST_KV + ".gz there");
        }
        // Workers and the main thread (CallerRunsPolicy) query in parallel; waiting for a connection would time out
        if (jdbcTemplate.getDataSource() instanceof HikariDataSource dataSource && dataSource.getMaximumPoolSize() <= parallelismLevel) {
            throw new IllegalStateException("DATABASE_MAX_POOL_SIZE (" + dataSource.getMaximumPoolSize() +
                    ") must be greater than PARALLELISM_LEVEL (" + parallelismLevel + ")");
        }
        String query = "SELECT ts, bool_v, str_v, long_v, dbl_v, json_v FROM ts_kv WHERE entity_id = ? AND key = ? AND ts %s ?" +
                (endTs != null ? " AND ts <= ?" : "") + " ORDER BY ts LIMIT ?";
        firstPageQuery = query.formatted(">=");
        nextPageQuery = query.formatted(">");
    }

    @Override
    protected void start() throws Exception {
        log.info("Starting PostgreSQL ts_kv export. Partitioning: {}, startTs: {}, endTs: {}. Latest KV {}",
                partitioning, startTs, endTs, storage.getFileInfo(LATEST_KV));
        reportTotal(LATEST_KV, storage.count(LATEST_KV));

        writer = writerFactory.create();

        storage.readAndProcess(LATEST_KV, latestKvRow -> executor.submit(() -> {
            try {
                exportHistory(TsKey.of(latestKvRow));
            } catch (Throwable e) {
                failedKeys.incrementAndGet();
                log.error("Failed to export time-series history for {} {}, key '{}'",
                        latestKvRow.get("table_name"), latestKvRow.get("entity_id"), latestKvRow.get("key_name"), e);
            }
            reportProcessed(LATEST_KV, latestKvRow);
        }));
    }

    private void exportHistory(TsKey tsKey) throws InterruptedException, IOException {
        Optional<Integer> keyId = keyId(tsKey.keyName());
        if (keyId.isEmpty()) {
            if (missingKeys.add(tsKey.keyName())) {
                log.warn("Key '{}' is not in key_dictionary, its time-series history is not exported", tsKey.keyName());
            }
            return;
        }
        // Keyset pagination: ts is unique per (entity_id, key)
        String query = firstPageQuery;
        long cursor = startTs != null ? startTs : Long.MIN_VALUE;
        long partitionTs = Long.MIN_VALUE;
        long nextPartitionTs = Long.MIN_VALUE;
        while (true) {
            if (Thread.interrupted()) {
                throw new InterruptedException();
            }
            List<Object> args = new ArrayList<>(List.of(tsKey.entityId(), keyId.get(), cursor));
            if (endTs != null) {
                args.add(endTs);
            }
            args.add(batchSize);
            List<TsRow> rows = queryWithRetries(query, TS_ROW_MAPPER, args.toArray());

            for (TsRow row : rows) {
                if (row.ts() < partitionTs || row.ts() >= nextPartitionTs) {
                    partitionTs = partitioning.toPartitionTs(row.ts());
                    nextPartitionTs = partitioning.nextPartitionTs(partitionTs);
                }
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("entity_type", tsKey.entityType());
                data.put("entity_id", tsKey.entityId());
                data.put("partition", partitionTs);
                data.put("key", tsKey.keyName());
                data.put("ts", row.ts());
                for (int i = 0; i < VALUE_COLUMNS.length; i++) {
                    if (row.values()[i] != null) {
                        data.put(VALUE_COLUMNS[i], row.values()[i]);
                    }
                }
                writer.write(data);
                reportProcessed(NAME, data);
            }

            if (delayBetweenQueries > 0) {
                TimeUnit.MILLISECONDS.sleep(delayBetweenQueries);
            }
            if (rows.size() < batchSize) {
                return;
            }
            query = nextPageQuery;
            cursor = rows.get(rows.size() - 1).ts();
        }
    }

    // Resolved by name: ts_kv_latest.gz may come from an earlier export, with other ids
    private Optional<Integer> keyId(String keyName) throws InterruptedException {
        Optional<Integer> keyId = keyIds.get(keyName);
        if (keyId == null) {
            keyId = queryWithRetries("SELECT key_id FROM key_dictionary WHERE key = ?", SingleColumnRowMapper.newInstance(Integer.class), keyName)
                    .stream().findFirst();
            keyIds.put(keyName, keyId);
        }
        return keyId;
    }

    // A failed query is repeated with the same cursor, so a retry doesn't duplicate rows
    private <T> List<T> queryWithRetries(String sql, RowMapper<T> rowMapper, Object... args) throws InterruptedException {
        for (int attempt = 1; ; attempt++) {
            try {
                return jdbcTemplate.query(sql, rowMapper, args);
            } catch (TransientDataAccessException | DataAccessResourceFailureException | RecoverableDataAccessException e) {
                if (attempt > maxRetries) {
                    throw e;
                }
                long delay = Math.min(MAX_RETRY_DELAY_MS, 1000L << Math.min(attempt - 1, 15));
                log.warn("Query failed, retry {}/{} in {} ms: {}", attempt, maxRetries, delay, e.getMessage());
                TimeUnit.MILLISECONDS.sleep(delay);
            }
        }
    }

    @Override
    protected void afterFinished() throws Exception {
        finishedProcessing(NAME);
        finishedProcessing(LATEST_KV);
        if (!missingKeys.isEmpty()) {
            log.warn("Time-series history of {} keys not found in key_dictionary is not exported: {}", missingKeys.size(),
                    StringUtils.abbreviate(missingKeys.toString(), 1000));
        }
        if (failedKeys.get() > 0) {
            writer.abort();
            throw new IllegalStateException(failedKeys.get() + " time-series keys failed to export, see errors above. The export is incomplete");
        }
        writer.finish();
    }

    @Override
    protected void afterFailed() throws Exception {
        if (writer != null) {
            writer.abort();
        }
    }

    private record TsKey(String entityType, UUID entityId, String keyName) {

        static TsKey of(Map<String, Object> latestKvRow) {
            return new TsKey((String) latestKvRow.get("table_name"), (UUID) latestKvRow.get("entity_id"), (String) latestKvRow.get("key_name"));
        }

    }

    private record TsRow(long ts, Object[] values) {}

}
