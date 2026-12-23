--
-- SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
-- SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
-- SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
--

CREATE OR REPLACE FUNCTION create_or_update_active_alarm(
                                        t_id uuid, c_id uuid, a_id uuid, a_created_ts bigint,
                                        a_o_id uuid, a_o_type integer, a_type varchar,
                                        a_severity varchar, a_start_ts bigint, a_end_ts bigint,
                                        a_details varchar,
                                        a_propagate boolean, a_propagate_to_owner boolean, a_propagate_to_owner_hierarchy boolean,
                                        a_propagate_to_tenant boolean, a_propagation_types varchar,
                                        a_creation_enabled boolean)
    RETURNS varchar
    LANGUAGE plpgsql
AS
$$
DECLARE
null_id constant uuid = '13814000-1dd2-11b2-8080-808080808080'::uuid;
    existing  alarm;
    result    alarm_info;
    row_count integer;
BEGIN
SELECT * INTO existing FROM alarm a WHERE a.originator_id = a_o_id AND a.type = a_type AND a.cleared = false ORDER BY a.start_ts DESC FOR UPDATE;
IF existing.id IS NULL THEN
        IF a_creation_enabled = FALSE THEN
            RETURN json_build_object('success', false)::text;
END IF;
        IF c_id = null_id THEN
            c_id = NULL;
end if;
INSERT INTO alarm
(tenant_id, customer_id, id, created_time,
 originator_id, originator_type, type,
 severity, start_ts, end_ts,
 additional_info,
 propagate, propagate_to_owner, propagate_to_owner_hierarchy, propagate_to_tenant, propagate_relation_types,
 acknowledged, ack_ts,
 cleared, clear_ts,
 assignee_id, assign_ts)
VALUES
    (t_id, c_id, a_id, a_created_ts,
     a_o_id, a_o_type, a_type,
     a_severity, a_start_ts, a_end_ts,
     a_details,
     a_propagate, a_propagate_to_owner, a_propagate_to_owner_hierarchy, a_propagate_to_tenant, a_propagation_types,
     false, 0, false, 0, NULL, 0);
SELECT * INTO result FROM alarm_info a WHERE a.id = a_id AND a.tenant_id = t_id AND a.originator_id = a_o_id;
RETURN json_build_object('success', true, 'created', true, 'modified', true, 'alarm', row_to_json(result))::text;
ELSE
UPDATE alarm a
SET severity                 = a_severity,
    start_ts                 = a_start_ts,
    end_ts                   = a_end_ts,
    additional_info          = a_details,
    propagate                = a_propagate,
    propagate_to_owner       = a_propagate_to_owner,
    propagate_to_owner_hierarchy       = a_propagate_to_owner_hierarchy,
    propagate_to_tenant      = a_propagate_to_tenant,
    propagate_relation_types = a_propagation_types
WHERE a.id = existing.id
  AND a.tenant_id = t_id
  AND a.originator_id = a_o_id
  AND (severity != a_severity OR start_ts != a_start_ts OR end_ts != a_end_ts OR additional_info != a_details
            OR propagate != a_propagate OR propagate_to_owner != a_propagate_to_owner OR propagate_to_owner_hierarchy != a_propagate_to_owner_hierarchy
            OR propagate_to_tenant != a_propagate_to_tenant OR propagate_relation_types != a_propagation_types);
GET DIAGNOSTICS row_count = ROW_COUNT;
SELECT * INTO result FROM alarm_info a WHERE a.id = existing.id AND a.tenant_id = t_id AND a.originator_id = a_o_id;
IF row_count > 0 THEN
            RETURN json_build_object('success', true, 'modified', true, 'alarm', row_to_json(result), 'old', row_to_json(existing))::text;
ELSE
            RETURN json_build_object('success', true, 'modified', false, 'alarm', row_to_json(result))::text;
END IF;
END IF;
END
$$;

-- The five alarm-mutation functions below (update/acknowledge/clear/assign/unassign) changed arity in 4.3.1.4:
-- they now take the alarm's originator id (a_o_id, right after t_id) so every row access is addressed by the
-- routing key. Each function exists at TWO arities: the current implementation, and the pre-4.3.1.4 arity kept
-- as a compatibility wrapper (it resolves the originator by alarm id and delegates) so that nodes still running
-- the previous release keep serving while a rolling upgrade replays this file. TRANSITIONAL: drop the old-arity
-- wrappers in the next release. With two arities of one name coexisting, a bare-name DROP FUNCTION errors out
-- ("function name is not unique"), so every superseded definition is dropped by its exact signature.

