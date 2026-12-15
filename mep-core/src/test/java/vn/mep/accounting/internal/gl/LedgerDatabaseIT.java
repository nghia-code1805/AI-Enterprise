package vn.mep.accounting.internal.gl;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.TenantFixtures;

/**
 * Lớp chặn cuối của sổ cái ở database (ADR 0032), độc lập với {@code GeneralLedger}: bút toán chỉ thêm ({@code MEP03}, và
 * {@code mep_app} không có quyền sửa, xóa), phải cân và đủ hai dòng lúc commit ({@code MEP06}), kỳ phải đang mở ({@code MEP07}),
 * một sự kiện một bút toán, một bút toán đảo được một lần, và cách ly tenant.
 */
@MepIntegrationTest
class LedgerDatabaseIT {

    @Test
    void aBalancedEntryIsWrittenOnceAndNeverChanged() {
        UUID tenant = TenantFixtures.newTenant();
        UUID period = UUID.randomUUID();
        UUID entry = UUID.randomUUID();
        commit(
                tenant,
                period(tenant, period, 2026, 3, "OPEN")
                        + entry(tenant, entry, period, "2026-03-05", null, null)
                        + line(tenant, entry, 1, "100", "0")
                        + line(tenant, entry, 2, "0", "100"));

        assertThat(AsTenantUser.sqlState(
                        MepPostgres.OWNER,
                        tenant,
                        "update acc.journal_entry set description = 'sửa' where id = '" + entry + "'"))
                .isEqualTo("MEP03");
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.OWNER,
                        tenant,
                        "delete from acc.journal_line where journal_entry_id = '" + entry + "'"))
                .isEqualTo("MEP03");
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP,
                        tenant,
                        "update acc.journal_line set debit = 1 where journal_entry_id = '" + entry + "'"))
                .as("mep_app không có quyền update trên sổ cái")
                .isEqualTo("42501");
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP, tenant, "delete from acc.journal_entry where id = '" + entry + "'"))
                .isEqualTo("42501");

        assertThat(AsTenantUser.count(
                        MepPostgres.APP,
                        tenant,
                        "select count(*) from acc.journal_line where journal_entry_id = '" + entry + "'"))
                .isEqualTo(2);
        UUID other = TenantFixtures.newTenant();
        assertThat(AsTenantUser.count(
                        MepPostgres.APP, other, "select count(*) from acc.journal_entry where id = '" + entry + "'"))
                .as("tenant khác không thấy bút toán")
                .isZero();
        assertThat(AsTenantUser.sqlState(MepPostgres.APP, other, line(tenant, entry, 3, "5", "0")))
                .as("tenant khác không ghi được dòng vào bút toán này")
                .isEqualTo("42501");
    }

    /** Bút toán đã commit không nhận thêm dòng (lệch cân lúc commit) và không bị {@code truncate} kể cả bởi chủ bảng. */
    @Test
    void aCommittedEntryTakesNoExtraLineAndIsNeverTruncated() {
        UUID tenant = TenantFixtures.newTenant();
        UUID period = UUID.randomUUID();
        UUID entry = UUID.randomUUID();
        commit(
                tenant,
                period(tenant, period, 2026, 9, "OPEN")
                        + entry(tenant, entry, period, "2026-09-01", null, null)
                        + line(tenant, entry, 1, "100", "0")
                        + line(tenant, entry, 2, "0", "100"));

        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP, tenant, line(tenant, entry, 3, "5", "0") + "set constraints all immediate;"))
                .as("thêm dòng vào bút toán của transaction trước làm lệch cân")
                .isEqualTo("MEP06");
        // Khoản công nợ mở trỏ khóa ngoại về dòng sổ cái (ADR 0034): truncate thường bị PostgreSQL từ chối trước
        // (0A000),
        // còn truncate cascade đi tới trigger chỉ thêm.
        assertThat(AsTenantUser.sqlState(MepPostgres.OWNER, tenant, "truncate acc.journal_line"))
                .isEqualTo("0A000");
        assertThat(AsTenantUser.sqlState(MepPostgres.OWNER, tenant, "truncate acc.journal_line cascade"))
                .isEqualTo("MEP03");
        assertThat(AsTenantUser.sqlState(MepPostgres.OWNER, tenant, "truncate acc.journal_entry cascade"))
                .isEqualTo("MEP03");
    }

    /**
     * Kỳ kế toán và phiếu kế toán: phiên của tenant khác không đọc, không thêm, không sửa, không xóa được dòng của tenant
     * này bằng SQL viết tay (RLS, {@code .claude/rules/testing.md}).
     */
    @Test
    void periodsAndVouchersStayInsideTheirTenant() {
        UUID tenant = TenantFixtures.newTenant();
        UUID period = UUID.randomUUID();
        UUID voucher = UUID.randomUUID();
        commit(
                tenant,
                period(tenant, period, 2026, 10, "OPEN") + voucher(tenant, voucher) + voucherLine(tenant, voucher, 1));
        assertThat(AsTenantUser.count(
                        MepPostgres.APP,
                        tenant,
                        "select count(*) from acc.journal_voucher_line where journal_voucher_id = '" + voucher + "'"))
                .isEqualTo(1);

        UUID other = TenantFixtures.newTenant();
        for (String table : new String[] {"acc.fiscal_period", "acc.journal_voucher"}) {
            String id = table.equals("acc.fiscal_period") ? period.toString() : voucher.toString();
            assertThat(AsTenantUser.count(
                            MepPostgres.APP, other, "select count(*) from " + table + " where id = '" + id + "'"))
                    .as("tenant khác không đọc được %s", table)
                    .isZero();
        }
        assertThat(AsTenantUser.count(
                        MepPostgres.APP,
                        other,
                        "select count(*) from acc.journal_voucher_line where journal_voucher_id = '" + voucher + "'"))
                .isZero();

        assertThat(AsTenantUser.sqlState(MepPostgres.APP, other, period(tenant, UUID.randomUUID(), 2027, 1, "OPEN")))
                .as("tenant khác không thêm được kỳ mang tenant_id của tenant này")
                .isEqualTo("42501");
        assertThat(AsTenantUser.sqlState(MepPostgres.APP, other, voucher(tenant, UUID.randomUUID())))
                .isEqualTo("42501");
        assertThat(AsTenantUser.sqlState(MepPostgres.APP, other, voucherLine(tenant, voucher, 2)))
                .isEqualTo("42501");

        assertThat(AsTenantUser.count(
                        MepPostgres.APP,
                        other,
                        "with changed as (update acc.fiscal_period set status = 'CLOSED', closed_at = now(),"
                                + " closed_by = gen_random_uuid() where id = '" + period
                                + "' returning 1) select count(*) from changed"))
                .as("tenant khác không sửa được kỳ")
                .isZero();
        assertThat(AsTenantUser.count(
                        MepPostgres.APP,
                        other,
                        "with changed as (update acc.journal_voucher set description = 'sửa' where id = '" + voucher
                                + "' returning 1) select count(*) from changed"))
                .isZero();
        assertThat(AsTenantUser.count(
                        MepPostgres.APP,
                        other,
                        "with changed as (update acc.journal_voucher_line set debit = 1 where journal_voucher_id = '"
                                + voucher + "' returning 1) select count(*) from changed"))
                .isZero();
        assertThat(AsTenantUser.count(
                        MepPostgres.APP,
                        other,
                        "with gone as (delete from acc.journal_voucher_line where journal_voucher_id = '" + voucher
                                + "' returning 1) select count(*) from gone"))
                .isZero();
        assertThat(AsTenantUser.count(
                        MepPostgres.APP,
                        other,
                        "with gone as (delete from acc.journal_voucher where id = '" + voucher
                                + "' returning 1) select count(*) from gone"))
                .isZero();
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP, tenant, "delete from acc.fiscal_period where id = '" + period + "'"))
                .as("kỳ kế toán không bị xóa, kể cả bởi chính tenant")
                .isEqualTo("42501");

        assertThat(AsTenantUser.count(
                        MepPostgres.APP,
                        tenant,
                        "select count(*) from acc.journal_voucher v join acc.journal_voucher_line l on l.journal_voucher_id"
                                + " = v.id where v.id = '" + voucher + "' and v.description = 'Thử' and l.debit = 100"))
                .as("dữ liệu của tenant vẫn nguyên")
                .isEqualTo(1);
    }

    @Test
    void anUnbalancedOrSingleLineEntryIsRejectedAtCommit() {
        UUID tenant = TenantFixtures.newTenant();
        UUID period = UUID.randomUUID();
        commit(tenant, period(tenant, period, 2026, 4, "OPEN"));

        UUID unequal = UUID.randomUUID();
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP,
                        tenant,
                        entry(tenant, unequal, period, "2026-04-01", null, null) + line(tenant, unequal, 1, "100", "0")
                                + line(tenant, unequal, 2, "0", "90") + "set constraints all immediate;"))
                .isEqualTo("MEP06");
        UUID single = UUID.randomUUID();
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP,
                        tenant,
                        entry(tenant, single, period, "2026-04-01", null, null) + line(tenant, single, 1, "100", "0")
                                + "set constraints all immediate;"))
                .isEqualTo("MEP06");
        UUID wrongTotal = UUID.randomUUID();
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP,
                        tenant,
                        entry(tenant, wrongTotal, period, "2026-04-01", null, null)
                                + line(tenant, wrongTotal, 1, "50", "0") + line(tenant, wrongTotal, 2, "0", "50")
                                + "set constraints all immediate;"))
                .as("tổng đầu bút toán phải bằng tổng Nợ")
                .isEqualTo("MEP06");
    }

    @Test
    void anEntryOutsideAnOpenPeriodIsRejected() {
        UUID tenant = TenantFixtures.newTenant();
        UUID closed = UUID.randomUUID();
        commit(tenant, period(tenant, closed, 2026, 5, "CLOSED"));
        UUID entry = UUID.randomUUID();
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP, tenant, entry(tenant, entry, closed, "2026-05-10", null, null)))
                .isEqualTo("MEP07");

        UUID open = UUID.randomUUID();
        commit(tenant, period(tenant, open, 2026, 6, "OPEN"));
        UUID outside = UUID.randomUUID();
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP, tenant, entry(tenant, outside, open, "2026-07-01", null, null)))
                .as("ngày hạch toán nằm ngoài kỳ được chỉ")
                .isEqualTo("MEP07");
    }

    @Test
    void anEventPostsOnceAndAnEntryIsReversedOnce() {
        UUID tenant = TenantFixtures.newTenant();
        UUID period = UUID.randomUUID();
        UUID event = UUID.randomUUID();
        UUID first = UUID.randomUUID();
        commit(
                tenant,
                period(tenant, period, 2026, 8, "OPEN")
                        + entry(tenant, first, period, "2026-08-01", event, null)
                        + line(tenant, first, 1, "100", "0")
                        + line(tenant, first, 2, "0", "100"));

        UUID again = UUID.randomUUID();
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP,
                        tenant,
                        entry(tenant, again, period, "2026-08-01", event, null)
                                + line(tenant, again, 1, "100", "0")
                                + line(tenant, again, 2, "0", "100")))
                .as("một sự kiện không sinh hai bút toán")
                .isEqualTo("23505");

        UUID reversal = UUID.randomUUID();
        commit(
                tenant,
                entry(tenant, reversal, period, "2026-08-02", null, first)
                        + line(tenant, reversal, 1, "0", "100")
                        + line(tenant, reversal, 2, "100", "0"));
        UUID secondReversal = UUID.randomUUID();
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP,
                        tenant,
                        entry(tenant, secondReversal, period, "2026-08-03", null, first)
                                + line(tenant, secondReversal, 1, "0", "100")
                                + line(tenant, secondReversal, 2, "100", "0")))
                .as("mỗi bút toán chỉ đảo được một lần")
                .isEqualTo("23505");
    }

    // ---------------------------------------------------------------- SQL dựng dữ liệu

    private static String period(UUID tenant, UUID id, int year, int month, String status) {
        String closed = "CLOSED".equals(status) ? "now(), gen_random_uuid()" : "null, null";
        return "insert into acc.fiscal_period (id, tenant_id, fiscal_year, period_no, start_date, end_date, status, closed_at,"
                + " closed_by, version, created_at, created_by, updated_at, updated_by) values ('" + id + "', '"
                + tenant
                + "', " + year + ", " + month + ", make_date(" + year + ", " + month + ", 1), (make_date(" + year + ", "
                + month + ", 1) + interval '1 month' - interval '1 day')::date, '" + status + "', " + closed
                + ", 0, now(), gen_random_uuid(), now(), gen_random_uuid());";
    }

    private static String entry(UUID tenant, UUID id, UUID period, String date, UUID event, UUID reversalOf) {
        return "insert into acc.journal_entry (id, tenant_id, org_unit_id, entry_date, fiscal_period_id, source_type,"
                + " source_doc_type, source_doc_id, source_event_id, reversal_of_id, description, total_amount,"
                + " retention_until, created_at, created_by) values ('" + id + "', '" + tenant
                + "', gen_random_uuid(), date '"
                + date + "', '" + period + "', '" + (event == null ? "MANUAL" : "EVENT")
                + "', 'TEST', gen_random_uuid(), "
                + quoted(event) + ", " + quoted(reversalOf)
                + ", 'Thử', 100, date '2036-12-31', now(), gen_random_uuid());";
    }

    private static String line(UUID tenant, UUID entry, int no, String debit, String credit) {
        return "insert into acc.journal_line (id, tenant_id, journal_entry_id, line_no, account_code, system_code, debit, credit,"
                + " created_at, created_by) values (gen_random_uuid(), '" + tenant + "', '" + entry + "', " + no
                + ", '981', '981', " + debit + ", " + credit + ", now(), gen_random_uuid());";
    }

    private static String voucher(UUID tenant, UUID id) {
        return "insert into acc.journal_voucher (id, tenant_id, org_unit_id, doc_date, description, version, created_at,"
                + " created_by, updated_at, updated_by) values ('" + id + "', '" + tenant
                + "', gen_random_uuid(), date '2026-10-05', 'Thử', 0, now(), gen_random_uuid(), now(), gen_random_uuid());";
    }

    private static String voucherLine(UUID tenant, UUID voucher, int no) {
        return "insert into acc.journal_voucher_line (id, tenant_id, journal_voucher_id, line_no, account_code, debit, credit,"
                + " version, created_at, created_by, updated_at, updated_by) values (gen_random_uuid(), '" + tenant
                + "', '"
                + voucher + "', " + no + ", '981', 100, 0, 0, now(), gen_random_uuid(), now(), gen_random_uuid());";
    }

    private static String quoted(UUID value) {
        return value == null ? "null" : "'" + value + "'";
    }

    /** Chạy {@code sql} bằng {@code mep_app} dưới {@code tenant} và commit (trigger hoãn chạy lúc commit). */
    private static void commit(UUID tenant, String sql) {
        MepPostgres.jdbcAs(MepPostgres.APP).execute((Connection connection) -> {
            connection.setAutoCommit(false);
            try {
                try (var setTenant = connection.prepareStatement("select set_config('app.tenant_id', ?, true)")) {
                    setTenant.setString(1, tenant.toString());
                    setTenant.execute();
                }
                try (var statement = connection.createStatement()) {
                    statement.execute(sql);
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
