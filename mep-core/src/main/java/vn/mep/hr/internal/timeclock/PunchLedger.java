package vn.mep.hr.internal.timeclock;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.hr.internal.timeclock.TimePunch.Source;
import vn.mep.platform.kernel.CursorQuery;
import vn.mep.platform.kernel.Ids;
import vn.mep.platform.kernel.TenantContext;

/** Đọc, ghi {@code hr.time_punch} bằng JDBC: bảng lớn và chỉ thêm. Không kiểm quyền. */
@Component
@Transactional(propagation = Propagation.MANDATORY)
class PunchLedger {

    private static final int BATCH = 500;

    /** {@code holder_id} là người giữ thẻ ở ngày quẹt theo lịch; {@code :zone} là múi giờ của hệ thống. */
    private static final String SELECT = """
            select p.*, coalesce(p.employee_id, c.employee_id) as holder_id
            from hr.time_punch p
            left join hr.time_card c on c.tenant_id = p.tenant_id and c.card_no = p.card_no
                and cast(p.punched_at at time zone :zone as date) between c.valid_from and coalesce(c.valid_to, 'infinity')
            """;

    private static final RowMapper<TimePunch> ROW = (rs, n) -> new TimePunch(
            rs.getObject("id", UUID.class),
            Source.valueOf(rs.getString("source")),
            rs.getObject("time_clock_id", UUID.class),
            rs.getString("card_no"),
            rs.getObject("holder_id", UUID.class),
            rs.getTimestamp("punched_at").toInstant(),
            rs.getString("reason"),
            rs.getTimestamp("created_at").toInstant(),
            rs.getObject("created_by", UUID.class),
            instant(rs, "voided_at"),
            rs.getObject("voided_by", UUID.class),
            rs.getString("void_reason"));

    private final JdbcClient jdbc;
    private final JdbcTemplate template;

    PunchLedger(JdbcClient jdbc, JdbcTemplate template) {
        this.jdbc = jdbc;
        this.template = template;
    }

    /** Một lượt đọc từ tệp. */
    record FilePunch(UUID timeClockId, String cardNo, Instant punchedAt) {}

    /** Ghi các lượt của một tệp; lượt đã có (cùng máy, thẻ, giờ) thì bỏ qua. */
    void addAll(Collection<FilePunch> punches, UUID by, Instant now) {
        UUID tenant = TenantContext.requireTenantId();
        Timestamp at = Timestamp.from(now);
        template.batchUpdate(
                "insert into hr.time_punch (id, tenant_id, source, time_clock_id, card_no, punched_at, created_at, created_by)"
                        + " values (?, ?, 'FILE', ?, ?, ?, ?, ?) on conflict do nothing",
                punches,
                BATCH,
                (PreparedStatement statement, FilePunch punch) -> {
                    statement.setObject(1, Ids.newId());
                    statement.setObject(2, tenant);
                    statement.setObject(3, punch.timeClockId());
                    statement.setString(4, punch.cardNo());
                    statement.setTimestamp(5, Timestamp.from(punch.punchedAt()));
                    statement.setTimestamp(6, at);
                    statement.setObject(7, by);
                });
    }

    UUID addManual(UUID employeeId, Instant punchedAt, String reason, UUID by, Instant now) {
        UUID id = Ids.newId();
        jdbc.sql("""
                        insert into hr.time_punch (id, tenant_id, source, employee_id, punched_at, reason, created_at, created_by)
                        values (:id, :tenant, 'MANUAL', :employee, :at, :reason, :now, :by)
                        """)
                .param("id", id)
                .param("tenant", TenantContext.requireTenantId())
                .param("employee", employeeId)
                .param("at", Timestamp.from(punchedAt))
                .param("reason", reason)
                .param("now", Timestamp.from(now))
                .param("by", by)
                .update();
        return id;
    }

    /** Loại một lượt; {@code false} khi lượt đã bị loại trước đó. */
    boolean markVoided(UUID id, String reason, UUID by, Instant now) {
        return jdbc.sql("""
                                update hr.time_punch set voided_at = :now, voided_by = :by, void_reason = :reason
                                where id = :id and voided_at is null
                                """)
                        .param("id", id)
                        .param("now", Timestamp.from(now))
                        .param("by", by)
                        .param("reason", reason)
                        .update()
                == 1;
    }

    Optional<TimePunch> find(UUID id, String zone) {
        return jdbc.sql(SELECT + "where p.id = :id")
                .param("zone", zone)
                .param("id", id)
                .query(ROW)
                .optional();
    }

    /**
     * Một trang lượt quẹt trong {@code [from, to)}, theo thứ tự ghi vào.
     *
     * @param unmatched chỉ lấy lượt của thẻ chưa gán cho ai ở ngày quẹt
     */
    List<TimePunch> page(
            Instant from, Instant to, @Nullable UUID employeeId, boolean unmatched, CursorQuery cursor, String zone) {
        StringBuilder sql = new StringBuilder(SELECT).append("where p.punched_at >= :from and p.punched_at < :to ");
        if (employeeId != null) {
            sql.append("and coalesce(p.employee_id, c.employee_id) = :employee ");
        }
        if (unmatched) {
            sql.append("and p.employee_id is null and c.employee_id is null ");
        }
        if (cursor.after() != null) {
            sql.append("and p.id > :after ");
        }
        JdbcClient.StatementSpec statement = jdbc.sql(
                        sql.append("order by p.id limit :limit").toString())
                .param("zone", zone)
                .param("from", Timestamp.from(from))
                .param("to", Timestamp.from(to))
                .param("limit", cursor.limitPlusOne().max());
        if (employeeId != null) {
            statement = statement.param("employee", employeeId);
        }
        if (cursor.after() != null) {
            statement = statement.param("after", cursor.after());
        }
        return statement.query(ROW).list();
    }

    /** Lượt chưa bị loại trong {@code [from, to)} của các thẻ, và lượt nhập tay của các nhân viên. */
    List<TimePunch> effective(Collection<UUID> employeeIds, Collection<String> cardNos, Instant from, Instant to) {
        if (employeeIds.isEmpty() || cardNos.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                        select p.*, p.employee_id as holder_id from hr.time_punch p
                        where p.punched_at >= :from and p.punched_at < :to and p.voided_at is null
                          and (p.card_no in (:cards) or p.employee_id in (:employees))
                        """)
                .param("from", Timestamp.from(from))
                .param("to", Timestamp.from(to))
                .param("cards", cardNos)
                .param("employees", employeeIds)
                .query(ROW)
                .list();
    }

    /** Lượt trong {@code [from, to)} mà {@code user} đã bổ sung hoặc đã loại. */
    List<TimePunch> touchedBy(UUID user, Instant from, Instant to) {
        return jdbc.sql("""
                        select p.*, p.employee_id as holder_id from hr.time_punch p
                        where p.punched_at >= :from and p.punched_at < :to
                          and ((p.source = 'MANUAL' and p.created_by = :user) or p.voided_by = :user)
                        """)
                .param("from", Timestamp.from(from))
                .param("to", Timestamp.from(to))
                .param("user", user)
                .query(ROW)
                .list();
    }

    /** Nhân viên từng giữ một thẻ ở ít nhất một trong các ngày. */
    Set<UUID> holders(String cardNo, LocalDate from, LocalDate to) {
        return Set.copyOf(jdbc.sql("""
                        select distinct employee_id from hr.time_card
                        where card_no = :card and valid_from <= :to and coalesce(valid_to, 'infinity') >= :from
                        """)
                .param("card", cardNo)
                .param("from", from)
                .param("to", to)
                .query(UUID.class)
                .list());
    }

    private static @Nullable Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