DROP FUNCTION IF EXISTS update_alarm(uuid, uuid, varchar, bigint, bigint, varchar, boolean, boolean, boolean, boolean, varchar);
DROP FUNCTION IF EXISTS update_alarm(uuid, uuid, uuid, varchar, bigint, bigint, varchar, boolean, boolean, boolean, boolean, varchar);
CREATE OR REPLACE FUNCTION update_alarm(t_id uuid, a_o_id uuid, a_id uuid, a_severity varchar, a_start_ts bigint, a_end_ts bigint,
                                        a_details varchar,
                                        a_propagate boolean, a_propagate_to_owner boolean, a_propagate_to_owner_hierarchy boolean,
                                        a_propagate_to_tenant boolean, a_propagation_types varchar)
    RETURNS varchar
    LANGUAGE plpgsql
AS
$$
DECLARE
existing  alarm;
    result    alarm_info;
    row_count integer;
BEGIN
SELECT * INTO existing FROM alarm a WHERE a.id = a_id AND a.tenant_id = t_id AND a.originator_id = a_o_id FOR UPDATE;
IF existing IS NULL THEN
        RETURN json_build_object('success', false)::text;
END IF;
UPDATE alarm a
SET severity                 = a_severity,
    start_ts                 = a_start_ts,
    end_ts                   = a_end_ts,
    additional_info          = a_details,
    propagate                = a_propagate,
    propagate_to_owner       = a_propagate_to_owner,
    propagate_to_owner_hierarchy = a_propagate_to_owner_hierarchy,
    propagate_to_tenant      = a_propagate_to_tenant,
    propagate_relation_types = a_propagation_types
WHERE a.id = a_id
  AND a.tenant_id = t_id
  AND a.originator_id = a_o_id
  AND (severity != a_severity OR start_ts != a_start_ts OR end_ts != a_end_ts OR additional_info != a_details
        OR propagate != a_propagate OR propagate_to_owner != a_propagate_to_owner OR propagate_to_owner_hierarchy != a_propagate_to_owner_hierarchy
        OR propagate_to_tenant != a_propagate_to_tenant OR propagate_relation_types != a_propagation_types);
GET DIAGNOSTICS row_count = ROW_COUNT;
SELECT * INTO result FROM alarm_info a WHERE a.id = a_id AND a.tenant_id = t_id AND a.originator_id = a_o_id;
IF row_count > 0 THEN
        RETURN json_build_object('success', true, 'modified', row_count > 0, 'alarm', row_to_json(result), 'old', row_to_json(existing))::text;
ELSE
        RETURN json_build_object('success', true, 'modified', row_count > 0, 'alarm', row_to_json(result))::text;
END IF;
END
$$;

-- Pre-4.3.1.4 compatibility wrapper (see the note above update_alarm): resolves the originator and delegates.
CREATE OR REPLACE FUNCTION update_alarm(t_id uuid, a_id uuid, a_severity varchar, a_start_ts bigint, a_end_ts bigint,
                                        a_details varchar,
                                        a_propagate boolean, a_propagate_to_owner boolean, a_propagate_to_owner_hierarchy boolean,
                                        a_propagate_to_tenant boolean, a_propagation_types varchar)
    RETURNS varchar
    LANGUAGE plpgsql
AS
$$
DECLARE
a_o_id uuid;
BEGIN
SELECT originator_id INTO a_o_id FROM alarm a WHERE a.id = a_id AND a.tenant_id = t_id;
IF a_o_id IS NULL THEN
        RETURN json_build_object('success', false)::text;
END IF;
RETURN update_alarm(t_id, a_o_id, a_id, a_severity, a_start_ts, a_end_ts, a_details, a_propagate, a_propagate_to_owner,
                    a_propagate_to_owner_hierarchy, a_propagate_to_tenant, a_propagation_types);
END
$$;

DROP FUNCTION IF EXISTS acknowledge_alarm(uuid, uuid, bigint);
DROP FUNCTION IF EXISTS acknowledge_alarm(uuid, uuid, uuid, bigint);
CREATE OR REPLACE FUNCTION acknowledge_alarm(t_id uuid, a_o_id uuid, a_id uuid, a_ts bigint)
    RETURNS varchar
    LANGUAGE plpgsql
AS
$$
DECLARE
existing alarm;
    result   alarm_info;
    modified boolean = FALSE;
