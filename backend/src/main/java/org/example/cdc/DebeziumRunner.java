package org.example.cdc;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agroal.api.AgroalDataSource;
import io.debezium.config.Configuration;
import io.debezium.engine.DebeziumEngine;
import io.debezium.engine.format.Json;
import io.debezium.engine.ChangeEvent;
import io.quarkus.agroal.DataSource;
import io.quarkus.runtime.Startup;
import io.quarkus.runtime.StartupEvent;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

import java.io.IOException;
import java.sql.SQLException;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

@ApplicationScoped
@Startup
public class DebeziumRunner {
    private static final Logger log = Logger.getLogger(DebeziumRunner.class);

    @Inject
    @DataSource("db2")
    AgroalDataSource db2;

    @Inject
    @DataSource("db1")
    AgroalDataSource db1;

    @ConfigProperty(name = "debezium.name")
    String engineName;

    @ConfigProperty(name = "debezium.connector.class")
    String connectorClass;

    @ConfigProperty(name = "debezium.database.hostname")
    String hostname;

    @ConfigProperty(name = "debezium.database.port")
    int port;

    @ConfigProperty(name = "debezium.database.user")
    String user;

    @ConfigProperty(name = "debezium.database.password")
    String password;

    @ConfigProperty(name = "debezium.database.dbname")
    String dbname;

    @ConfigProperty(name = "debezium.database.pdb.name")
    String pdb;

    @ConfigProperty(name = "debezium.database.out.server")
    String outServer;

    @ConfigProperty(name = "debezium.topic.prefix")
    String topicPrefix;

    @ConfigProperty(name = "debezium.table.include.list")
    String tableInclude;

    @ConfigProperty(name = "debezium.schema.name.adjustment.mode")
    String schemaAdjust;

    @ConfigProperty(name = "debezium.log.mining.strategy")
    String logMiningStrategy;

    @ConfigProperty(name = "debezium.oracle.version")
    String oracleVersion;

    @ConfigProperty(name = "debezium.tombstones.on.delete")
    boolean tombstonesOnDelete;

    private DebeziumEngine<ChangeEvent<String, String>> engine;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final ObjectMapper mapper = new ObjectMapper();
    private final AtomicBoolean engineStarted = new AtomicBoolean(false);
    private ScheduledExecutorService scheduler;

    // Lightweight status info for diagnostics
    private volatile String lastLogMode = null;
    private volatile long lastCheckMillis = 0L;

    @ConfigProperty(name = "cdc.preflight.retry.enabled", defaultValue = "true")
    boolean retryEnabled;

    @ConfigProperty(name = "cdc.preflight.retry.interval-seconds", defaultValue = "30")
    int retryIntervalSeconds;

    @ConfigProperty(name = "cdc.preflight.retry.max-attempts", defaultValue = "0")
    int retryMaxAttempts; // 0 = unlimited

    void onStart(@jakarta.enterprise.event.Observes StartupEvent ev) {
        // Preflight: ensure source Oracle runs with ARCHIVELOG, otherwise Debezium will fail loudly
        boolean shouldStartNow = preflightAndRecord();
        if (!shouldStartNow) {
            if (retryEnabled) {
                log.info("CDC preflight retry enabled; will re-check Oracle LOG_MODE every " + retryIntervalSeconds + "s");
                scheduler = Executors.newSingleThreadScheduledExecutor();
                Runnable task = new Runnable() {
                    int attempts = 0;
                    @Override public void run() {
                        try {
                            if (retryMaxAttempts > 0 && attempts >= retryMaxAttempts) {
                                log.warn("CDC preflight reached max attempts (" + retryMaxAttempts + ") without ARCHIVELOG; stopping retries");
                                scheduler.shutdown();
                                return;
                            }
                            attempts++;
                            if (preflightAndRecord()) {
                                log.info("Oracle LOG_MODE is ARCHIVELOG; starting Debezium now");
                                startEngineIfNeeded();
                                scheduler.shutdown();
                            }
                        } catch (Exception ex) {
                            log.debug("CDC preflight retry encountered an error; will try again", ex);
                        }
                    }
                };
                scheduler.scheduleWithFixedDelay(task, retryIntervalSeconds, retryIntervalSeconds, TimeUnit.SECONDS);
            }
            return; // Do not start immediately
        }
        // Start immediately when preflight OK
        startEngineIfNeeded();
    }

    private boolean preflightAndRecord() {
        try {
            var modes = Jdbc.query(db1,
                    "SELECT LOG_MODE FROM V$DATABASE",
                    (rs, i) -> rs.getString(1));
            lastCheckMillis = System.currentTimeMillis();
            if (!modes.isEmpty()) {
                String mode = modes.get(0);
                lastLogMode = mode;
                if (!"ARCHIVELOG".equalsIgnoreCase(mode)) {
                    log.warn("Oracle db1 is not in ARCHIVELOG mode (LOG_MODE=" + mode + "). Debezium requires ARCHIVELOG. " +
                            "Recreate the DB containers with archive log enabled: 'docker compose down -v' then 'docker compose up --build'. " +
                            "You can verify inside oracle-db-1 with: SELECT LOG_MODE FROM V$DATABASE;");
                    return false;
                }
                return true;
            } else {
                log.warn("Could not determine Oracle LOG_MODE from V$DATABASE; proceeding to start Debezium. If it fails, ensure ARCHIVELOG is enabled.");
                lastLogMode = null;
                return true; // allow start, best-effort
            }
        } catch (Exception e) {
            lastCheckMillis = System.currentTimeMillis();
            lastLogMode = null;
            log.warn("Preflight check for Oracle LOG_MODE failed; proceeding. If Debezium fails, enable ARCHIVELOG and required grants.", e);
            return true; // allow start on failure to check
        }
    }

