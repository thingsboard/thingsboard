// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.dao.sql.query;

import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.thingsboard.server.dao.exception.IncorrectParameterException;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;

import static org.thingsboard.server.dao.sql.query.DefaultEntityQueryRepository.HIERARCHICAL_SUB_CUSTOMERS_QUERY;

/**
 * Recursions over reference tables (such as the sub-customers subtree) as SQL fragments the entity and alarm queries
 * splice after {@code in }: embedded as they are in plain Postgres, pre-resolved on the coordinator under Citus, which
 * rejects a {@code WITH RECURSIVE} subquery inside a distributed query.
 */
final class ReferenceRecursions {

    private ReferenceRecursions() {
    }

    /**
     * Returns the SQL fragment used after {@code <column> in } to scope to the sub-customers subtree.
     * <p>
     * In plain Postgres mode this is the embedded {@link DefaultEntityQueryRepository#HIERARCHICAL_SUB_CUSTOMERS_QUERY}
     * recursive subquery, byte-for-byte unchanged. Under Citus the enclosing query is distributed, and Citus rejects a
     * {@code WITH RECURSIVE} subquery embedded in a distributed query. Since the recursion is entirely over the
     * {@code customer} reference table, we pre-resolve it standalone on the coordinator and splice a
     * {@code (select unnest(:resolvedIds))} subquery in its place. An empty result renders as {@code (null)}, matching
     * the "no rows" semantics of the recursive query returning nothing.
     * <p>
     * The caller binds {@code permissions_tenant_id} and {@code permissions_customer_id} on {@code ctx} first.
     */
    static String subCustomersInClause(SqlQueryContext ctx, NamedParameterJdbcTemplate jdbcTemplate, int maxResolvedEntities) {
        if (!ctx.isCitusEnabled()) {
            return HIERARCHICAL_SUB_CUSTOMERS_QUERY;
        }
        return resolve(ctx, jdbcTemplate, HIERARCHICAL_SUB_CUSTOMERS_QUERY, "resolved_sub_customers", maxResolvedEntities);
    }

    /**
     * Executes a recursive (or otherwise reference-table-only) id-producing query standalone on the coordinator
     * using the parameters already bound on {@code ctx}, binds the resulting ids as a single typed {@code uuid[]}
     * array parameter, and returns a {@code (select unnest(:param))} fragment that can be spliced in place of the
     * original subquery (every call site splices it after {@code in }). The query must select exactly one uuid column.
     * <p>
     * A single array bind (rather than a {@code (:param)} in-list) is required because pgjdbc expands an in-list to one
     * placeholder per element and is hard-capped at 32767 total binds — a large resolved set would overflow it — while
     * an array is a single placeholder regardless of size. {@code unnest} of a bound array is the same construct
     * the relation traversal relies on and stays legal inside the distributed (Citus) query.
     * <p>
     * When the recursion resolves to no ids we return the literal {@code (null)} rather than binding a zero-length
     * array: {@code in (null)} is valid and matches no rows — the same "no rows" semantics the original subquery would
     * have.
     * <p>
     * The resolution is memoized on {@code ctx} keyed by the recursive SQL text: one query build can request the
     * same recursion many times (the sub-customers subtree alone is spliced into permission checks, group-type
     * arms, etc.), and the result depends only on ctx params that are fixed for the whole build (rebinding a param
     * to a different value throws), so repeated calls reuse the fragment resolved by the first one.
     */
    static String resolve(SqlQueryContext ctx, NamedParameterJdbcTemplate jdbcTemplate, String recursiveSql, String paramPrefix,
                          int maxResolvedEntities) {
        String cached = ctx.getResolvedRecursions().get(recursiveSql);
        if (cached != null) {
            return cached;
        }
        // INVARIANT (Citus bind-before-build): unlike plain mode, which defers execution until the whole statement
        // runs, this fragment EXECUTES queries at SQL-construction time. Every ctx param that recursiveSql reads
        // (permissions_tenant_id, permissions_customer_id, and any relation-root params for the recursion) MUST
        // already be bound on ctx before this method is invoked, otherwise jdbcTemplate.queryForList throws here at
        // build time (missing named parameter) rather than at query execution. Callers must bind those params first.
        List<UUID> ids = jdbcTemplate.queryForList(recursiveSql, ctx, UUID.class);
        checkResolvedEntityCap(ids.size(), maxResolvedEntities);
        String fragment;
        if (ids.isEmpty()) {
            // Keep the "(null)" fragment for the empty case: it is drop-in valid after "in " (every call site appends
            // this fragment there), "in (null)" matches no rows, and it avoids binding a zero-length array. This is
            // byte-for-byte the same empty-case fragment as before.
            fragment = "(null)";
        } else {
            // Bind the pre-resolved ids as a SINGLE typed uuid[] parameter and splice a "(select unnest(:param))"
            // subquery rather than an "(:param)" in-list. pgjdbc expands an in-list bind to ONE placeholder per element
            // and is hard-capped at 32767 total bind parameters, so a large resolved set (e.g. a deep
            // DEVICE_SEARCH_QUERY subtree) would overflow that limit and fail outright; a single array bind is one
            // placeholder regardless of element count. The "(select unnest(:uuid[]))" form is drop-in valid after
            // "in " at every call site and is the same reference-table-safe construct the relation traversal binds —
            // Citus accepts unnest of a bound array where these fragments land, so distributed-query pushdown legality
            // is preserved.
            DataSource dataSource = jdbcTemplate.getJdbcTemplate().getDataSource();
            Connection connection = DataSourceUtils.getConnection(dataSource);
            String param;
            try {
                param = bindArray(ctx, connection, paramPrefix, "uuid", ids.toArray(new UUID[0]));
            } finally {
                DataSourceUtils.releaseConnection(connection, dataSource);
            }
            fragment = "(select unnest(" + param + "))";
        }
        ctx.getResolvedRecursions().put(recursiveSql, fragment);
        return fragment;
    }

    /**
     * Citus-only guard against a single relation/reference recursion materializing an unbounded set on the coordinator
     * heap. On breach the query fails fast, naming the {@code database.citus.relation_query.max_resolved_entities}
     * property and the offending count so an operator can raise the cap or narrow the query. Typed as
     * {@link IncorrectParameterException} so the REST layer maps the breach to a client error with the message intact
     * instead of an unclassified 500.
     */
    static void checkResolvedEntityCap(int resolvedCount, int maxResolvedEntities) {
        if (resolvedCount > maxResolvedEntities) {
            throw new IncorrectParameterException("Citus relation query resolved " + resolvedCount + " entities on the coordinator, "
                    + "exceeding the configured limit of " + maxResolvedEntities
                    + " (database.citus.relation_query.max_resolved_entities). Narrow the query or raise the limit.");
        }
    }

    /**
     * Creates a typed SQL array from {@code elements} on {@code connection}, binds it on {@code ctx} under a
     * freshly-minted parameter name, and returns the {@code :param} placeholder to splice into the {@code unnest(...)}
     * call.
     */
    static String bindArray(SqlQueryContext ctx, Connection connection, String paramPrefix, String pgType, Object[] elements) {
        String paramName = ctx.nextResolvedParamName(paramPrefix);
        try {
            ctx.addArrayParameter(paramName, connection.createArrayOf(pgType, elements));
        } catch (SQLException e) {
            throw new RuntimeException("Failed to bind " + pgType + "[] array parameter", e);
        }
        return ":" + paramName;
    }

}
