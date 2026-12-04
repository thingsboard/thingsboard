// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.migrator.service.tenant.exporting;

import com.datastax.oss.driver.api.core.cql.ColumnDefinition;
import com.datastax.oss.driver.api.core.cql.Row;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Service;
import org.thingsboard.migrator.MigrationService;
import org.thingsboard.migrator.Table;
import org.thingsboard.migrator.utils.CassandraService;
import org.thingsboard.migrator.utils.Storage;
import org.thingsboard.migrator.utils.TsKvWriter;
import org.thingsboard.migrator.utils.TsKvWriterFactory;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

@Service
@RequiredArgsConstructor
@ConditionalOnExpression("'${mode}' == 'TENANT_DATA_EXPORT' and ${export.cassandra.enabled} == true")
@Order(2)
public class CassandraTsKvExporter extends MigrationService {

    private final Storage storage;
    private final CassandraService cassandraService;
    private final TsKvWriterFactory writerFactory;

    @Value("${export.cassandra.ts.filter.start_ts:}")
    private Long startTs;
    @Value("${export.cassandra.ts.filter.end_ts:}")
    private Long endTs;
    @Value("${export.cassandra.ts.filter.partition_ts:}")
    private Long partitionFilter;
    @Value("${export.cassandra.ts.filter.partition_size_ms:2678400000}")
    private long partitionSizeMs;
    @Value("${spring.cassandra.request.page-size:10000}")
    private int pageSize;

    public static final String TS_KV_TABLE = "ts_kv_cf";
    public static final String TS_KV_PARTITIONS_TABLE = "ts_kv_partitions_cf";
    public static final String LATEST_KV = Table.LATEST_KV.getName();

    private final AtomicLong failedKeys = new AtomicLong();

    private TsKvWriter writer;

    private boolean isFilterByPartition() {
        return partitionFilter != null && partitionFilter > 0;
    }

    @PostConstruct
    private void validate() {
        if (pageSize <= 0) {
            throw new IllegalArgumentException("CASSANDRA_REQUEST_PAGE_SIZE must be positive, got " + pageSize);
        }
        if (!isFilterByPartition() && startTs != null && endTs != null && startTs > endTs) {
            throw new IllegalArgumentException("CASSANDRA_EXPORT_TS_FILTER_START_TS (" + startTs + ") is greater than CASSANDRA_EXPORT_TS_FILTER_END_TS (" + endTs + ")");
        }
    }

    @Override
    protected void start() throws Exception {
        if (isFilterByPartition()) {
            log.info("Cassandra TS filter by partition [{}] is ACTIVE and other filters are IGNORED (startTs, endTs, partitionSizeMs).", partitionFilter);
        } else if (startTs != null || endTs != null) {
            log.info("Cassandra TS export filter is active. startTs={}, endTs={}, partitionSizeMs={}", startTs, endTs, partitionSizeMs);
        }

        writer = writerFactory.create();

        log.info("Starting Cassandra TS export. Latest KV file info: {}", storage.getFileInfo(LATEST_KV));
        storage.readAndProcess(LATEST_KV, latestKvRow -> {
            executor.submit(() -> {
                try {
                    getTsHistoryAndSave(latestKvRow);
                } catch (Throwable e) {
                    failedKeys.incrementAndGet();
                    log.error("Failed to retrieve timeseries history for {}", latestKvRow, e);
                }
                reportProcessed(LATEST_KV, latestKvRow);
            });
        });
    }

    private void getTsHistoryAndSave(Map<String, Object> latestKvRow) throws IOException, InterruptedException {
        String entityType = (String) latestKvRow.get("table_name");
        UUID entityId = (UUID) latestKvRow.get("entity_id");
        String key = (String) latestKvRow.get("key_name");

        // Use injected timestamp bounds (epoch millis)
        final Long startTs = isFilterByPartition() ? null : this.startTs;
        final Long endTs = isFilterByPartition() ? null : this.endTs;

        List<Long> partitions;
        if (isFilterByPartition()) {
            partitions = List.of(this.partitionFilter);
        } else {
            // Build a partition-bounded query to minimize DB requests
            StringBuilder pQuery = new StringBuilder("SELECT partition FROM " + TS_KV_PARTITIONS_TABLE + " WHERE entity_type = ? AND entity_id = ? AND key = ?");
            List<Object> pArgs = new ArrayList<>();
            pArgs.add(entityType);
            pArgs.add(entityId);
            pArgs.add(key);
            if (startTs != null) {
                pQuery.append(" AND partition >= ?");
                pArgs.add(startTs - partitionSizeMs); // use a partition size window
            }
            if (endTs != null) {
                pQuery.append(" AND partition <= ?");
                pArgs.add(endTs);
            }
            partitions = cassandraService.query(pQuery.toString(), Long.class, pArgs.toArray());
        }
        for (Long partition : partitions) {
            // Safety check to skip out-of-range partitions
            // Effectively ignored when partitionFilter is active
            if (startTs != null && partition < (startTs - partitionSizeMs)) {
                continue;
            }
            if (endTs != null && partition > endTs) {
                continue;
            }

            exportPartition(entityType, entityId, key, partition, startTs, endTs);
        }
    }

    // Keyset pagination over the rows of a partition, ordered by the clustering column ts.
    // Each page is read within the CassandraService retries, so a failed page is read again without duplicates.
    private void exportPartition(String entityType, UUID entityId, String key, long partition, Long startTs, Long endTs) throws IOException, InterruptedException {
        Long cursor = null;
        while (true) {
            if (Thread.interrupted()) {
                throw new InterruptedException();
            }
            StringBuilder query = new StringBuilder("SELECT entity_type, entity_id, partition, key, ts, bool_v, str_v, long_v, dbl_v, json_v FROM " + TS_KV_TABLE + " WHERE entity_type = ? AND entity_id = ? AND key = ? AND partition = ?");
            List<Object> args = new ArrayList<>(Arrays.asList(entityType, entityId, key, partition));
            if (cursor != null) {
                query.append(" AND ts > ?");
                args.add(cursor);
            } else if (startTs != null) {
                query.append(" AND ts >= ?");
                args.add(startTs);
            }
            if (endTs != null) {
                query.append(" AND ts <= ?");
                args.add(endTs);
            }
            query.append(" ORDER BY ts LIMIT ?");
            args.add(pageSize);

            List<Map<String, Object>> rows = cassandraService.query(query.toString(), CassandraTsKvExporter::toMap, args.toArray());
            for (Map<String, Object> data : rows) {
                writer.write(data);
                reportProcessed(TS_KV_TABLE, data);
            }
            if (rows.size() < pageSize) {
                return;
            }
            cursor = (Long) rows.get(rows.size() - 1).get("ts");
        }
    }

    private static Map<String, Object> toMap(Row row, int rowNum) {
        Map<String, Object> data = new LinkedHashMap<>(); //preserve order of columns
        for (ColumnDefinition columnDefinition : row.getColumnDefinitions()) {
            String column = columnDefinition.getName().toString();
            Object value = row.getObject(columnDefinition.getName());
            if (column.endsWith("_v") && value == null) {
                continue;
            }
            data.put(column, value);
        }
        return data;
    }

    @Override
    protected void afterFinished() throws Exception {
        finishedProcessing(TS_KV_TABLE);
        finishedProcessing(LATEST_KV);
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

}
