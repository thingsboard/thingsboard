// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.dao.secret;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.stereotype.Repository;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.secret.PlainTextCredentialFinding;
import org.thingsboard.server.common.data.secret.PlainTextCredentialPlace;

import javax.sql.DataSource;
import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Calls plain_cred_find() from schema-functions.sql over raw JDBC, so the query gets its own timeout
 * and runs outside of any transaction.
 */
@Slf4j
@Repository
@RequiredArgsConstructor
public class JdbcPlainTextCredentialsDao implements PlainTextCredentialsDao {

    private static final String QUERY = "SELECT place, entity_id, entity_name, rule_node_id, rule_node_name, path, edge_template FROM plain_cred_find(?, ?)";
    private static final String QUERY_CANCELED_STATE = "57014";

    private final DataSource dataSource;

    @Override
    public List<PlainTextCredentialFinding> findPlainTextCredentials(TenantId tenantId, String[] integrationSecretPaths, long timeoutMs) {
        try (Connection connection = dataSource.getConnection()) {
            boolean autoCommit = connection.getAutoCommit();
            connection.setAutoCommit(true);
            try (PreparedStatement statement = connection.prepareStatement(QUERY)) {
                if (timeoutMs > 0) {
                    statement.setQueryTimeout((int) Math.max(1, TimeUnit.MILLISECONDS.toSeconds(timeoutMs)));
                }
                Array paths = connection.createArrayOf("text", integrationSecretPaths != null ? integrationSecretPaths : new String[0]);
                statement.setObject(1, tenantId.getId());
                statement.setArray(2, paths);
                List<PlainTextCredentialFinding> findings = new ArrayList<>();
                try (ResultSet rs = statement.executeQuery()) {
                    while (rs.next()) {
                        findings.add(PlainTextCredentialFinding.builder()
                                .place(PlainTextCredentialPlace.valueOf(rs.getString(1)))
                                .entityId(rs.getObject(2, UUID.class))
                                .entityName(rs.getString(3))
                                .ruleNodeId(rs.getObject(4, UUID.class))
                                .ruleNodeName(rs.getString(5))
                                .path(rs.getString(6))
                                .edgeTemplate(rs.getBoolean(7))
                                .build());
                    }
                }
                return findings;
            } finally {
                connection.setAutoCommit(autoCommit);
            }
        } catch (SQLException e) {
            // the message of a failed query never includes row data: the functions return locations only
            if (QUERY_CANCELED_STATE.equals(e.getSQLState())) {
                throw new QueryTimeoutException("Plain-text credentials check timed out for tenant " + tenantId, e);
            }
            throw new DataAccessResourceFailureException("Plain-text credentials check failed for tenant " + tenantId + ": " + e.getMessage(), e);
        }
    }

}
