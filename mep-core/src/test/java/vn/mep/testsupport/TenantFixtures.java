package vn.mep.testsupport;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.UUID;
import java.util.function.Supplier;
import vn.mep.platform.kernel.TenantContext;

/**
 * Hai tenant và hai người dùng cố định cho test cách ly, cùng hàm chạy một đoạn code dưới tenant đó.
 * Giá trị là UUID v7 giả (tiền tố {@code 0193a000-…-7000}) để dễ nhận ra trong log và trong bảng.
 */
public final class TenantFixtures {

    public static final UUID TENANT_A = UUID.fromString("0193a000-0000-7000-8000-00000000000a");
    public static final UUID TENANT_B = UUID.fromString("0193a000-0000-7000-8000-00000000000b");
    public static final UUID USER_A = UUID.fromString("0193a000-0000-7000-8000-0000000000a1");
    public static final UUID USER_B = UUID.fromString("0193a000-0000-7000-8000-0000000000b1");

    private TenantFixtures() {}

    /**
     * Tenant mới (UUID ngẫu nhiên) đã đăng ký ở {@code plt.tenant} và đánh dấu khởi tạo xong, cho test cần một tenant riêng đi
     * qua chuỗi filter web (tenant chưa đăng ký bị từ chối 403, ADR 0021). Ghi bằng {@code mep_owner} trong một transaction có
     * {@code app.tenant_id} (FORCE RLS áp cả chủ bảng, ADR 0011), nên không qua hàm đăng ký và không cần quyền vận hành.
     */
    public static UUID newTenant() {
        UUID id = UUID.randomUUID();
        MepPostgres.jdbcAs(MepPostgres.OWNER).execute((java.sql.Connection connection) -> {
            connection.setAutoCommit(false);
            try {
                try (PreparedStatement setTenant =
                        connection.prepareStatement("select set_config('app.tenant_id', ?, true)")) {
                    setTenant.setString(1, id.toString());
                    setTenant.execute();
                }
                try (PreparedStatement insert = connection.prepareStatement("""
                        insert into plt.tenant (id, tenant_id, code, name, status, plan_code, version, created_at, created_by,
                                                updated_at, updated_by, provisioned_at)
                        values (?, ?, ?, ?, 'ACTIVE', 'STANDARD', 0, now(), ?, now(), ?, now())
                        """)) {
                    insert.setObject(1, id);
                    insert.setObject(2, id);
                    insert.setString(3, "test-" + id.toString().replace("-", "").substring(0, 20));
                    insert.setString(4, "Tenant test " + id);
                    insert.setObject(5, TenantContext.SYSTEM_USER_ID);
                    insert.setObject(6, TenantContext.SYSTEM_USER_ID);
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

    /**
     * Đơn vị tổ chức {@code id} (pháp nhân, đang dùng) của {@code tenant}, tạo nếu chưa có (chạy lại không lỗi), cho test giao
     * vai trò theo phạm vi đơn vị: {@code AccessService} từ chối đơn vị không có thật (ADR 0028). Ghi bằng {@code mep_owner}
     * trong transaction có {@code app.tenant_id}, như {@link #newTenant()}.
     */
    public static UUID ensureOrgUnit(UUID tenant, UUID id) {
        MepPostgres.jdbcAs(MepPostgres.OWNER).execute((java.sql.Connection connection) -> {
            connection.setAutoCommit(false);
            try {
                try (PreparedStatement setTenant =
                        connection.prepareStatement("select set_config('app.tenant_id', ?, true)")) {
                    setTenant.setString(1, tenant.toString());
                    setTenant.execute();
                }
                try (PreparedStatement insert = connection.prepareStatement("""
                        insert into md.org_unit (id, tenant_id, code, name, unit_type, status, version, created_at, created_by,
                                                 updated_at, updated_by)
                        values (?, ?, ?, ?, 'LEGAL_ENTITY', 'ACTIVE', 0, now(), ?, now(), ?)
                        on conflict (id) do nothing
                        """)) {
                    insert.setObject(1, id);
                    insert.setObject(2, tenant);
                    insert.setString(3, "DV-" + id.toString().replace("-", "").substring(0, 20));
                    insert.setString(4, "Đơn vị test " + id);
                    insert.setObject(5, TenantContext.SYSTEM_USER_ID);
                    insert.setObject(6, TenantContext.SYSTEM_USER_ID);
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

    /** Một chi nhánh mới nằm ngay dưới {@code parent}, cho test phạm vi đơn vị (ADR 0074); {@code parent} tạo nếu chưa có. */
    public static UUID newBranch(UUID tenant, UUID parent) {
        ensureOrgUnit(tenant, parent);
        UUID id = ensureOrgUnit(tenant, UUID.randomUUID());
        MepPostgres.jdbcAs(MepPostgres.OWNER).execute((java.sql.Connection connection) -> {
            connection.setAutoCommit(false);
            try (PreparedStatement setTenant =
                            connection.prepareStatement("select set_config('app.tenant_id', ?, true)");
                    PreparedStatement update = connection.prepareStatement(
                            "update md.org_unit set parent_id = ?, unit_type = 'BRANCH' where id = ?")) {
                setTenant.setString(1, tenant.toString());
                setTenant.execute();
                update.setObject(1, parent);
                update.setObject(2, id);
                if (update.executeUpdate() != 1) {
                    throw new IllegalStateException("Đơn vị " + id + " không thuộc tenant " + tenant);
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

    /** Chạy {@code action} dưới tenant đã cho; người dùng là {@link #USER_A}/{@link #USER_B} theo tenant, còn lại là hệ thống. */
    public static <T> T asTenant(UUID tenantId, Supplier<T> action) {
        return TenantContext.callAs(tenantId, userOf(tenantId), action);
    }

    /** Như {@link #asTenant} cho đoạn code không trả giá trị. */
    public static void runAsTenant(UUID tenantId, Runnable action) {
        TenantContext.runAs(tenantId, userOf(tenantId), action);
    }

    private static UUID userOf(UUID tenantId) {
        if (TENANT_A.equals(tenantId)) {
            return USER_A;
        }
        if (TENANT_B.equals(tenantId)) {
            return USER_B;
        }
        return TenantContext.SYSTEM_USER_ID;
    }
}
