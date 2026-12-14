package vn.mep.accounting.internal.gl;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Tài khoản hạch toán được (ADR 0032): tài khoản chi tiết của tenant đang dùng và chưa có con, hoặc tài khoản lá của danh mục TT99
 * mà tenant chưa mở tài khoản chi tiết dưới nó; chính nó và chuỗi cha trong danh mục còn hiệu lực tại ngày hạch toán
 * ({@code effective_from}/{@code effective_to}, ADR 0029). Người gọi giữ khóa chia sẻ {@code AccountingLocks.ACCOUNT_TREE} để
 * kết quả không đổi tới lúc commit. Chạy trong transaction của người gọi.
 */
@Component
class LedgerAccounts {

    /** Tài khoản đã chuẩn hóa: số hiệu như đã lưu (đúng hoa thường) và tài khoản cấp 1 chứa nó. */
    record Postable(String code, String systemCode) {}

    /** Kết quả tra: {@code account} khi hạch toán được, không thì {@code problem} nói vì sao (tiếng Việt). */
    record Resolution(@Nullable Postable account, @Nullable String problem) {

        static Resolution ok(String code, String systemCode) {
            return new Resolution(new Postable(code, systemCode), null);
        }

        static Resolution fail(String problem) {
            return new Resolution(null, problem);
        }
    }

    private record DetailRow(UUID id, String code, String catalogCode, String status, boolean hasChildren) {}

    private record CatalogRow(
            String code,
            int level,
            LocalDate effectiveFrom,
            @Nullable LocalDate effectiveTo) {}

    private final JdbcClient jdbc;

    LedgerAccounts(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Resolution resolve(String accountCode, LocalDate on) {
        String code = accountCode.strip();
        Optional<DetailRow> detail = jdbc.sql("""
                        select a.id, a.code, a.catalog_code, a.status,
                               exists (select 1 from acc.account c where c.parent_id = a.id) as has_children
                        from acc.account a
                        where lower(a.code) = lower(:code)
                        """)
                .param("code", code)
                .query((rs, row) -> new DetailRow(
                        rs.getObject("id", UUID.class),
                        rs.getString("code"),
                        rs.getString("catalog_code"),
                        rs.getString("status"),
                        rs.getBoolean("has_children")))
                .optional();
        if (detail.isPresent()) {
            DetailRow account = detail.get();
            if (!"ACTIVE".equals(account.status())) {
                return Resolution.fail("Tài khoản \"" + account.code() + "\" đã ngừng dùng.");
            }
            if (account.hasChildren()) {
                return Resolution.fail("Tài khoản \"" + account.code()
                        + "\" là tài khoản tổng hợp (có tài khoản con); hạch toán vào tài khoản con của nó.");
            }
            return effectiveChain(account.catalogCode(), on)
                    .map(problem -> Resolution.fail("Tài khoản \"" + account.code() + "\": " + problem))
                    .orElseGet(() -> Resolution.ok(account.code(), systemCodeOf(account.catalogCode())));
        }
        List<CatalogRow> chain = chain(code);
        if (chain.isEmpty()) {
            return Resolution.fail(
                    "Không có tài khoản \"" + code + "\" trong danh mục TT99 hay tài khoản chi tiết của doanh nghiệp.");
        }
        Boolean summary = jdbc.sql("""
                        select exists (select 1 from acc.system_account where parent_code = :code)
                            or exists (select 1 from acc.account where catalog_code = :code)
                        """).param("code", code).query(Boolean.class).single();
        if (summary) {
            return Resolution.fail(
                    "Tài khoản \"" + code
                            + "\" là tài khoản tổng hợp (có tài khoản cấp dưới hoặc tài khoản chi tiết); hạch toán vào tài khoản cấp dưới.");
        }
        return problemOf(chain, on)
                .map(problem -> Resolution.fail("Tài khoản \"" + code + "\": " + problem))
                .orElseGet(() -> Resolution.ok(code, chain.get(0).code()));
    }

    private Optional<String> effectiveChain(String catalogCode, LocalDate on) {
        return problemOf(chain(catalogCode), on);
    }

    private String systemCodeOf(String catalogCode) {
        return chain(catalogCode).get(0).code();
    }

    /** Chuỗi từ tài khoản cấp 1 xuống {@code code} trong danh mục; rỗng nếu không có. */
    private List<CatalogRow> chain(String code) {
        return jdbc.sql("""
                        with recursive up as (
                            select code, parent_code, account_level, effective_from, effective_to
                            from acc.system_account where code = :code
                            union all
                            select s.code, s.parent_code, s.account_level, s.effective_from, s.effective_to
                            from acc.system_account s join up on s.code = up.parent_code)
                        select code, account_level, effective_from, effective_to from up order by account_level
                        """)
                .param("code", code)
                .query((rs, row) -> new CatalogRow(
                        rs.getString("code"),
                        rs.getInt("account_level"),
                        rs.getObject("effective_from", LocalDate.class),
                        rs.getObject("effective_to", LocalDate.class)))
                .list();
    }

    private static Optional<String> problemOf(List<CatalogRow> chain, LocalDate on) {
        for (CatalogRow row : chain) {
            if (on.isBefore(row.effectiveFrom())) {
                return Optional.of("tài khoản danh mục \"" + row.code() + "\" chỉ có hiệu lực từ ngày "
                        + row.effectiveFrom() + ".");
            }
            LocalDate effectiveTo = row.effectiveTo();
            if (effectiveTo != null && on.isAfter(effectiveTo)) {
                return Optional.of(
                        "tài khoản danh mục \"" + row.code() + "\" đã hết hiệu lực từ sau ngày " + effectiveTo + ".");
            }
        }
        return Optional.empty();
    }
}
