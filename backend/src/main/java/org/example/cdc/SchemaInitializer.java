package org.example.cdc;

import io.agroal.api.AgroalDataSource;
import io.quarkus.agroal.DataSource;
import io.quarkus.runtime.Startup;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.jboss.logging.Logger;

import java.sql.SQLException;
import java.util.List;

@ApplicationScoped
@Startup
public class SchemaInitializer {
    private static final Logger log = Logger.getLogger(SchemaInitializer.class);

    @Inject
    @DataSource("db1")
    AgroalDataSource db1;

    @Inject
    @DataSource("db2")
    AgroalDataSource db2;

    @PostConstruct
    void onStart() {
        try {
            ensureCustomersTable(db1, "db1");
        } catch (Exception e) {
            log.warn("Failed to ensure SYSTEM.CUSTOMERS exists in db1", e);
        }
        try {
            ensureCustomersTable(db2, "db2");
        } catch (Exception e) {
            log.warn("Failed to ensure SYSTEM.CUSTOMERS exists in db2", e);
        }
    }

    private void ensureCustomersTable(AgroalDataSource ds, String name) throws SQLException {
        List<Integer> exists = Jdbc.query(ds,
                "select count(*) from all_tables where owner = 'SYSTEM' and table_name = 'CUSTOMERS'",
                (rs, i) -> rs.getInt(1));
        boolean present = !exists.isEmpty() && exists.get(0) > 0;
        if (present) {
            log.infof("SYSTEM.CUSTOMERS already exists in %s", name);
            return;
        }
        log.infof("Creating SYSTEM.CUSTOMERS in %s (was missing)", name);
        Jdbc.update(ds, "CREATE TABLE SYSTEM.CUSTOMERS (\n" +
                "  ID        NUMBER       PRIMARY KEY,\n" +
                "  NAME      VARCHAR2(100) NOT NULL,\n" +
                "  EMAIL     VARCHAR2(150),\n" +
                "  CREATED_AT DATE DEFAULT SYSDATE\n" +
                ")");
    }
}
