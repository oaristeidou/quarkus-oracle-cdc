package org.example.cdc;

import io.agroal.api.AgroalDataSource;
import io.quarkus.agroal.DataSource;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;

import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;

@Path("/api/debug")
@Produces(MediaType.APPLICATION_JSON)
public class DebugResource {

    @Inject
    @DataSource("db1")
    AgroalDataSource db1;

    @Inject
    @DataSource("db2")
    AgroalDataSource db2;

    @GET
    @Path("/db1")
    public Map<String, Object> infoDb1() throws SQLException {
        return info(db1);
    }

    @GET
    @Path("/db2")
    public Map<String, Object> infoDb2() throws SQLException {
        return info(db2);
    }

    private Map<String, Object> info(AgroalDataSource ds) throws SQLException {
        Map<String, Object> m = new HashMap<>();
        var rows = Jdbc.query(ds,
                "select sys_context('USERENV','SESSION_USER') as session_user, sys_context('USERENV','CURRENT_SCHEMA') as current_schema, sys_context('USERENV','CON_NAME') as con_name from dual",
                (rs, i) -> new String[]{rs.getString("SESSION_USER"), rs.getString("CURRENT_SCHEMA"), rs.getString("CON_NAME")} );
        if (!rows.isEmpty()) {
            m.put("sessionUser", rows.get(0)[0]);
            m.put("currentSchema", rows.get(0)[1]);
            m.put("pdbName", rows.get(0)[2]);
        }
        var exists = Jdbc.query(ds,
                "select count(*) from all_tables where owner = 'SYSTEM' and table_name = 'CUSTOMERS'",
                (rs, i) -> rs.getInt(1));
        m.put("customersTableExists", !exists.isEmpty() && exists.get(0) > 0);
        return m;
    }
}