BEGIN
SELECT * INTO existing FROM alarm a WHERE a.id = a_id AND a.tenant_id = t_id AND a.originator_id = a_o_id FOR UPDATE;
IF existing IS NULL THEN
        RETURN json_build_object('success', false)::text;
END IF;

    IF NOT (existing.acknowledged) THEN
        modified = TRUE;
UPDATE alarm a SET acknowledged = true, ack_ts = a_ts WHERE a.id = a_id AND a.tenant_id = t_id AND a.originator_id = a_o_id;
END IF;
SELECT * INTO result FROM alarm_info a WHERE a.id = a_id AND a.tenant_id = t_id AND a.originator_id = a_o_id;
RETURN json_build_object('success', true, 'modified', modified, 'alarm', row_to_json(result), 'old', row_to_json(existing))::text;
END
$$;

-- Pre-4.3.1.4 compatibility wrapper (see the note above update_alarm): resolves the originator and delegates.
CREATE OR REPLACE FUNCTION acknowledge_alarm(t_id uuid, a_id uuid, a_ts bigint)
    RETURNS varchar
    LANGUAGE plpgsql
AS
$$
DECLARE
a_o_id uuid;
BEGIN
SELECT originator_id INTO a_o_id FROM alarm a WHERE a.id = a_id AND a.tenant_id = t_id;
IF a_o_id IS NULL THEN
        RETURN json_build_object('success', false)::text;
END IF;
RETURN acknowledge_alarm(t_id, a_o_id, a_id, a_ts);
END
$$;

DROP FUNCTION IF EXISTS clear_alarm(uuid, uuid, bigint, varchar);
DROP FUNCTION IF EXISTS clear_alarm(uuid, uuid, uuid, bigint, varchar);
CREATE OR REPLACE FUNCTION clear_alarm(t_id uuid, a_o_id uuid, a_id uuid, a_ts bigint, a_details varchar)
    RETURNS varchar
    LANGUAGE plpgsql
AS
$$
DECLARE
existing alarm;
    result   alarm_info;
    cleared boolean = FALSE;
BEGIN
SELECT * INTO existing FROM alarm a WHERE a.id = a_id AND a.tenant_id = t_id AND a.originator_id = a_o_id FOR UPDATE;
IF existing IS NULL THEN
        RETURN json_build_object('success', false)::text;
END IF;
    IF NOT(existing.cleared) THEN
        cleared = TRUE;
        IF a_details IS NULL THEN
            UPDATE alarm a SET cleared = true, clear_ts = a_ts WHERE a.id = a_id AND a.tenant_id = t_id AND a.originator_id = a_o_id;
        ELSE
            UPDATE alarm a SET cleared = true, clear_ts = a_ts, additional_info = a_details WHERE a.id = a_id AND a.tenant_id = t_id AND a.originator_id = a_o_id;
        END IF;
    END IF;
    SELECT * INTO result FROM alarm_info a WHERE a.id = a_id AND a.tenant_id = t_id AND a.originator_id = a_o_id;
    RETURN json_build_object('success', true, 'cleared', cleared, 'alarm', row_to_json(result))::text;
END
$$;

-- Pre-4.3.1.4 compatibility wrapper (see the note above update_alarm): resolves the originator and delegates.
CREATE OR REPLACE FUNCTION clear_alarm(t_id uuid, a_id uuid, a_ts bigint, a_details varchar)
    RETURNS varchar
    LANGUAGE plpgsql
AS
$$
DECLARE
a_o_id uuid;
BEGIN
SELECT originator_id INTO a_o_id FROM alarm a WHERE a.id = a_id AND a.tenant_id = t_id;
IF a_o_id IS NULL THEN
        RETURN json_build_object('success', false)::text;
END IF;
RETURN clear_alarm(t_id, a_o_id, a_id, a_ts, a_details);
END
$$;

DROP FUNCTION IF EXISTS assign_alarm(uuid, uuid, uuid, bigint);
DROP FUNCTION IF EXISTS assign_alarm(uuid, uuid, uuid, uuid, bigint);
CREATE OR REPLACE FUNCTION assign_alarm(t_id uuid, a_o_id uuid, a_id uuid, u_id uuid, a_ts bigint)
    RETURNS varchar
    LANGUAGE plpgsql
AS
$$
DECLARE
existing alarm;
    result   alarm_info;
    modified boolean = FALSE;
