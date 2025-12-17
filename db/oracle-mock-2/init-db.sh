#!/bin/bash
set -euo pipefail

SQL_FILE="/opt/oracle/scripts/custom/init-db.sql"

echo "[init-db.sh] Starting schema initialization using ${SQL_FILE}"

# Robust init that avoids listener timing by using local bequeath connection
# and switching to the PDB (XEPDB1). Retries until the PDB is ready.
MAX_ATTEMPTS=${INIT_MAX_ATTEMPTS:-30}
SLEEP_SECONDS=${INIT_SLEEP_SECONDS:-5}

attempt=1
while [ "$attempt" -le "$MAX_ATTEMPTS" ]; do
  echo "[init-db.sh] Attempt ${attempt}/${MAX_ATTEMPTS}: initializing schema in PDB via SYSDBA"
  if sqlplus -s / as sysdba <<'SQL'
WHENEVER SQLERROR EXIT SQL.SQLCODE
-- Determine target PDB deterministically and store into a bind variable
VAR target_pdb VARCHAR2(128);
DECLARE
  v_target_pdb  VARCHAR2(128);
BEGIN
  BEGIN
    SELECT name INTO v_target_pdb FROM v$pdbs WHERE name = 'XEPDB1';
  EXCEPTION
    WHEN NO_DATA_FOUND THEN
      BEGIN
        SELECT name INTO v_target_pdb FROM v$pdbs WHERE name = 'FREEPDB1';
      EXCEPTION
        WHEN NO_DATA_FOUND THEN
          SELECT name INTO v_target_pdb
          FROM (
            SELECT name FROM v$pdbs WHERE name <> 'PDB$SEED' ORDER BY con_id
          ) WHERE ROWNUM = 1;
      END;
  END;
  :target_pdb := v_target_pdb;
END;
/
PROMPT [init-db.sh] INFO: Selected PDB follows below
PRINT target_pdb
-- Switch to detected PDB
ALTER SESSION SET CONTAINER = :target_pdb;
-- Open PDB if not already open
DECLARE
  v_mode VARCHAR2(20);
BEGIN
  SELECT open_mode INTO v_mode FROM v$pdbs WHERE name = SYS_CONTEXT('USERENV','CON_NAME');
  IF v_mode <> 'READ WRITE' THEN
    EXECUTE IMMEDIATE 'ALTER PLUGGABLE DATABASE ' || SYS_CONTEXT('USERENV','CON_NAME') || ' OPEN';
  END IF;
END;
/
ALTER SESSION SET CURRENT_SCHEMA = SYSTEM;
@/opt/oracle/scripts/custom/init-db.sql
PROMPT [init-db.sh] INFO: Seeding also in CDB$ROOT to support clients connecting to service XE
-- Seed the same schema in CDB$ROOT (idempotent) so queries work even when connected to root
ALTER SESSION SET CONTAINER = CDB$ROOT;
ALTER SESSION SET CURRENT_SCHEMA = SYSTEM;
@/opt/oracle/scripts/custom/init-db.sql
EXIT
SQL
  then
    echo "[init-db.sh] Schema initialization finished successfully on attempt ${attempt}"
    exit 0
  else
    echo "[init-db.sh] Initialization attempt ${attempt} failed; PDB may not be ready yet. Sleeping ${SLEEP_SECONDS}s..."
    sleep "$SLEEP_SECONDS"
  fi
  attempt=$((attempt+1))
done

echo "[init-db.sh] ERROR: Failed to initialize schema after ${MAX_ATTEMPTS} attempts"
exit 1
