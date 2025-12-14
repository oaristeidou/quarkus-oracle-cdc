package org.example.cdc;

import io.agroal.api.AgroalDataSource;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

public class Jdbc {
    public static int update(AgroalDataSource ds, String sql, Object... params) throws SQLException {
        try (Connection c = ds.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) ps.setObject(i + 1, params[i]);
            return ps.executeUpdate();
        }
    }

    public static <T> List<T> query(AgroalDataSource ds, String sql, RowMapper<T> mapper, Object... params) throws SQLException {
        try (Connection c = ds.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) ps.setObject(i + 1, params[i]);
            try (ResultSet rs = ps.executeQuery()) {
                List<T> list = new ArrayList<>();
                int row = 0;
                while (rs.next()) {
                    list.add(mapper.map(rs, row++));
                }
                return list;
            }
        }
    }

    public interface RowMapper<T> {
        T map(ResultSet rs, int rowNum) throws SQLException;
    }
}