BEGIN
SELECT * INTO existing FROM alarm a WHERE a.id = a_id AND a.tenant_id = t_id AND a.originator_id = a_o_id FOR UPDATE;
IF existing IS NULL THEN
        RETURN json_build_object('success', false)::text;
END IF;
    IF existing.assignee_id IS NULL OR existing.assignee_id != u_id THEN
        modified = TRUE;
UPDATE alarm a SET assignee_id = u_id, assign_ts = a_ts WHERE a.id = a_id AND a.tenant_id = t_id AND a.originator_id = a_o_id;
END IF;
SELECT * INTO result FROM alarm_info a WHERE a.id = a_id AND a.tenant_id = t_id AND a.originator_id = a_o_id;
RETURN json_build_object('success', true, 'modified', modified, 'alarm', row_to_json(result))::text;
END
$$;

-- Pre-4.3.1.4 compatibility wrapper (see the note above update_alarm): resolves the originator and delegates.
CREATE OR REPLACE FUNCTION assign_alarm(t_id uuid, a_id uuid, u_id uuid, a_ts bigint)
    RETURNS varchar
    LANGUAGE plpgsql
AS
$$
DECLARE
a_o_id uuid;
BEGIN
SELECT originator_id INTO a_o_id FROM alarm a WHERE a.id = a_id AND a.tenant_id = t_id;
IF a_o_id IS NULL THEN
        RETURN json_build_object('success', false)::text;
END IF;
RETURN assign_alarm(t_id, a_o_id, a_id, u_id, a_ts);
END
$$;

DROP FUNCTION IF EXISTS unassign_alarm(uuid, uuid, bigint);
DROP FUNCTION IF EXISTS unassign_alarm(uuid, uuid, uuid, bigint);
CREATE OR REPLACE FUNCTION unassign_alarm(t_id uuid, a_o_id uuid, a_id uuid, a_ts bigint)
    RETURNS varchar
    LANGUAGE plpgsql
AS
$$
DECLARE
existing alarm;
    result   alarm_info;
    modified boolean = FALSE;
BEGIN
SELECT * INTO existing FROM alarm a WHERE a.id = a_id AND a.tenant_id = t_id AND a.originator_id = a_o_id FOR UPDATE;
IF existing IS NULL THEN
        RETURN json_build_object('success', false)::text;
END IF;
    IF existing.assignee_id IS NOT NULL THEN
        modified = TRUE;
UPDATE alarm a SET assignee_id = NULL, assign_ts = a_ts WHERE a.id = a_id AND a.tenant_id = t_id AND a.originator_id = a_o_id;
END IF;
SELECT * INTO result FROM alarm_info a WHERE a.id = a_id AND a.tenant_id = t_id AND a.originator_id = a_o_id;
RETURN json_build_object('success', true, 'modified', modified, 'alarm', row_to_json(result))::text;
END
$$;

-- Pre-4.3.1.4 compatibility wrapper (see the note above update_alarm): resolves the originator and delegates.
CREATE OR REPLACE FUNCTION unassign_alarm(t_id uuid, a_id uuid, a_ts bigint)
    RETURNS varchar
    LANGUAGE plpgsql
AS
$$
DECLARE
a_o_id uuid;
BEGIN
SELECT originator_id INTO a_o_id FROM alarm a WHERE a.id = a_id AND a.tenant_id = t_id;
IF a_o_id IS NULL THEN
        RETURN json_build_object('success', false)::text;
END IF;
RETURN unassign_alarm(t_id, a_o_id, a_id, a_ts);
END
$$;

CREATE OR REPLACE PROCEDURE cleanup_timeseries_by_ttl(IN null_uuid uuid,
                                                      IN system_ttl bigint, INOUT deleted bigint)
    LANGUAGE plpgsql AS
$$
DECLARE
    tenant_cursor CURSOR FOR select tenant.id as tenant_id
                             from tenant;
    tenant_id_record     uuid;
    customer_id_record   uuid;
    tenant_ttl           bigint;
    customer_ttl         bigint;
    deleted_for_entities bigint;
    tenant_ttl_ts        bigint;
    customer_ttl_ts      bigint;