    private void startEngineIfNeeded() {
        if (engineStarted.get()) return;
        // Build Debezium Engine configuration
        Properties props = new Properties();
        props.setProperty("name", engineName);
        props.setProperty("connector.class", connectorClass);
        props.setProperty("database.hostname", hostname);
        props.setProperty("database.port", Integer.toString(port));
        props.setProperty("database.user", user);
        props.setProperty("database.password", password);
        props.setProperty("database.dbname", dbname);
        props.setProperty("database.pdb.name", pdb);
        props.setProperty("database.out.server", outServer);
        props.setProperty("topic.prefix", topicPrefix);
        props.setProperty("table.include.list", tableInclude);
        props.setProperty("schema.name.adjustment.mode", schemaAdjust);
        props.setProperty("log.mining.strategy", logMiningStrategy);
        props.setProperty("oracle.version", oracleVersion);
        props.setProperty("tombstones.on.delete", Boolean.toString(tombstonesOnDelete));

        // Reasonable defaults for offsets/history in memory
        props.setProperty("offset.storage", "org.apache.kafka.connect.storage.MemoryOffsetBackingStore");
        props.setProperty("offset.flush.interval.ms", "0");
        // Use in-memory schema history to avoid requiring Kafka for schema history topics
        // Suitable for demos; not recommended for production.
        props.setProperty("schema.history.internal", "io.debezium.relational.history.MemorySchemaHistory");

        engine = DebeziumEngine.create(Json.class)
                .using(Configuration.from(props).asProperties())
                .notifying(this::handleChange)
                .using((success, message, error) -> {
                    if (!success) {
                        log.error("Debezium engine terminated: " + message, error);
                    } else {
                        log.info("Debezium engine stopped: " + message);
                    }
                })
                .build();

        executor.submit(() -> {
            try {
                log.info("Starting Debezium Engine for Oracle CDC...");
                engineStarted.set(true);
                engine.run();
            } catch (Exception e) {
                log.error("Error running Debezium engine", e);
            }
        });
    }

    private void handleChange(ChangeEvent<String, String> event) {
        try {
            if (event.value() == null) return; // tombstone or heartbeat without payload
            JsonNode root = mapper.readTree(event.value());
            if (root == null) return;

            // Debezium JSON is typically { "schema": {..}, "payload": { .. } }
            JsonNode payload = root.get("payload");
            if (payload == null || payload.isNull()) {
                log.debug("Debezium event without payload; skipping. value=" + event.value());
                return;
            }

            JsonNode op = payload.get("op");
            JsonNode after = payload.get("after");

            // Handle delete
            if (op != null && "d".equals(op.asText())) {
                JsonNode before = payload.get("before");
                if (before != null && !before.isNull()) {
                    JsonNode idNode = before.get("ID");
                    if (idNode != null && idNode.isInt()) {
                        Integer id = idNode.asInt();
                        Jdbc.update(db2, "DELETE FROM SYSTEM.CUSTOMERS WHERE ID = ?", id);
                        log.debug("Deleted row in DB2 for customer id=" + id);
                    } else if (idNode != null) {
                        // Some connectors may emit numeric as text
                        Integer id = Integer.valueOf(idNode.asText());
                        Jdbc.update(db2, "DELETE FROM SYSTEM.CUSTOMERS WHERE ID = ?", id);
                        log.debug("Deleted row in DB2 for customer id=" + id);
                    } else {
                        log.warn("Delete event missing ID in 'before' payload; skipping. value=" + event.value());
                    }
                }
                return;
            }

            // For create/update/read (snapshot) events, use 'after'
            if (after == null || after.isNull()) return;

            JsonNode idNode = after.get("ID");
            if (idNode == null || idNode.isNull()) {
                log.warn("Change event missing ID in 'after' payload; skipping. value=" + event.value());
                return;
            }
            Integer id = idNode.isInt() ? idNode.asInt() : Integer.valueOf(idNode.asText());
            String name = after.hasNonNull("NAME") ? after.get("NAME").asText() : null;
            String email = after.hasNonNull("EMAIL") ? after.get("EMAIL").asText() : null;

            // Upsert into DB2
            int updated = Jdbc.update(db2,
                    "MERGE INTO SYSTEM.CUSTOMERS t USING (SELECT ? AS ID, ? AS NAME, ? AS EMAIL FROM dual) s " +
                            "ON (t.ID = s.ID) " +
                            "WHEN MATCHED THEN UPDATE SET t.NAME = s.NAME, t.EMAIL = s.EMAIL " +
                            "WHEN NOT MATCHED THEN INSERT (ID, NAME, EMAIL) VALUES (s.ID, s.NAME, s.EMAIL)",
                    id, name, email);
            log.debug("Upserted " + updated + " row(s) into DB2 for customer id=" + id);
        } catch (SQLException e) {
            log.error("Failed to apply change to DB2", e);
        } catch (Exception e) {
            log.error("Error handling CDC event", e);
        }
    }

    @PreDestroy
    void onStop() {
        try {
            if (engine != null) engine.close();
        } catch (IOException e) {
            log.warn("Error closing Debezium engine", e);
        }
        executor.shutdownNow();
        if (scheduler != null) scheduler.shutdownNow();
    }
}
