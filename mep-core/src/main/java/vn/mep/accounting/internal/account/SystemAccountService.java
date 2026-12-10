package vn.mep.accounting.internal.account;

import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

/**
 * Danh mục tài khoản kế toán TT99 {@code acc.system_account} (ADR 0029): bảng dùng chung mọi tenant, không có RLS, ứng dụng chỉ đọc.
 * Không {@code @Transactional}: mỗi lời gọi là một câu lệnh đọc.
 */
@Service
public class SystemAccountService {

    /** Một tài khoản của danh mục. */
    public record SystemAccount(
            String code, String name, int level, @Nullable String parentCode) {}

    private final JdbcClient jdbc;

    SystemAccountService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Danh mục theo số hiệu; {@code level} lọc theo cấp (1 là 71 tài khoản cấp 1), null là mọi cấp. */
    @PreAuthorize("hasAuthority('accounting.account:read')")
    public List<SystemAccount> list(@Nullable Integer level) {
        return jdbc.sql("""
                        select code, name, account_level, parent_code from acc.system_account
                        where cast(:level as integer) is null or account_level = cast(:level as integer)
                        order by code
                        """)
                .param("level", level)
                .query((rs, row) -> new SystemAccount(
                        rs.getString("code"),
                        rs.getString("name"),
                        rs.getInt("account_level"),
                        rs.getString("parent_code")))
                .list();
    }
}