BEGIN
    OPEN tenant_cursor;
    FETCH tenant_cursor INTO tenant_id_record;
    WHILE FOUND
        LOOP
            EXECUTE format(
                    'select attribute_kv.long_v from attribute_kv where attribute_kv.entity_id = %L and attribute_kv.attribute_key = (select key_id from key_dictionary where key = %L)',
                    tenant_id_record, 'TTL') INTO tenant_ttl;
            if tenant_ttl IS NULL THEN
                tenant_ttl := system_ttl;
            END IF;
            IF tenant_ttl > 0 THEN
                tenant_ttl_ts := (EXTRACT(EPOCH FROM current_timestamp) * 1000 - tenant_ttl::bigint * 1000)::bigint;
                deleted_for_entities := delete_device_records_from_ts_kv(tenant_id_record, null_uuid, tenant_ttl_ts);
                deleted := deleted + deleted_for_entities;
                RAISE NOTICE '% telemetry removed for devices where tenant_id = %', deleted_for_entities, tenant_id_record;
                deleted_for_entities := delete_asset_records_from_ts_kv(tenant_id_record, null_uuid, tenant_ttl_ts);
                deleted := deleted + deleted_for_entities;
                RAISE NOTICE '% telemetry removed for assets where tenant_id = %', deleted_for_entities, tenant_id_record;
            END IF;
            FOR customer_id_record IN
                SELECT customer.id AS customer_id FROM customer WHERE customer.tenant_id = tenant_id_record
                LOOP
                    EXECUTE format(
                            'select attribute_kv.long_v from attribute_kv where attribute_kv.entity_id = %L and attribute_kv.attribute_key = (select key_id from key_dictionary where key = %L)',
                            customer_id_record, 'TTL') INTO customer_ttl;
                    IF customer_ttl IS NULL THEN
                        customer_ttl_ts := tenant_ttl_ts;
                    ELSE
                        IF customer_ttl > 0 THEN
                            customer_ttl_ts :=
                                    (EXTRACT(EPOCH FROM current_timestamp) * 1000 -
                                     customer_ttl::bigint * 1000)::bigint;
                        END IF;
                    END IF;
                    IF customer_ttl_ts IS NOT NULL AND customer_ttl_ts > 0 THEN
                        deleted_for_entities :=
                                delete_customer_records_from_ts_kv(tenant_id_record, customer_id_record,
                                                                   customer_ttl_ts);
                        deleted := deleted + deleted_for_entities;
                        RAISE NOTICE '% telemetry removed for customer with id = % where tenant_id = %', deleted_for_entities, customer_id_record, tenant_id_record;
                        deleted_for_entities :=
                                delete_device_records_from_ts_kv(tenant_id_record, customer_id_record,
                                                                 customer_ttl_ts);
                        deleted := deleted + deleted_for_entities;
                        RAISE NOTICE '% telemetry removed for devices where tenant_id = % and customer_id = %', deleted_for_entities, tenant_id_record, customer_id_record;
                        deleted_for_entities := delete_asset_records_from_ts_kv(tenant_id_record,
                                                                                customer_id_record,
                                                                                customer_ttl_ts);
                        deleted := deleted + deleted_for_entities;
                        RAISE NOTICE '% telemetry removed for assets where tenant_id = % and customer_id = %', deleted_for_entities, tenant_id_record, customer_id_record;
                    END IF;
                END LOOP;
            FETCH tenant_cursor INTO tenant_id_record;
        END LOOP;
END
$$;

-- ---------------------------------------------------------------------------------------------------------
-- Plain-text credentials check.
-- Finds credentials saved as plain text in fields that support Secret storage (${secret:name;type:TYPE}).
-- Functions return only the location of a finding (place, entity, JSON path), never the value.
-- Entry points: plain_cred_find_<source>(tenant_id, ...), one per source.
-- ---------------------------------------------------------------------------------------------------------

-- Known credential formats, OR-ed into one regex.
CREATE OR REPLACE FUNCTION plain_cred_formats() RETURNS text
    LANGUAGE sql IMMUTABLE AS
