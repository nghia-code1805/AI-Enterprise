package vn.mep.platform.internal.legalparam;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import vn.mep.platform.LegalParamValue;
import vn.mep.platform.LegalParamValue.Unit;
import vn.mep.platform.kernel.Ids;
import vn.mep.platform.kernel.TenantContext;

/**
 * Đọc {@code plt.legal_param} và thêm dòng qua hàm {@code plt.add_legal_param} (ADR 0027). Bảng dùng chung mọi tenant, không
 * có RLS nên đọc được ở mọi nơi (kể cả ngoài transaction); ứng dụng không có quyền ghi trực tiếp, hàm ghi chỉ chạy ngoài phạm vi
 * tenant.
 * <p>
 * <b>Quy tắc tra:</b> trong các dòng của cùng (khóa, vùng) có {@code effective_from} không quá ngày tra, lấy dòng có
 * {@code effective_from} lớn nhất, hòa thì {@code seq} lớn nhất; dòng đó chỉ dùng được nếu chưa quá {@code effective_to}. Chọn
 * dòng mới nhất trước rồi mới xét hạn, nếu không dòng cũ chưa có hạn sẽ "sống lại" sau khi dòng thay nó hết hạn.
 */
@Repository
class LegalParamRepository {

    private static final String COLUMNS =
            "param_key, region, value, unit, effective_from, effective_to, source_doc, id, seq, actor, created_at";

    private final JdbcClient jdbc;
    private final Clock clock;

    LegalParamRepository(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Tham số hiệu lực của (khóa, vùng) ở ngày {@code on}; rỗng khi chưa có hoặc đã hết hạn. */
    Optional<LegalParamValue> find(String key, @Nullable String region, LocalDate on) {
        return jdbc.sql("select " + COLUMNS + """
                         from (
                           select * from plt.legal_param
                           where param_key = :key and coalesce(region, '') = coalesce(cast(:region as text), '')
                             and effective_from <= :on
                           order by effective_from desc, seq desc
                           limit 1) p
                         where p.effective_to is null or p.effective_to >= :on
                        """)
                .param("key", key)
                .param("region", region)
                .param("on", on)
                .query((rs, row) -> entry(rs).value())
                .optional();
    }

    /** Mọi tham số có hiệu lực ở ngày {@code on}, một dòng cho mỗi (khóa, vùng), theo khóa rồi vùng. */
    List<LegalParamValue> inForce(LocalDate on) {
        return jdbc.sql("select " + COLUMNS + """
                         from (
                           select distinct on (param_key, coalesce(region, '')) *
                           from plt.legal_param
                           where effective_from <= :on
                           order by param_key, coalesce(region, ''), effective_from desc, seq desc) p
                         where p.effective_to is null or p.effective_to >= :on
                         order by p.param_key, p.region nulls first
                        """)
                .param("on", on)
                .query((rs, row) -> entry(rs).value())
                .list();
    }

    /** Mọi dòng đã ghi của một khóa (và vùng nếu nêu), từ ngày hiệu lực mới đến cũ, hòa thì dòng ghi sau trước. */
    List<LegalParamEntry> history(String key, @Nullable String region) {
        return jdbc.sql("select " + COLUMNS + """
                         from plt.legal_param
                         where param_key = :key
                           and (cast(:region as text) is null or coalesce(region, '') = cast(:region as text))
                         order by region nulls first, effective_from desc, seq desc
                        """)
                .param("key", key)
                .param("region", region)
                .query((rs, row) -> entry(rs))
                .list();
    }

    /** Đơn vị của dòng ghi gần nhất của khóa (mọi vùng); rỗng khi khóa chưa có dòng nào. */
    Optional<Unit> unitOf(String key) {
        return jdbc.sql("select unit from plt.legal_param where param_key = :key order by seq desc limit 1")
                .param("key", key)
                .query((rs, row) -> Unit.valueOf(rs.getString("unit")))
                .optional();
    }

    /** Thêm một dòng bằng hàm {@code plt.add_legal_param}; trả id. Chỉ gọi ngoài transaction của tenant. */
    UUID add(
            String key,
            @Nullable String region,
            BigDecimal value,
            Unit unit,
            LocalDate effectiveFrom,
            @Nullable LocalDate effectiveTo,
            String sourceDoc,
            String actor) {
        return jdbc.sql("""
                        select plt.add_legal_param(:id, :key, cast(:region as text), :value, :unit, :from,
                            cast(:to as date), :source, :actor, :by, :now)
                        """)
                .param("id", Ids.newId())
                .param("key", key)
                .param("region", region)
                .param("value", value)
                .param("unit", unit.name())
                .param("from", effectiveFrom)
                .param("to", effectiveTo)
                .param("source", sourceDoc)
                .param("actor", actor)
                .param("by", TenantContext.SYSTEM_USER_ID)
                .param("now", Timestamp.from(clock.instant()))
                .query(UUID.class)
                .single();
    }

    private static LegalParamEntry entry(ResultSet rs) throws SQLException {
        LegalParamValue value = new LegalParamValue(
                rs.getString("param_key"),
                rs.getString("region"),
                normalize(rs.getBigDecimal("value")),
                Unit.valueOf(rs.getString("unit")),
                rs.getObject("effective_from", LocalDate.class),
                rs.getObject("effective_to", LocalDate.class),
                rs.getString("source_doc"));
        return new LegalParamEntry(
                value,
                rs.getObject("id", UUID.class),
                rs.getLong("seq"),
                rs.getString("actor"),
                rs.getTimestamp("created_at").toInstant());
    }

    /** Bỏ chữ số 0 thừa ở cuối ({@code 8.000000} thành {@code 8}), không bao giờ ra dạng khoa học ({@code 1E+1}). */
    static BigDecimal normalize(BigDecimal value) {
        BigDecimal stripped = value.stripTrailingZeros();
        return stripped.scale() < 0 ? stripped.setScale(0) : stripped;
    }
}
