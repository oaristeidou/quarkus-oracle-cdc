Quarkus Oracle CDC demo (Debezium) with Angular frontend

This project demonstrates capturing change events from an Oracle DB (db1) and applying them to another Oracle DB (db2) using Debezium (embedded in a Quarkus app). A minimal Angular frontend is provided to test the flow by creating customers in db1 and observing them replicated into db2.

Contents
- db/oracle-mock-1, db/oracle-mock-2: Oracle XE containers with seed schema/data
- backend: Quarkus app
  - REST API to insert/list customers
  - Embedded Debezium engine that captures changes on SYSTEM.CUSTOMERS in db1 and upserts them into db2
- frontend: Angular app to create and list customers
- docker-compose.yml: Spins up both Oracle DBs, backend, and frontend

Database initialization scripts (fix for ORA-00942 and ORA-12514)
- If you see ORA-00942: table or view does not exist when calling the API (e.g., GET /api/customers/db1), it means the schema seed scripts did not run.
- The Oracle images used in this project execute any scripts located in /container-entrypoint-initdb.d only on first database initialization.
- We now use wrapper scripts that run the seed SQL inside the PDB using a local SYSDBA connection that does not depend on the listener being ready. The scripts detect the PDB name dynamically (preferring XEPDB1, then FREEPDB1 — used by newer images — and finally the first non-seed PDB) and switch to it, opening it if needed, before executing the SQL. This runs on first initialization and on every container start. This guarantees the objects are created in the PDB where the application connects and avoids listener timing errors like ORA-12514 during startup.
- In addition, for maximum compatibility when clients accidentally connect to CDB$ROOT (e.g., via a service that resolves to the root container), the initialization wrapper now also applies the same seed SQL in CDB$ROOT under SYSTEM. This makes `SELECT * FROM CUSTOMERS` work whether you connect to the PDB or CDB$ROOT. The SQL is idempotent and safe to run on each start.
- If you previously built/ran the containers before this change, the existing database volume will not be reinitialized automatically.
- Additionally, to ensure the schema exists even if first-time initialization was skipped or volumes persisted, the wrapper scripts also run on every container start via /opt/oracle/scripts/startup. The SQL scripts are idempotent (they drop tables if they already exist), so repeated execution is safe.
- To ensure the init scripts run, recreate the containers and remove their volumes so the databases are freshly initialized:
  docker compose down -v
  docker compose up --build
- After the first initialization completes, the tables SYSTEM.CUSTOMERS (and others) will exist in both DBs, and the backend endpoints /api/customers/db1 and /api/customers/db2 will work.

Troubleshooting: init-db.sql did not run
- Most often this happens because the database already existed and Oracle XE skips /container-entrypoint-initdb.d on subsequent starts.
- If you are running the DBs with docker compose, make sure to remove volumes: docker compose down -v, then docker compose up --build.
- If you are running the DBs with the helper scripts in db/oracle-mock-1 or db/oracle-mock-2, use the updated runDocker.sh which now:
  - Removes any existing container and its anonymous volumes (-v) to force a fresh initialization.
  - Sets ORACLE_PASSWORD and ENABLE_ARCHIVELOG env vars.
  - Maps non-conflicting ports (db1 uses 1521, db2 uses 1522).
 - You can verify the init scripts were picked up by checking the container logs. Look for lines similar to:
  docker logs <container-name> 2>&1 | grep -i "/container-entrypoint-initdb.d"
  # expected: "Executing user defined scripts in /container-entrypoint-initdb.d"
 - Since scripts are also executed on every start via /opt/oracle/scripts/startup, you should see corresponding entries for that path too on restarts.
 - If you see ORA-12514 (listener does not know of service requested) early in the logs, that was caused by timing before. The init wrappers now avoid the listener entirely and retry locally via SYSDBA until XEPDB1 is ready.
   - Note: We no longer set TWO_TASK globally in the image because it can force early listener-based connects and trigger ORA-12514 during startup. TWO_TASK is only configured for interactive shells (see below).

