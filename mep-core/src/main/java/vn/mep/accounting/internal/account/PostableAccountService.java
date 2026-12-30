package vn.mep.accounting.internal.account;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.TextSearch;

/**
 * Tìm tài khoản hạch toán được, gộp danh mục TT99 và tài khoản chi tiết của doanh nghiệp, cho ô chọn tài khoản. Cùng luật với
 * {@code gl.LedgerAccounts}: tài khoản chi tiết đang dùng chưa có con, hoặc tài khoản lá của danh mục chưa có tài khoản chi tiết; chuỗi
 * danh mục còn hiệu lực ở ngày hỏi. Đây chỉ là gợi ý: lúc ghi sổ {@code GeneralLedger} kiểm lại.
 */
@Service
public class PostableAccountService {

    /** Số tài khoản tối đa mỗi lần hỏi. */
    static final int MAX_RESULTS = 50;

    private static final Pattern PREFIX = Pattern.compile("^[0-9]{1,10}$");

    private final JdbcClient jdbc;
    private final Clock clock;

    PostableAccountService(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** {@code detail}: tài khoản chi tiết do doanh nghiệp mở, không phải của danh mục. */
    public record PostableAccount(String code, String name, boolean detail) {}

    /** {@code more}: còn tài khoản khớp nữa, người dùng gõ thêm để thu hẹp. */
    public record PostableAccounts(List<PostableAccount> items, boolean more) {}

    /**
     * Số hiệu bắt đầu bằng chữ đã gõ đứng trước, rồi theo số hiệu.
     *
     * @param q        tìm theo số hiệu và tên; trống là mọi tài khoản
     * @param prefixes chỉ lấy số hiệu bắt đầu bằng một trong các đầu số này; rỗng là không lọc
     * @param on       ngày hạch toán; trống là hôm nay
     * @throws BusinessException {@code INVALID_PARAMETER} khi đầu số không phải chữ số
     */
    @PreAuthorize("hasAuthority('accounting.account:read')")
    @Transactional(readOnly = true)
    public PostableAccounts search(@Nullable String q, List<String> prefixes, @Nullable LocalDate on) {
        for (String prefix : prefixes) {
            if (!PREFIX.matcher(prefix).matches()) {
                throw new BusinessException(
                        CommonErrorCode.INVALID_PARAMETER,
                        "Đầu số hiệu tài khoản chỉ gồm chữ số.",
                        List.of(new FieldViolation("prefixes", "Đầu số hiệu tài khoản chỉ gồm chữ số.")));
            }
        }
        List<PostableAccount> found = jdbc.sql("""
                        with recursive valid as (
                            select code from acc.system_account
                            where parent_code is null and effective_from <= :on and (effective_to is null or effective_to >= :on)
                            union all
                            select s.code from acc.system_account s join valid v on s.parent_code = v.code
                            where s.effective_from <= :on and (s.effective_to is null or s.effective_to >= :on)),
                        postable as (
                            select a.code, a.name, true as detail
                            from acc.account a join valid v on v.code = a.catalog_code
                            where a.status = 'ACTIVE' and not exists (select 1 from acc.account c where c.parent_id = a.id)
                            union all
                            select s.code, s.name, false
                            from acc.system_account s join valid v on v.code = s.code
                            where not exists (select 1 from acc.system_account c where c.parent_code = s.code)
                              and not exists (select 1 from acc.account a where a.catalog_code = s.code))
                        select code, name, detail from postable p
                        where (cardinality(:prefixes::text[]) = 0
                               or exists (select 1 from unnest(:prefixes::text[]) x where starts_with(p.code, x)))
                          and plt.fold(p.code || ' ' || p.name)
                              like all (array(select plt.fold(w) from unnest(:words::text[]) w))
                        order by starts_with(lower(p.code), lower(:typed)) desc, p.code
                        limit :limit
                        """)
                .param("on", on == null ? LocalDate.now(clock) : on)
                .param("prefixes", prefixes.toArray(String[]::new))
                .param("words", TextSearch.of(q).patterns())
                .param("typed", q == null ? "" : q.strip())
                .param("limit", MAX_RESULTS + 1)
                .query((rs, row) ->
                        new PostableAccount(rs.getString("code"), rs.getString("name"), rs.getBoolean("detail")))
                .list();
        return found.size() > MAX_RESULTS
                ? new PostableAccounts(found.subList(0, MAX_RESULTS), true)
                : new PostableAccounts(found, false);
    }
}
