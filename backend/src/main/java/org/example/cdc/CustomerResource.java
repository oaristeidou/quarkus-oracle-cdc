package org.example.cdc;

import io.agroal.api.AgroalDataSource;
import io.quarkus.agroal.DataSource;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import java.sql.SQLException;
import java.util.List;

@Path("/api/customers")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class CustomerResource {

    @Inject
    @DataSource("db1")
    AgroalDataSource db1;

    @Inject
    @DataSource("db2")
    AgroalDataSource db2;

    @GET
    @Path("/db1")
    public List<Customer> listDb1() throws SQLException {
        return Jdbc.query(db1, "SELECT ID, NAME, EMAIL FROM SYSTEM.CUSTOMERS ORDER BY ID",
                (rs, i) -> new Customer(rs.getInt("ID"), rs.getString("NAME"), rs.getString("EMAIL")));
    }

    @GET
    @Path("/db2")
    public List<Customer> listDb2() throws SQLException {
        return Jdbc.query(db2, "SELECT ID, NAME, EMAIL FROM SYSTEM.CUSTOMERS ORDER BY ID",
                (rs, i) -> new Customer(rs.getInt("ID"), rs.getString("NAME"), rs.getString("EMAIL")));
    }

    @POST
    @Transactional
    public Response create(Customer c) throws SQLException {
        if (c == null || c.id == null || c.name == null) {
            throw new BadRequestException("id and name are required");
        }
        int updated = Jdbc.update(db1, "INSERT INTO SYSTEM.CUSTOMERS(ID, NAME, EMAIL, CREATED_AT) VALUES(?, ?, ?, SYSDATE)",
                c.id, c.name, c.email);
        return Response.status(Response.Status.CREATED).entity(c).build();
    }
}