Permissions note (chmod inside container):
- If you `exec` into the Oracle container and try to `chmod +x /container-entrypoint-initdb.d/01-init-db.sh`, you may see "Operation not permitted". This is expected due to how the base image and filesystem permissions are set.
- You do NOT need to chmod these files manually. The project Dockerfiles set the correct executable permissions at build time as root for both paths:
  - /container-entrypoint-initdb.d/01-init-db.sh (first-time init)
  - /opt/oracle/scripts/startup/01-init-db.sh (every start)
- If you suspect a permission issue, rebuild the images and recreate containers:
  docker compose down -v && docker compose up --build

Important: connect to the PDB when verifying
- Oracle XE runs user schemas inside the PDB XEPDB1. If you run plain `sqlplus` without a connect string, you may end up in CDB$ROOT, where the demo tables do not exist, resulting in ORA-00942.
- From your host:
  - sqlplus system/$ORACLE_PASSWORD@localhost/XEPDB1   # for older XE images
  - sqlplus system/$ORACLE_PASSWORD@localhost/FREEPDB1 # for newer images showing FREEPDB1 in logs
  - Example: SELECT COUNT(*) FROM SYSTEM.CUSTOMERS;
- From inside the container:
  - For interactive shells, we ensure TWO_TASK=XEPDB1 is applied automatically. The image now includes /etc/profile.d/two-task.sh and a ~/.bashrc that sources /etc/profile.d for the oracle user, so a simple `sqlplus system/$ORACLE_PASSWORD` will connect to XEPDB1 by default.
  - Example: SELECT COUNT(*) FROM SYSTEM.CUSTOMERS;  -- or simply: SELECT * FROM CUSTOMERS;
  - If for any reason your shell does not pick that up, use the explicit connect string (XEPDB1 or FREEPDB1 as seen in logs):
    - sqlplus system/$ORACLE_PASSWORD@XEPDB1
    - sqlplus system/$ORACLE_PASSWORD@FREEPDB1
If you connect as SYSDBA in CDB$ROOT, you can switch context with: ALTER SESSION SET CONTAINER = XEPDB1; Note: The demo schema is now also present in CDB$ROOT to make SELECTs work even if you accidentally connect there.

Prerequisites
- Docker and Docker Compose
- Internet access to pull base images

Start the backend

There are two convenient ways to run the backend. Pick the one that fits your workflow.

Option A — Run everything with Docker Compose (recommended for a quick start)
1) From the project root, build and start all services (both Oracle DBs + backend + frontend):
   docker compose up --build

   The backend will be available at http://localhost:8080

2) Wait for the Oracle containers to finish initializing on first run (can take a few minutes).
   If the backend logs indicate Debezium privilege/supplemental logging issues, follow the steps in "Important Oracle CDC notes" below.

Option B — Run DBs in Docker, and the backend locally with Maven (dev mode)
1) Start only the Oracle databases in Docker (detached):
   docker compose up -d oracle-db-1 oracle-db-2

2) In a new terminal, start the backend in dev mode:
   cd backend
   mvn quarkus:dev

   Quarkus dev mode runs on http://localhost:8080 and auto-reloads on code changes.

   Notes about networking when running locally:
   - The backend is configured to talk to the Dockerized Oracle DBs using localhost in the Quarkus "dev" profile.
   - No extra flags are needed for mvn quarkus:dev — it activates the dev profile automatically.

Option C — Run the packaged backend locally (JAR)
1) Package the backend:
   cd backend
   mvn -q package -DskipTests

