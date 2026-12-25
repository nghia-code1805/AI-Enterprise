package vn.mep.testsupport;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import vn.mep.platform.kernel.Ids;

/**
 * Ghi thẳng dòng vào bảng nghiệp vụ cho test <b>chỉ đọc</b> (view, báo cáo): chỉ nêu cột cần cho ca kiểm, cột bắt buộc còn lại tự điền.
 * Chạy bằng superuser với {@code session_replication_role = replica} nên bỏ qua khóa ngoại, trigger và RLS; ràng buộc {@code check} và
 * {@code not null} vẫn chạy. Không dùng cho test của đường ghi.
 */
public final class RawRows {

    private final UUID tenant;
    private final Connection connection;

    private RawRows(UUID tenant, Connection connection) {
        this.tenant = tenant;
        this.connection = connection;
    }

    /** Ghi mọi dòng của {@code action} cho {@code tenant} trong một transaction. */
    public static void write(UUID tenant, Consumer<RawRows> action) {
        MepPostgres.jdbcAsSuperuser().execute((Connection connection) -> {
            connection.setAutoCommit(false);
            try {
                try (var statement = connection.createStatement()) {
                    statement.execute("set local session_replication_role = replica");
                }
                action.accept(new RawRows(tenant, connection));
                connection.commit();
            } catch (SQLException | RuntimeException e) {
                connection.rollback();
                throw e;
            } finally {
                connection.setAutoCommit(true);
            }
            return null;
        });
    }

    /**
     * Thêm một dòng và trả id của nó.
     *
     * @param columnsAndValues tên cột và giá trị xen kẽ; giá trị chữ cho mọi kiểu đều được, database tự đổi kiểu
     */
    public UUID insert(String table, Object... columnsAndValues) {
        Map<String, Object> values = new LinkedHashMap<>();
        for (int i = 0; i < columnsAndValues.length; i += 2) {
            values.put((String) columnsAndValues[i], columnsAndValues[i + 1]);
        }
        values.putIfAbsent("id", Ids.newId());
        values.put("tenant_id", tenant);
        try {
            List<String> casts = new ArrayList<>();
            Map<String, String> types = required(table, values);
            for (String column : values.keySet()) {
                casts.add("cast(? as " + types.get(column) + ")");
            }
            String sql = "insert into %s (%s) values (%s)"
                    .formatted(table, String.join(", ", values.keySet()), String.join(", ", casts));
            try (PreparedStatement insert = connection.prepareStatement(sql)) {
                int index = 1;
                for (Object value : values.values()) {
                    insert.setString(index++, value == null ? null : value.toString());
                }
                insert.executeUpdate();
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Không ghi được " + table, e);
        }
        return (UUID) values.get("id");
    }

    /** Kiểu của mọi cột; đồng thời điền giá trị cho cột bắt buộc, không có mặc định, mà ca kiểm không nêu. */
    private Map<String, String> required(String table, Map<String, Object> values) throws SQLException {
        Map<String, String> types = new LinkedHashMap<>();
        try (PreparedStatement columns = connection.prepareStatement("""
                select a.attname, format_type(a.atttypid, null) as type, a.attnotnull and not a.atthasdef as required
                from pg_attribute a where a.attrelid = ?::regclass and a.attnum > 0 and not a.attisdropped order by a.attnum
                """)) {
            columns.setString(1, table);
            try (ResultSet rs = columns.executeQuery()) {
                while (rs.next()) {
                    String column = rs.getString("attname");
                    types.put(column, rs.getString("type"));
                    if (rs.getBoolean("required") && !values.containsKey(column)) {
                        values.put(column, filler(rs.getString("type")));
                    }
                }
            }
        }
        if (!types.keySet().containsAll(values.keySet())) {
            throw new IllegalArgumentException("Cột lạ của " + table + ": " + values.keySet());
        }
        return Collections.unmodifiableMap(types);
    }

    private static Object filler(String type) {
        return switch (type) {
            case "uuid" -> Ids.newId();
            case "boolean" -> false;
            case "date" -> "2027-01-01";
            case "timestamp with time zone" -> "2027-01-01T00:00:00Z";
            case "integer", "bigint", "smallint", "numeric" -> 1;
            case "uuid[]" -> "{}";
            // Mã phải duy nhất trong tenant nên không dùng một giá trị cố định.
            default -> "X" + Ids.newId().toString().replace("-", "").substring(20);
        };
    }
}
