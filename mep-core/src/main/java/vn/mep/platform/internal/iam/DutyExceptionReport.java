package vn.mep.platform.internal.iam;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Báo cáo hậu kiểm các lần xác nhận ngoại lệ tách nhiệm lúc giao vai trò ({@code plt.duty_exception}, mục 10.3). Chỉ đọc, cùng quyền
 * với báo cáo ngoại lệ lúc duyệt chứng từ.
 */
@Service
public class DutyExceptionReport {

    private static final Map<String, DutyPair> PAIRS =
            DutyPairs.ALL.stream().collect(Collectors.toMap(DutyPair::code, Function.identity()));

    private final JdbcClient jdbc;

    DutyExceptionReport(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Một lần xác nhận.
     *
     * @param userId người giữ cả hai phía của cặp
     * @param pairTitle tên cặp việc; là mã khi cặp không còn trong danh sách
     * @param active lần giao vai trò làm phát sinh ngoại lệ còn đó, nên ngoại lệ còn tác dụng
     */
    public record DutyExceptionEntry(
            UUID id,
            UUID userId,
            String pairCode,
            String pairTitle,
            String reason,
            UUID approvedBy,
            Instant approvedAt,
            boolean active) {}

    /** Lọc theo khoảng thời gian xác nhận {@code [from, to)} và người được giao; mặc định mới nhất trước. */
    @PreAuthorize("hasAuthority('platform.separation-exception:read')")
    @Transactional(readOnly = true)
    public Page<DutyExceptionEntry> page(
            @Nullable Instant from, @Nullable Instant to, @Nullable UUID userId, Pageable pageable) {
        String where = """
                 where (cast(:from as timestamptz) is null or e.approved_at >= :from)
                   and (cast(:to as timestamptz) is null or e.approved_at < :to)
                   and (cast(:user as uuid) is null or e.user_id = :user)
                """;
        Timestamp fromTs = from == null ? null : Timestamp.from(from);
        Timestamp toTs = to == null ? null : Timestamp.from(to);
        long total = jdbc.sql("select count(*) from plt.duty_exception e" + where)
                .param("from", fromTs)
                .param("to", toTs)
                .param("user", userId)
                .query(Long.class)
                .single();
        Sort.Order order = pageable.getSort().getOrderFor("approvedAt");
        String direction = order != null && order.isAscending() ? "asc" : "desc";
        List<DutyExceptionEntry> rows = jdbc.sql(
                        """
                        select e.id, e.user_id, e.pair_code, e.reason, e.approved_by, e.approved_at,
                               exists (select 1 from plt.user_role ur where ur.id = e.user_role_id) as active
                          from plt.duty_exception e
                        """ + where + " order by e.approved_at " + direction + ", e.id " + direction
                                + " limit :limit offset :offset")
                .param("from", fromTs)
                .param("to", toTs)
                .param("user", userId)
                .param("limit", pageable.getPageSize())
                .param("offset", pageable.getOffset())
                .query((rs, row) -> {
                    String code = rs.getString("pair_code");
                    DutyPair pair = PAIRS.get(code);
                    return new DutyExceptionEntry(
                            rs.getObject("id", UUID.class),
                            rs.getObject("user_id", UUID.class),
                            code,
                            pair == null ? code : pair.title(),
                            rs.getString("reason"),
                            rs.getObject("approved_by", UUID.class),
                            rs.getTimestamp("approved_at").toInstant(),
                            rs.getBoolean("active"));
                })
                .list();
        return new PageImpl<>(rows, pageable, total);
    }
}
