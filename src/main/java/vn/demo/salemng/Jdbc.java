package vn.demo.salemng;

import java.io.ByteArrayInputStream;
import java.sql.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

final class Jdbc {
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private final Connection connection;

    Jdbc(Connection connection) {
        this.connection = connection;
    }

    private void bind(PreparedStatement stmt, Object[] params) throws SQLException {
        for (int i = 0; i < params.length; i++) {
            int index = i + 1;
            Object value = params[i];
            if (value instanceof byte[] bytes) {
                stmt.setBlob(index, new ByteArrayInputStream(bytes), (long) bytes.length);
            } else if (value instanceof NationalText text) {
                stmt.setNString(index, text.value());
            } else {
                stmt.setObject(index, value);
            }
        }
    }

    List<Map<String, Object>> rows(String sql, Object... params) throws SQLException {
        try (var stmt = connection.prepareStatement(sql)) {
            bind(stmt, params);
            try (var rs = stmt.executeQuery()) {
                var metadata = rs.getMetaData();
                int columns = metadata.getColumnCount();
                var result = new ArrayList<Map<String, Object>>();
                while (rs.next()) {
                    var row = new LinkedHashMap<String, Object>();
                    for (int i = 1; i <= columns; i++) {
                        String name = metadata.getColumnLabel(i).toLowerCase(Locale.ROOT);
                        Object value = switch (metadata.getColumnType(i)) {
                            case Types.DATE, Types.TIMESTAMP -> {
                                Timestamp stamp = rs.getTimestamp(i);
                                yield stamp == null ? null : DATE_TIME.format(stamp.toLocalDateTime());
                            }
                            case Types.NUMERIC, Types.DECIMAL -> rs.getBigDecimal(i);
                            case Types.BLOB -> rs.getBytes(i);
                            case Types.NCHAR, Types.NVARCHAR, Types.LONGNVARCHAR -> rs.getNString(i);
                            default -> rs.getObject(i);
                        };
                        row.put(name, value);
                    }
                    result.add(row);
                }
                return result;
            }
        }
    }

    Map<String, Object> one(String sql, Object... params) throws SQLException {
        var result = rows(sql, params);
        return result.isEmpty() ? null : result.get(0);
    }

    int update(String sql, Object... params) throws SQLException {
        try (var stmt = connection.prepareStatement(sql)) {
            bind(stmt, params);
            return stmt.executeUpdate();
        }
    }

    void batch(String sql, List<Object[]> entries) throws SQLException {
        if (entries.isEmpty()) return;
        try (var stmt = connection.prepareStatement(sql)) {
            for (var entry : entries) {
                bind(stmt, entry);
                stmt.addBatch();
            }
            stmt.executeBatch();
        }
    }

    long insertId(String sql, String idColumn, Object... params) throws SQLException {
        try (var stmt = connection.prepareStatement(sql, new String[]{idColumn})) {
            bind(stmt, params);
            stmt.executeUpdate();
            try (var keys = stmt.getGeneratedKeys()) {
                if (!keys.next()) throw new SQLException("Missing generated key for " + idColumn);
                return keys.getLong(1);
            }
        }
    }

    record NationalText(String value) {}
}