$$
SELECT 'sk-ant-(api03|admin01)-[A-Za-z0-9_-]{93}AA'            -- Anthropic
           || '|sk-(proj|svcacct|admin)-[A-Za-z0-9_-]{20,}'      -- OpenAI
           || '|sk-[A-Za-z0-9]{20}T3BlbkFJ[A-Za-z0-9]{20}'       -- OpenAI (legacy)
           || '|sk-or-v1-[0-9a-f]{64}'                           -- OpenRouter
           || '|(^|[^A-Za-z0-9])(AKIA|ASIA)[A-Z2-7]{16}($|[^A-Za-z0-9])' -- AWS access key, a whole word
           || '|AIza[0-9A-Za-z_-]{35}'                           -- Google API key
           || '|(ghp|gho|ghu|ghs|ghr)_[A-Za-z0-9]{36}|github_pat_[A-Za-z0-9_]{82}'
           || '|glpat-[A-Za-z0-9_-]{20}'                         -- GitLab
           || '|xox[abposr]-[0-9A-Za-z-]{10,}'                   -- Slack token
           || '|https://hooks\.slack\.com/services/[A-Za-z0-9/_-]{20,}'
           || '|[A-Za-z0-9-]+\.webhook\.office\.com/webhookb2/[A-Za-z0-9@/_-]{20,}'
           || '|(sk|rk)_live_[0-9A-Za-z]{24,}'                   -- Stripe
           || '|SG\.[A-Za-z0-9_-]{22}\.[A-Za-z0-9_-]{43}'        -- SendGrid
           || '|-----BEGIN [A-Z ]*PRIVATE KEY-----'
           || '|LoginModule[^;]*password=\\?"[^"$\\][^"]*"'       -- Kafka/SASL JAAS config
           || '|[A-Za-z][A-Za-z0-9+.-]*://[^/\s:@${}]+:[^/\s:@${}]+@' -- user:password in URL
           -- Bearer/Basic tokens must hold a digit or a symbol, so ordinary words ("Basic Authentication") don't match
           || '|\mBearer (?=[A-Za-z0-9._~+/=-]*[0-9._~+/=-])[A-Za-z0-9._~+/=-]{16,}'
           || '|\mBasic (?=[A-Za-z0-9+/]*[0-9+/])[A-Za-z0-9+/]{12,}={0,2}'
           || '|eyJ[A-Za-z0-9_-]{10,}\.eyJ[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}' -- JWT
$$;

-- JSON keys that may hold a credential (cheap superset of plain_cred_field_keywords(), used on raw text).
CREATE OR REPLACE FUNCTION plain_cred_key_prefilter() RETURNS text
    LANGUAGE sql IMMUTABLE AS
$$
SELECT '"[^"]*(passw|pass[-_. ]?phrase|pwd|secret|token|api[-_. ]?key|access[-_. ]?key|private[-_. ]?key|sas[-_. ]?key|connection[-_. ]?string|service[-_. ]?account|security[-_. ]?header|signing[-_. ]?key|authorization|askey)[^"]*"\s*:'
           || '|"(pass|auth)"\s*:'
$$;

-- Keywords of credential field names, matched against the key lowercased and without separators.
-- Every keyword must also match plain_cred_key_prefilter(), JdbcPlainTextCredentialsDaoTest checks it.
CREATE OR REPLACE FUNCTION plain_cred_field_keywords() RETURNS text
    LANGUAGE sql IMMUTABLE AS
$$
SELECT 'password|passwd|passphrase|pwd|secret|token|apikey|accesskey|privatekey|saskey|connectionstring'
           || '|serviceaccountkey|serviceaccountcredentials|securityheader|signingkey|authorization|^askey$|^pass$|^auth$'
$$;

-- True when a JSON key names a credential field (password, secret, token, apiKey, ...).
CREATE OR REPLACE FUNCTION plain_cred_is_credential_field(k text) RETURNS boolean
    LANGUAGE sql IMMUTABLE AS
$$
SELECT nk ~ ('(' || plain_cred_field_keywords() || ')')
           AND nk !~ '(uri|url|endpoint|type|policy|enabled|expiration|expiry|ttl|length|name|filename|field|label|mode|template|pattern|issuer|id|timeout|interval|time|tokens|count|size|limit)$'
           AND nk !~ '^(use|check|is|has|add|enable|disable|max|min)'
FROM (SELECT regexp_replace(lower(coalesce(k, '')), '[^a-z0-9]', '', 'g') AS nk) s
$$;

-- True when a value holds only references: ${secret:name;type:TYPE}, ${metadataKey}, $[dataKey],
-- optionally with an auth scheme word around them ("Bearer ${secret:token;type:TEXT}").
CREATE OR REPLACE FUNCTION plain_cred_is_reference_only(v text) RETURNS boolean
    LANGUAGE sql IMMUTABLE AS
$$
-- ${{key}} (Edge attribute placeholder) is matched before ${...}, otherwise its closing brace would be left over
SELECT v ~ '\$\{\{[^}]*\}\}|\$\{[^}]*\}|\$\[[^]]*\]'
           AND regexp_replace(v, '\$\{\{[^}]*\}\}|\$\{[^}]*\}|\$\[[^]]*\]', '', 'g') ~* '^\s*(bearer|basic|token|bot)?\s*$'
