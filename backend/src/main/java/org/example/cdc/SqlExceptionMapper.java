package org.example.cdc;

import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.ExceptionMapper;
import jakarta.ws.rs.ext.Provider;

import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;

/**
 * Maps SQLExceptions to meaningful HTTP responses so the frontend gets
 * actionable errors instead of generic 500s.
 */
@Provider
public class SqlExceptionMapper implements ExceptionMapper<SQLException> {

    @Override
    public Response toResponse(SQLException exception) {
        String message = safeMessage(exception);
        int status = mapStatus(exception, message);

        Map<String, Object> body = new HashMap<>();
        body.put("error", status);
        body.put("message", message);

        // Include a simple code for common Oracle errors to aid the UI/logs.
        String code = extractOracleCode(exception);
        if (code != null) body.put("code", code);

        return Response.status(status)
                .type(MediaType.APPLICATION_JSON)
                .entity(body)
                .build();
    }

    private static String extractOracleCode(SQLException ex) {
        // Oracle messages typically contain pattern ORA-XXXXX
        String msg = fullMessage(ex).toUpperCase();
        int i = msg.indexOf("ORA-");
        if (i >= 0 && msg.length() >= i + 9) { // ORA-12345
            return msg.substring(i, i + 9).replaceAll("[^A-Z0-9-]", "");
        }
        return null;
    }

    private static int mapStatus(SQLException ex, String msg) {
        String up = msg.toUpperCase();
        // Unique constraint violation
        if (up.contains("ORA-00001")) return Response.Status.CONFLICT.getStatusCode();
        // Check constraint violation
        if (up.contains("ORA-02290")) return Response.Status.BAD_REQUEST.getStatusCode();
        // Integrity constraint violated - parent key not found / foreign key
        if (up.contains("ORA-02291") || up.contains("ORA-02292")) return Response.Status.CONFLICT.getStatusCode();
        // Table or column not found → server/config error in this demo
        if (up.contains("ORA-00942") || up.contains("ORA-00904")) return Response.Status.INTERNAL_SERVER_ERROR.getStatusCode();
        // Default
        return Response.Status.INTERNAL_SERVER_ERROR.getStatusCode();
    }

    private static String safeMessage(SQLException ex) {
        // Prefer concise, user-friendly message without leaking sensitive details
        String msg = fullMessage(ex);
        if (msg == null || msg.isBlank()) return "Database error";

        // Simplify common patterns
        String up = msg.toUpperCase();
        if (up.contains("ORA-00001")) return "Customer with the same ID already exists";
        if (up.contains("ORA-02290")) return "Invalid data: check constraints violated";
        if (up.contains("ORA-02291") || up.contains("ORA-02292")) return "Operation violates referential integrity";
        return msg;
    }

    private static String fullMessage(Throwable t) {
        StringBuilder sb = new StringBuilder();
        while (t != null) {
            if (t.getMessage() != null) {
                if (!sb.isEmpty()) sb.append("; ");
                sb.append(t.getMessage());
            }
            t = t.getCause();
        }
        return sb.toString();
    }
}
