package vn.mep.accounting.internal;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import vn.mep.platform.kernel.TenantContext;

/**
 * Khóa advisory theo tenant của kế toán, giữ tới hết transaction ({@code pg_advisory_xact_lock}). Khóa theo cặp (tài nguyên,
 * tenant) nên hai tenant không chặn nhau.
 * <ul>
 *   <li>{@value #ACCOUNT_TREE}: cây tài khoản. Mở và ngừng dùng tài khoản giữ khóa <b>độc quyền</b>; ghi sổ giữ khóa
 *       <b>chia sẻ</b>, nên "tài khoản hạch toán được" (chưa có con, đang dùng) không đổi giữa lúc ghi sổ kiểm và lúc commit,
 *       còn các lần ghi sổ không chặn nhau (ADR 0032);</li>
 *   <li>{@value #FISCAL_PERIODS}: mở năm, khóa và mở lại kỳ xếp hàng ở đây (độc quyền).</li>
 *   <li>Khóa theo từng bản ghi ({@link #exclusiveRecord}, ví dụ đối tượng công nợ của ADR 0034): khóa 64 bit, không gian khóa
 *       riêng với hai khóa trên (PostgreSQL tách khóa một số {@code bigint} và khóa cặp hai số), nên trùng băm của một đối tượng
 *       không bao giờ chặn cây tài khoản hay kỳ.</li>
 * </ul>
 * <b>Thứ tự lấy khóa</b> trong một transaction: {@value #ACCOUNT_TREE} (chia sẻ khi ghi sổ, độc quyền khi mở tài khoản) → kỳ
 * kế toán ({@code FOR SHARE}) → khóa bản ghi (xếp theo id) → dòng ({@code FOR UPDATE}). Thao tác nào sẽ gọi
 * {@code GeneralLedger.post} thì không được giữ khóa bản ghi trước đó: người ghi sổ khác giữ cây chia sẻ và chờ bản ghi, người
 * mở tài khoản chờ cây độc quyền sau họ, nên lấy cây sau khóa bản ghi là vòng chờ (deadlock {@code 40P01}). Muốn kiểm số dưới
 * khóa bản ghi trước khi ghi sổ thì lấy {@value #ACCOUNT_TREE} chia sẻ trước.
 * <p>
 * Phải gọi trong transaction đang chạy.
 */
@Component
public class AccountingLocks {

    /** Cây tài khoản của tenant (ADR 0029, ADR 0032). */
    public static final String ACCOUNT_TREE = "acc.account";

    /** Kỳ kế toán của tenant (ADR 0032). */
    public static final String FISCAL_PERIODS = "acc.fiscal_period";

    private final JdbcClient jdbc;

    AccountingLocks(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Khóa độc quyền tài nguyên {@code resource} của tenant hiện tại. */
    public void exclusive(String resource) {
        lock("select pg_advisory_xact_lock(hashtext(:resource), hashtext(cast(:tenant as text)))", resource);
    }

    /**
     * Khóa độc quyền một bản ghi {@code resource} (ví dụ {@code acc.open_item:<id đối tượng>}) của tenant hiện tại, ở không gian
     * khóa 64 bit riêng ({@code hashtextextended}); gọi theo thứ tự id khi khóa nhiều bản ghi.
     */
    public void exclusiveRecord(String resource) {
        lock("select pg_advisory_xact_lock(hashtextextended(:resource || ':' || cast(:tenant as text), 0))", resource);
    }

    /** Khóa chia sẻ tài nguyên {@code resource} của tenant hiện tại: nhiều người cùng giữ được, chờ người giữ khóa độc quyền. */
    public void shared(String resource) {
        lock("select pg_advisory_xact_lock_shared(hashtext(:resource), hashtext(cast(:tenant as text)))", resource);
    }

    private void lock(String sql, String resource) {
        jdbc.sql(sql)
                .param("resource", resource)
                .param("tenant", TenantContext.requireTenantId())
                .query(resultSet -> {});
    }
}