$$;

CREATE OR REPLACE FUNCTION plain_cred_try_jsonb(t text) RETURNS jsonb
    LANGUAGE plpgsql IMMUTABLE AS
$$
BEGIN
    IF t IS NULL OR left(ltrim(t), 1) NOT IN ('{', '[') THEN
        RETURN NULL;
    END IF;
    RETURN t::jsonb;
EXCEPTION
    WHEN others THEN
        RETURN NULL; -- never surface row data in errors or logs
END
$$;

-- Walk a JSON document: (path, nearest key, string or number value). Paths look like $.a.b[0].c
-- Visits exactly the values that SecretConfigurationService resolves (JacksonUtil.replaceAll): string values of
-- objects and arrays at any depth, where an array element is used only when it is a string or an object (an array
-- nested directly in an array is not resolved). Numbers, booleans and a scalar document root are not resolved, so
-- a ${secret:} reference could not replace them: they are not visited.
CREATE OR REPLACE FUNCTION plain_cred_walk(doc jsonb)
    RETURNS TABLE (path text, key text, val text)
    LANGUAGE sql IMMUTABLE AS
$$
WITH RECURSIVE t(path, key, v) AS (
    SELECT '$'::text, NULL::text, doc
    UNION ALL
    SELECT t.path || e.step, coalesce(e.k, t.key), e.v
    FROM t
             CROSS JOIN LATERAL (
        SELECT '.' || x.k AS step, x.k, x.v
        FROM jsonb_each(CASE WHEN jsonb_typeof(t.v) = 'object' THEN t.v END) x(k, v)
        UNION ALL
        SELECT '[' || (y.o - 1) || ']', NULL, y.v
        FROM jsonb_array_elements(CASE WHEN jsonb_typeof(t.v) = 'array' THEN t.v END) WITH ORDINALITY y(v, o)
        WHERE jsonb_typeof(y.v) IN ('object', 'string')
        ) e
)
SELECT path, key, v #>> '{}'
FROM t
WHERE jsonb_typeof(v) = 'string'
  AND path <> '$';
$$;

-- Paths of plain-text credentials in one JSON document.
-- A value is a finding when it matches a known credential format, or when it is a non-empty value that is not
-- only a reference and either sits in a credential field (by key name) or its path is listed in secret_paths.
-- With strict = true only the second rule's secret_paths part applies to field values (no key-name rule).
CREATE OR REPLACE FUNCTION plain_cred_scan_doc(doc text, secret_paths text[], strict boolean)
    RETURNS TABLE (path text)
    LANGUAGE plpgsql STABLE AS
$$
DECLARE
    j jsonb;
BEGIN
    IF doc IS NULL OR length(doc) < 6 THEN
        RETURN;
    END IF;
    IF doc !~ plain_cred_formats()
        AND (strict OR doc !~* plain_cred_key_prefilter())
        AND (secret_paths IS NULL OR cardinality(secret_paths) = 0) THEN
        RETURN; -- nothing that could match: skip parsing
    END IF;
    j := plain_cred_try_jsonb(doc);
    IF j IS NULL THEN
        IF doc ~ plain_cred_formats() THEN
            RETURN QUERY SELECT '$'::text;
        END IF;
        RETURN;
    END IF;
    RETURN QUERY
        SELECT DISTINCT w.path
        FROM plain_cred_walk(j) w
        WHERE btrim(w.val) <> ''
          AND (w.val ~ plain_cred_formats()
            -- a value that already uses a secret reference (e.g. a connection string with SharedAccessKey=${secret:...})
            -- is reported only when the rest of it matches a known credential format (checked above)
            OR (w.val !~ '\$\{secret:'
                AND NOT plain_cred_is_reference_only(w.val)
                -- a public certificate in a secret field is not a credential (private keys match the formats above)
                AND ((secret_paths IS NOT NULL AND w.path = ANY (secret_paths) AND w.val !~ '^\s*-----BEGIN CERTIFICATE-----')
                    -- inside *Mapping / *Map objects keys are attribute names, in permissions they are resource names
                    OR (NOT strict AND w.path !~* '(mapping|map)\.[^.]+$|\.permissions\.'
                        AND plain_cred_is_credential_field(w.key)))));
END
$$;