2) Run the JAR (ensure the two Oracle DBs are running, e.g., via Option B step 1):
   # Use the Quarkus dev profile so the app connects to Oracle on localhost:1521/1522
   ORACLE_PASSWORD=Oracle123 java -Dquarkus.profile=dev -jar target/*-runner.jar

Quick checks for the backend
- Health check (after the app has started):
  curl http://localhost:8080/q/health

- Insert a customer into DB1:
  curl -X POST http://localhost:8080/api/customers \
    -H 'Content-Type: application/json' \
    -d '{"id": 2000, "name": "Demo", "email":"demo@example.com"}'

- List customers from DB1:
  curl http://localhost:8080/api/customers/db1

- List customers from DB2 (should reflect inserts after Debezium processes CDC):
  curl http://localhost:8080/api/customers/db2

Important Oracle CDC notes
Debezium for Oracle requires supplemental logging and appropriate privileges. With Oracle XE this works via LogMiner when the connecting user has sufficient permissions. If the Debezium engine logs privilege or supplemental logging errors, enable them inside db1:

1) Exec into the oracle-db-1 container and start sqlplus as SYSDBA:
   docker exec -it $(docker ps -qf name=oracle-db-1) bash
   sqlplus / as sysdba

2) Enable supplemental logging (and force logging for safety):
   ALTER DATABASE ADD SUPPLEMENTAL LOG DATA;
   ALTER DATABASE FORCE LOGGING;

3) Grant privileges to SYSTEM for LogMiner (if needed):
   GRANT LOGMINING TO SYSTEM;
   GRANT EXECUTE_CATALOG_ROLE TO SYSTEM;
   GRANT SELECT ANY TRANSACTION TO SYSTEM;
   GRANT SELECT ANY DICTIONARY TO SYSTEM;

4) Bounce the PDB/instance if required.

The backend is configured to use Debezium with log.mining.strategy=online_catalog. You can tweak backend/src/main/resources/application.properties if needed.

Archive log mode (required)
- Debezium requires Oracle to run with LOG_MODE=ARCHIVELOG. The provided Docker Compose enables this automatically for the source database (oracle-db-1) via ENABLE_ARCHIVELOG=true.
- If you created the container previously without this setting, recreate it with volumes removed so the DB can be reconfigured:
  docker compose down -v
  docker compose up --build
- To verify archive log mode inside oracle-db-1:
  docker exec -it $(docker ps -qf name=oracle-db-1) bash
  sqlplus / as sysdba
  SELECT LOG_MODE FROM V$DATABASE; -- should return ARCHIVELOG

Backend preflight check
- On startup, the backend now performs a preflight check against db1 to read `SELECT LOG_MODE FROM V$DATABASE`.
- If the value is not `ARCHIVELOG`, the application will log a clear error message and skip starting the Debezium engine while keeping the REST API available. This avoids noisy stacktraces and helps you correct the database configuration.
- Automatic retry: the backend periodically re-checks the database and will start Debezium automatically once `ARCHIVELOG` is detected. No backend restart is required.
- Tuning (application.properties):
  - `cdc.preflight.retry.enabled=true` — enable/disable the periodic re-check (default true)
  - `cdc.preflight.retry.interval-seconds=30` — how often to re-check (default 30s)
  - `cdc.preflight.retry.max-attempts=0` — max retries before giving up (0 = unlimited)
- After fixing the DB (e.g., recreating containers with `docker compose down -v && docker compose up --build`), the backend will auto-start CDC within the next retry interval.

How to run
1. Build and start the stack (first time will take a while):
   docker compose up --build

   Services:
   - oracle-db-1: Oracle XE for source (ports: 1521)
   - oracle-db-2: Oracle XE for target (ports: 1522->1521)
   - backend: Quarkus app (http://localhost:8080)
   - frontend: Angular dev server (http://localhost:4200)

2. Wait for both Oracle containers to finish initialization (it can take a few minutes the first time).
   - If you encounter ORA-00942 on the API, stop and recreate with volumes as shown above so the init scripts run.

3. If necessary, apply the Oracle grants/supplemental logging in oracle-db-1 as described above.

4. Test via frontend:
   - Open http://localhost:4200
   - Create a new customer in DB1 (provide id, name, email optional)
   - Click "Refresh Lists"; you should see the customer appear in DB1 list immediately, and in DB2 list after Debezium processes the change.

Alternatively, test via curl:
- Create:
  curl -X POST http://localhost:8080/api/customers \
    -H 'Content-Type: application/json' \
    -d '{"id": 2000, "name": "Demo", "email":"demo@example.com"}'

- List DB1:
  curl http://localhost:8080/api/customers/db1 | jq

- List DB2:
  curl http://localhost:8080/api/customers/db2 | jq

Project layout
- backend/src/main/resources/application.properties contains:
  - Two Oracle datasources (db1 for source, db2 for target)
  - Debezium connector settings (Oracle LogMiner)
- backend/src/main/java/org/example/cdc/DebeziumRunner.java runs the Debezium engine and applies upserts to db2
- backend/src/main/java/org/example/cdc/CustomerResource.java exposes REST endpoints
- frontend is a minimal Angular standalone-component app using fetch() and a dev proxy to the backend

Caveats
- This is a minimal demo focusing on the CUSTOMERS table. Extend table.include.list and upsert logic to support more tables/columns.
- Oracle CDC with Debezium may require additional database setup in production (redo log configuration, privileges, archive log mode, etc.). Consult Debezium Oracle connector docs.
- For simplicity, offsets are in-memory; changes are re-read on backend restart.
 - For simplicity, Debezium schema history is kept in-memory (schema.history.internal=io.debezium.relational.history.MemorySchemaHistory). This avoids requiring Kafka for the demo but will lose history on restart. For persistent history, switch to FileSchemaHistory or KafkaSchemaHistory in the backend configuration.

Frontend install notes / ERESOLVE troubleshooting
- Supported engines for the frontend: Node >=18.19 and <23, npm >=9 and <12. Using npm 11.x and Node 20/22 works fine.
- The frontend is pinned to Angular 19.2.x. We also include an .npmrc that sets legacy-peer-deps=true and disables package-lock.json to avoid stale lockfile issues that could pull older @angular-devkit/build-angular (e.g., 17.x) and cause npm ERESOLVE errors.
- If you encounter npm ERESOLVE locally:
  1) From ./frontend, remove any previous install state: rm -rf node_modules package-lock.json
  2) npm install (the .npmrc will apply legacy peer resolution automatically)
  3) npm start
  4) As a last resort, you can run: npm install --legacy-peer-deps

Frontend dev proxy (fix for EAI_AGAIN)
- When running locally (outside Docker), the Angular dev server proxies API calls to the backend on localhost:8080.
  - Command: cd frontend && npm start (uses proxy.conf.json → http://localhost:8080)
- When running in Docker Compose, the frontend container must reach the backend by its service name within the compose network.
  - The frontend container runs: npm run start:docker (uses proxy.docker.json → http://backend:8080)
- If you previously saw errors like EAI_AGAIN when proxying to http://backend:8080 during local development, use npm start (localhost proxy) instead, or run both apps via Docker Compose.

Node deprecation warning note
- If you encountered a Node deprecation warning like "[DEP0060] The util._extend API is deprecated", the frontend tooling stack (webpack-dev-server/proxy or another transitive package) may emit it even though the app itself does not use that API.
- To keep the console clean, the frontend has been configured to suppress Node deprecation warnings:
  - Local scripts run the Angular CLI via `node --no-deprecation ...`.
  - The frontend Docker image sets `NODE_OPTIONS=--no-deprecation`.
- If you want to re-enable deprecation warnings for debugging, you can:
  - Locally: run `npx ng serve ...` instead of `npm start`, or remove `--no-deprecation` from package.json scripts.
  - In Docker: override the env var, e.g., `docker compose run -e NODE_OPTIONS= frontend`.

Clean up
  docker compose down -v
