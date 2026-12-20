package vn.mep.accounting.internal.voucher;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.UUID;
import vn.mep.platform.kernel.TenantContext;
import vn.mep.testsupport.MepPostgres;

/**
 * Dữ liệu dựng sẵn cho test sổ cái và phiếu kế toán (ADR 0032): tài khoản danh mục thử ({@code source_doc = 'test'}, số hiệu 98x,
 * bị {@code SystemAccountCatalogIT} loại) và khách hàng đang dùng. Ghi bằng {@code mep_owner}; bảng có RLS thì đặt
 * {@code app.tenant_id} trong transaction.
 */
final class LedgerTestData {

    /** Tài khoản lá hạch toán được. */
    static final String DEBIT_ACCOUNT = "981";

    /** Tài khoản lá hạch toán được, dùng làm bên Có. */
    static final String CREDIT_ACCOUNT = "982";

    /** Tài khoản tổng hợp của danh mục (có con {@code 9831}). */
    static final String SUMMARY_ACCOUNT = "983";

    /** Tài khoản lá hết hiệu lực sau ngày 31/03/2026. */
    static final String EXPIRED_ACCOUNT = "984";

    /** Tài khoản lá để mở tài khoản chi tiết trong test. */
    static final String DETAIL_PARENT = "985";

    private LedgerTestData() {}

    static void seedCatalog() {
        MepPostgres.jdbcAs(MepPostgres.OWNER).update("""
                insert into acc.system_account (id, code, name, account_level, parent_code, source_doc, effective_from,
                                                effective_to, created_at, created_by) values
                  (gen_random_uuid(), '981', 'Thử sổ cái Nợ', 1, null, 'test', date '2000-01-01', null, now(), gen_random_uuid()),
                  (gen_random_uuid(), '982', 'Thử sổ cái Có', 1, null, 'test', date '2000-01-01', null, now(), gen_random_uuid()),
                  (gen_random_uuid(), '983', 'Thử sổ cái tổng hợp', 1, null, 'test', date '2000-01-01', null, now(), gen_random_uuid()),
                  (gen_random_uuid(), '9831', 'Thử sổ cái con', 2, '983', 'test', date '2000-01-01', null, now(), gen_random_uuid()),
                  (gen_random_uuid(), '984', 'Thử sổ cái hết hiệu lực', 1, null, 'test', date '2000-01-01', date '2026-03-31', now(), gen_random_uuid()),
                  (gen_random_uuid(), '985', 'Thử sổ cái chi tiết', 1, null, 'test', date '2000-01-01', null, now(), gen_random_uuid())
                on conflict (code) do nothing
                """);
    }

    /** Khách hàng {@code status} ({@code ACTIVE} hoặc {@code INACTIVE}) của {@code tenant}, đã duyệt. */
    static UUID customer(UUID tenant, String status) {
        UUID id = UUID.randomUUID();
        MepPostgres.jdbcAs(MepPostgres.OWNER).execute((Connection connection) -> {
            connection.setAutoCommit(false);
            try {
                try (PreparedStatement setTenant =
                        connection.prepareStatement("select set_config('app.tenant_id', ?, true)")) {
                    setTenant.setString(1, tenant.toString());
                    setTenant.execute();
                }
                try (PreparedStatement insert = connection.prepareStatement("""
                        insert into md.customer (id, tenant_id, code, name, credit_limit, payment_term_days, status,
                                                 approved_by, approved_at, draft_editors, version, created_at, created_by,
                                                 updated_at, updated_by)
                        values (?, ?, ?, 'Khách thử sổ cái', 0, 30, ?, ?, now(), '{}', 0, now(), ?, now(), ?)
                        """)) {
                    insert.setObject(1, id);
                    insert.setObject(2, tenant);
                    insert.setString(3, "KH-" + id.toString().replace("-", "").substring(0, 20));
                    insert.setString(4, status);
                    insert.setObject(5, UUID.randomUUID());
                    insert.setObject(6, TenantContext.SYSTEM_USER_ID);
                    insert.setObject(7, TenantContext.SYSTEM_USER_ID);
                    insert.executeUpdate();
                }
                connection.commit();
            } catch (SQLException | RuntimeException e) {
                connection.rollback();
                throw e;
            } finally {
                connection.setAutoCommit(true);
            }
            return null;
        });
        return id;
    }

    /** Đổi trạng thái khách hàng bằng role chủ bảng (giả lập ngừng dùng sau khi đã ghi sổ) và commit. */
    static void customerStatus(UUID tenant, UUID id, String status) {
        MepPostgres.jdbcAs(MepPostgres.OWNER).execute((Connection connection) -> {
            connection.setAutoCommit(false);
            try {
                try (PreparedStatement setTenant =
                        connection.prepareStatement("select set_config('app.tenant_id', ?, true)")) {
                    setTenant.setString(1, tenant.toString());
                    setTenant.execute();
                }
                try (PreparedStatement update =
                        connection.prepareStatement("update md.customer set status = ? where id = ?")) {
                    update.setString(1, status);
                    update.setObject(2, id);
                    if (update.executeUpdate() != 1) {
                        throw new IllegalStateException("Không có khách hàng " + id);
                    }
                }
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

    /** Ngoại tệ {@code code} ({@code status} {@code ACTIVE} hoặc {@code INACTIVE}) của {@code tenant}. */
    static void currency(UUID tenant, String code, int minorUnits, String status) {
        MepPostgres.jdbcAs(MepPostgres.OWNER).execute((Connection connection) -> {
            connection.setAutoCommit(false);
            try {
                try (PreparedStatement setTenant =
                        connection.prepareStatement("select set_config('app.tenant_id', ?, true)")) {
                    setTenant.setString(1, tenant.toString());
                    setTenant.execute();
                }
                try (PreparedStatement insert = connection.prepareStatement("""
                        insert into md.currency (id, tenant_id, code, name, minor_units, status, version, created_at,
                                                 created_by, updated_at, updated_by)
                        values (?, ?, ?, 'Ngoại tệ thử', ?, ?, 0, now(), ?, now(), ?)
                        on conflict (tenant_id, code) do update set status = excluded.status
                        """)) {
                    insert.setObject(1, UUID.randomUUID());
                    insert.setObject(2, tenant);
                    insert.setString(3, code);
                    insert.setInt(4, minorUnits);
                    insert.setString(5, status);
                    insert.setObject(6, TenantContext.SYSTEM_USER_ID);
                    insert.setObject(7, TenantContext.SYSTEM_USER_ID);
                    insert.executeUpdate();
                }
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
}