-- Findings of one tenant, one function per source (TenantId.SYS_TENANT_ID for system settings).
-- Each source is a separate short query: JdbcPlainTextCredentialsDao calls them one by one.
-- Result columns of every source: place, entity_id, entity_name, rule_node_id, rule_node_name, path, edge_template.
DROP FUNCTION IF EXISTS plain_cred_find(uuid, text[]); -- replaced by the functions below

CREATE OR REPLACE FUNCTION plain_cred_find_rule_nodes(t_id uuid)
    RETURNS TABLE (place text, entity_id uuid, entity_name text, rule_node_id uuid, rule_node_name text, path text,
                   edge_template boolean)
    LANGUAGE sql STABLE AS
$$
SELECT 'RULE_NODE', c.id, c.name, n.id, n.name, d.path, c.type = 'EDGE'
FROM rule_chain c
         JOIN rule_node n ON n.rule_chain_id = c.id
         JOIN component_descriptor cd ON cd.clazz = n.type AND cd.has_secrets
         CROSS JOIN LATERAL plain_cred_scan_doc(n.configuration, NULL, false) d
WHERE c.tenant_id = t_id;
$$;

-- integration_secret_paths: '<INTEGRATION_TYPE>:<json path in configuration>' of fields marked as secret,
-- e.g. 'MQTT:$.clientConfiguration.credentials.password'.
CREATE OR REPLACE FUNCTION plain_cred_find_integrations(t_id uuid, integration_secret_paths text[])
    RETURNS TABLE (place text, entity_id uuid, entity_name text, rule_node_id uuid, rule_node_name text, path text,
                   edge_template boolean)
    LANGUAGE sql STABLE AS
$$
SELECT 'INTEGRATION', i.id, i.name, NULL::uuid, NULL::text, d.path, coalesce(i.is_edge_template, false)
FROM integration i
         CROSS JOIN LATERAL plain_cred_scan_doc(i.configuration,
        ARRAY(SELECT substr(p, length(i.type) + 2) FROM unnest(integration_secret_paths) p
              WHERE starts_with(p, i.type || ':')), true) d
WHERE i.tenant_id = t_id;
$$;

CREATE OR REPLACE FUNCTION plain_cred_find_ai_models(t_id uuid)
    RETURNS TABLE (place text, entity_id uuid, entity_name text, rule_node_id uuid, rule_node_name text, path text,
                   edge_template boolean)
    LANGUAGE sql STABLE AS
$$
SELECT 'AI_MODEL', a.id, a.name, NULL::uuid, NULL::text, d.path, false
FROM ai_model a
         CROSS JOIN LATERAL plain_cred_scan_doc(a.configuration::text, NULL, false) d
WHERE a.tenant_id = t_id;
$$;

CREATE OR REPLACE FUNCTION plain_cred_find_oauth2_clients(t_id uuid)
    RETURNS TABLE (place text, entity_id uuid, entity_name text, rule_node_id uuid, rule_node_name text, path text,
                   edge_template boolean)
    LANGUAGE sql STABLE AS
$$
SELECT 'OAUTH2_CLIENT', o.id, o.title, NULL::uuid, NULL::text, d.path, false
FROM oauth2_client o
         CROSS JOIN LATERAL plain_cred_scan_doc(
        jsonb_strip_nulls(jsonb_build_object('clientSecret', o.client_secret, 'customPassword', o.custom_password))::text,
        NULL, false) d
WHERE o.tenant_id = t_id;
$$;

CREATE OR REPLACE FUNCTION plain_cred_find_settings(t_id uuid)
    RETURNS TABLE (place text, entity_id uuid, entity_name text, rule_node_id uuid, rule_node_name text, path text,
                   edge_template boolean)
    LANGUAGE sql STABLE AS
$$
SELECT k.place, NULL::uuid, NULL::text, NULL::uuid, NULL::text, d.path, false
FROM admin_settings s
         JOIN (VALUES ('mail', 'MAIL_SETTINGS'), ('sms', 'SMS_SETTINGS'), ('notifications', 'NOTIFICATION_SETTINGS'),
                      ('entitiesVersionControl', 'VERSION_CONTROL_SETTINGS')) AS k(key, place) ON k.key = s.key
         CROSS JOIN LATERAL plain_cred_scan_doc(s.json_value, NULL, false) d
WHERE s.tenant_id = t_id
  -- written by ThingsBoard itself after the OAuth 2.0 mail login, cannot be moved to Secret storage
  AND NOT (s.key = 'mail' AND d.path IN ('$.refreshToken', '$.refreshTokenExpires'));
$$;
