--
-- SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
-- SPDX-License-Identifier: BUSL-1.1
--

-- VARIABLES START
-- Tenant-level key/value variables referenced from widget settings with a ${tbvar:name} placeholder.
-- A new, empty table: creating it takes no lock on any existing table, and IF NOT EXISTS keeps a re-run a no-op,
-- including on a 4.3.1.10 source that already created it.
CREATE TABLE IF NOT EXISTS variable (
    id uuid NOT NULL CONSTRAINT variable_pkey PRIMARY KEY,
    created_time bigint NOT NULL,
    tenant_id uuid NOT NULL,
    name varchar(255) NOT NULL,
    value varchar(10000) NOT NULL,
    description varchar(1024),
    CONSTRAINT variable_unq_key UNIQUE (tenant_id, name)
);
-- VARIABLES END
