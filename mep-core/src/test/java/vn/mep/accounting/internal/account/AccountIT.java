package vn.mep.accounting.internal.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.AccessDeniedException;
import vn.mep.accounting.internal.AccountingErrorCode;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.ErrorCode;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.TenantFixtures;

/**
 * Hệ thống tài khoản (ADR 0029): số hiệu nối tiếp tài khoản lá của danh mục (mọi cấp), không trùng danh mục hay tài khoản khác, cha–con,
 * ngừng dùng từ dưới lên, cách ly tenant, đồng thời và quyền. Danh mục TT99 chỉ đọc với ứng dụng; test nạp vài dòng thử (số hiệu
 * 99x, không có trong Phụ lục II; 990 có con, 991 và 992 là lá) bằng role chủ bảng.
 */
@MepIntegrationTest
class AccountIT {

    private static final String[] ALL = {
        "accounting.account:read", "accounting.account:create", "accounting.account:update"
    };

    @Autowired
    AccountService accounts;

    @Autowired
    SystemAccountService catalog;

    /** Sau khi context (và Flyway) đã lên; chạy lại không lỗi vì dòng nạp dùng chung cả lượt chạy. */
    @BeforeEach
    void seedCatalog() {
        MepPostgres.jdbcAs(MepPostgres.OWNER).update("""
                        insert into acc.system_account (id, code, name, account_level, parent_code, source_doc, effective_from, created_at, created_by) values
                          (gen_random_uuid(), '990', 'Tài khoản thử cấp 1 có con', 1, null, 'test', date '2026-01-01', now(), gen_random_uuid()),
                          (gen_random_uuid(), '9901', 'Tài khoản thử cấp 2 có con', 2, '990', 'test', date '2026-01-01', now(), gen_random_uuid()),
                          (gen_random_uuid(), '99011', 'Tài khoản thử cấp 3 là lá', 3, '9901', 'test', date '2026-01-01', now(), gen_random_uuid()),
                          (gen_random_uuid(), '9902', 'Tài khoản thử cấp 2 là lá', 2, '990', 'test', date '2026-01-01', now(), gen_random_uuid()),
                          (gen_random_uuid(), '991', 'Tài khoản thử cấp 1 là lá', 1, null, 'test', date '2026-01-01', now(), gen_random_uuid()),
                          (gen_random_uuid(), '992', 'Tài khoản thử cấp 1 là lá khác', 1, null, 'test', date '2026-01-01', now(), gen_random_uuid())
                        on conflict (code) do nothing
                        """);
        MepPostgres.jdbcAs(MepPostgres.OWNER).update("""
                        insert into acc.system_account (id, code, name, account_level, parent_code, source_doc, effective_from, effective_to, created_at, created_by)
                        values (gen_random_uuid(), '993', 'Tài khoản thử đã hết hiệu lực', 1, null, 'test', date '1999-01-01', date '2000-01-01', now(), gen_random_uuid())
                        on conflict (code) do nothing
                        """);
    }

    @Autowired
    org.springframework.jdbc.core.simple.JdbcClient jdbc;

    @Test
    void anAccountExtendsALevelOneAccountAndTheCodeIsUnique() {
        UUID tenant = TenantFixtures.newTenant();

        Account detail = create(tenant, "991001", "Chi tiết A", "991", null);
        assertThat(detail.getStatus()).isEqualTo(AccountStatus.ACTIVE);
        assertThat(detail.getSystemCode()).isEqualTo("991");
        assertThat(detail.getCatalogCode()).isEqualTo("991");

        // số hiệu phải nối tiếp tài khoản cấp 1 và dài hơn
        assertCode(() -> create(tenant, "991", "Trùng cấp 1", "991", null), CommonErrorCode.VALIDATION);
        assertCode(() -> create(tenant, "992001", "Sai cấp 1", "991", null), CommonErrorCode.VALIDATION);
        // trùng số hiệu của tenant (không phân biệt hoa thường) hoặc của danh mục
        assertCode(() -> create(tenant, "991001", "Trùng", "991", null), AccountingErrorCode.CODE_TAKEN);
        create(tenant, "991A1", "Có chữ", "991", null);
        assertCode(() -> create(tenant, "991a1", "Trùng hoa thường", "991", null), AccountingErrorCode.CODE_TAKEN);
        // tài khoản cấp 1 đã hết hiệu lực (luật bỏ) không mở thêm được dưới nó
        assertCode(
                () -> create(tenant, "993001", "Hết hiệu lực", "993", null),
                AccountingErrorCode.SYSTEM_ACCOUNT_INVALID);
        // nút danh mục phải có thật và là lá: tài khoản tổng hợp (990, 9901) mở dưới con của nó
        assertCode(() -> create(tenant, "998001", "Không có", "998", null), AccountingErrorCode.SYSTEM_ACCOUNT_INVALID);
        assertCode(
                () -> create(tenant, "990001", "Tổng hợp cấp 1", "990", null),
                AccountingErrorCode.SYSTEM_ACCOUNT_INVALID);
        assertCode(
                () -> create(tenant, "99010", "Tổng hợp cấp 2", "9901", null),
                AccountingErrorCode.SYSTEM_ACCOUNT_INVALID);
        // hai tenant dùng cùng số hiệu được
        UUID other = TenantFixtures.newTenant();
        assertThat(create(other, "991001", "Của tenant khác", "991", null).getCode())
                .isEqualTo("991001");
    }

    @Test
    void detailsHangUnderTheLeafOfTheCatalogAtAnyLevelAndTheTreeFollowsTheCodes() {
        UUID tenant = TenantFixtures.newTenant();
        Account level2 = create(tenant, "99021", "Dưới cấp 2", "9902", null);
        assertThat(level2.getCatalogCode()).isEqualTo("9902");
        assertThat(level2.getSystemCode()).isEqualTo("990");
        Account level3 = create(tenant, "990111", "Dưới cấp 3", "99011", null);
        assertThat(level3.getCatalogCode()).isEqualTo("99011");
        assertThat(level3.getSystemCode()).isEqualTo("990");

        Account child = create(tenant, "990211", "Con", "9902", level2.requireId());
        assertThat(child.getParentId()).isEqualTo(level2.requireId());
        // đã có tài khoản là tiền tố thì phải chọn nó làm cha; cha phải đúng là tài khoản dài nhất làm tiền tố
        assertCode(() -> create(tenant, "990212", "Thiếu cha", "9902", null), AccountingErrorCode.PARENT_INVALID);
        Account deeper = create(tenant, "9902111", "Cháu", "9902", child.requireId());
        assertCode(
                () -> create(tenant, "9902112", "Cha xa", "9902", level2.requireId()),
                AccountingErrorCode.PARENT_INVALID);
        assertThat(deeper.getParentId()).isEqualTo(child.requireId());
        // cha ở nút danh mục khác
        assertCode(
                () -> create(tenant, "9901112", "Cha khác nút", "99011", level2.requireId()),
                AccountingErrorCode.PARENT_INVALID);
        // tài khoản tổng hợp tạo trước con của nó: số hiệu đã là tiền tố của tài khoản có sẵn thì không tạo được
        create(tenant, "990231", "Con trước", "9902", null);
        assertCode(() -> create(tenant, "99023", "Cha sau", "9902", null), AccountingErrorCode.PARENT_INVALID);
    }

    @Test
    void parentsMustBeActiveUnderTheSameCatalogAccountAndPrefixTheCode() {
        UUID tenant = TenantFixtures.newTenant();
        Account parent = create(tenant, "991100", "Cha", "991", null);
        Account child = create(tenant, "9911001", "Con", "991", parent.requireId());
        assertThat(child.getParentId()).isEqualTo(parent.requireId());

        assertCode(
                () -> create(tenant, "9912001", "Sai tiền tố", "991", parent.requireId()),
                AccountingErrorCode.PARENT_INVALID);
        assertCode(
                () -> create(tenant, "9911000", "Bằng độ dài cha", "991", child.requireId()),
                AccountingErrorCode.PARENT_INVALID);
        Account foreign = create(tenant, "992100", "Thuộc 992", "992", null);
        assertCode(
                () -> create(tenant, "9910001", "Khác cấp 1", "991", foreign.requireId()),
                AccountingErrorCode.PARENT_INVALID);
        assertCode(
                () -> create(tenant, "9911002", "Cha không có", "991", UUID.randomUUID()),
                AccountingErrorCode.PARENT_INVALID);

        // cha ngừng dùng thì không thêm con
        Account lone = create(tenant, "991200", "Cha thứ hai", "991", null);
        setStatus(tenant, lone, AccountStatus.INACTIVE);
        assertCode(
                () -> create(tenant, "9912001", "Dưới cha ngừng dùng", "991", lone.requireId()),
                AccountingErrorCode.PARENT_INVALID);
    }

    @Test
    void deactivationGoesBottomUpAndReactivationNeedsAnActiveParent() {
        UUID tenant = TenantFixtures.newTenant();
        Account parent = create(tenant, "991300", "Cha", "991", null);
        Account child = create(tenant, "9913001", "Con", "991", parent.requireId());

        assertCode(() -> setStatus(tenant, parent, AccountStatus.INACTIVE), AccountingErrorCode.HAS_ACTIVE_CHILDREN);
        Account childOff = setStatus(tenant, child, AccountStatus.INACTIVE);
        Account parentOff = setStatus(tenant, parent, AccountStatus.INACTIVE);
        assertThat(parentOff.getStatus()).isEqualTo(AccountStatus.INACTIVE);
        assertCode(() -> setStatus(tenant, childOff, AccountStatus.ACTIVE), AccountingErrorCode.PARENT_INVALID);
        Account parentOn = setStatus(tenant, parentOff, AccountStatus.ACTIVE);
        assertThat(setStatus(tenant, childOff, AccountStatus.ACTIVE).getStatus())
                .isEqualTo(AccountStatus.ACTIVE);
        assertThat(parentOn.getVersion()).isGreaterThan(parent.getVersion());
    }

    @Test
    void renamingChecksTheVersionAndKeepsTheCode() {
        UUID tenant = TenantFixtures.newTenant();
        Account account = create(tenant, "991400", "Tên cũ", "991", null);

        Account renamed = as(
                tenant,
                () -> accounts.update(
                        account.requireId(), account.getVersion(), "Tên mới", AccountStatus.ACTIVE, null));
        assertThat(renamed.getName()).isEqualTo("Tên mới");
        assertThat(renamed.getCode()).isEqualTo("991400");
        assertThatThrownBy(() -> as(
                        tenant,
                        () -> accounts.update(
                                account.requireId(), account.getVersion(), "Quá cũ", AccountStatus.ACTIVE, null)))
                .isInstanceOfSatisfying(
                        BusinessException.class, e -> assertThat(e.errorCode()).isEqualTo(CommonErrorCode.CONFLICT));
    }

    @Test
    void reportTagIsCheckedOnCreateAndUpdateAndCanBeRemoved() {
        // Nhãn báo cáo chỉ dưới tài khoản danh mục được phép (ADR 0043, mục 4); PUT thay cả nhãn, bỏ trống là gỡ.
        UUID tenant = TenantFixtures.newTenant();
        assertCode(
                () -> as(tenant, () -> accounts.create("511T1", "Doanh thu", "511", null, AccountReportTag.INTEREST)),
                AccountingErrorCode.REPORT_TAG_INVALID);
        Account loan = as(tenant, () -> accounts.create("3411T1", "Vay", "3411", null, AccountReportTag.LONG_TERM));
        assertThat(loan.getReportTag()).isEqualTo(AccountReportTag.LONG_TERM);

        assertCode(
                () -> as(
                        tenant,
                        () -> accounts.update(
                                loan.requireId(),
                                loan.getVersion(),
                                loan.getName(),
                                AccountStatus.ACTIVE,
                                AccountReportTag.CASH_EQUIVALENT)),
                AccountingErrorCode.REPORT_TAG_INVALID);
        Account untagged = as(
                tenant,
                () -> accounts.update(loan.requireId(), loan.getVersion(), loan.getName(), AccountStatus.ACTIVE, null));
        assertThat(untagged.getReportTag()).isNull();
    }

    @Test
    void accountsAreIsolatedBetweenTenants() {
        UUID a = TenantFixtures.newTenant();
        UUID b = TenantFixtures.newTenant();
        Account account = create(a, "991500", "Của A", "991", null);

        assertCode(() -> as(b, () -> accounts.get(account.requireId())), CommonErrorCode.NOT_FOUND);
        assertCode(
                () -> as(
                        b,
                        () -> accounts.update(
                                account.requireId(), account.getVersion(), "X", AccountStatus.INACTIVE, null)),
                CommonErrorCode.NOT_FOUND);
        assertThat(as(b, () -> accounts.page(null, Pageable.unpaged()).getTotalElements()))
                .isZero();
        assertThat(AsTenantUser.count(MepPostgres.APP, b, "select count(*) from acc.account"))
                .isZero();
        assertThat(AsTenantUser.count(MepPostgres.APP, a, "select count(*) from acc.account where code = '991500'"))
                .isEqualTo(1L);
        // B không ghi được dòng mang tenant_id của A (RLS with check), và mep_app không xóa được tài khoản nào
        assertThat(AsTenantUser.sqlState(MepPostgres.APP, b, insert(a, "9915002", "991", "null")))
                .isEqualTo("42501");
        assertThat(AsTenantUser.sqlState(MepPostgres.APP, a, "delete from acc.account"))
                .isEqualTo("42501");
        // khóa ngoại ghép chặn tài khoản của B trỏ cha của A
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP, b, insert(b, "9915001", "991", "'" + account.requireId() + "'")))
                .isEqualTo("23503");
    }

    @Test
    void everyWriteIsAnnouncedOnTheChangeFeedInTheSameTransaction() {
        UUID tenant = TenantFixtures.newTenant();
        Account account = create(tenant, "991950", "Báo thay đổi", "991", null);
        String feed = "select count(*) from plt.change_feed where topic = 'acc.account' and entity_id = '"
                + account.requireId() + "'";
        assertThat(AsTenantUser.count(MepPostgres.OWNER, tenant, feed)).isEqualTo(1L);

        setStatus(tenant, account, AccountStatus.INACTIVE);
        assertThat(AsTenantUser.count(MepPostgres.OWNER, tenant, feed)).isEqualTo(2L);
    }

    @Test
    void theDatabaseKeepsTheShapeOfTheCatalogRows() {
        String insert = "insert into acc.system_account (id, code, name, account_level, parent_code, source_doc,"
                + " effective_from, effective_to, created_at, created_by) values (gen_random_uuid(), %s)";
        // cấp 1 không có cha, cấp con phải có cha, cha phải là tiền tố, hạn không trước ngày hiệu lực, cha phải có
        // trong danh mục
        assertThat(sqlStateAsOwner(insert.formatted(
                        "'994', 'X', 1, '991', 't', date '2026-01-01', null, now(), gen_random_uuid()")))
                .isEqualTo("23514");
        assertThat(sqlStateAsOwner(insert.formatted(
                        "'9941', 'X', 2, null, 't', date '2026-01-01', null, now(), gen_random_uuid()")))
                .isEqualTo("23514");
        assertThat(sqlStateAsOwner(insert.formatted(
                        "'9941', 'X', 2, '992', 't', date '2026-01-01', null, now(), gen_random_uuid()")))
                .isEqualTo("23514");
        assertThat(sqlStateAsOwner(insert.formatted(
                        "'994', 'X', 1, null, 't', date '2026-02-01', date '2026-01-01', now(), gen_random_uuid()")))
                .isEqualTo("23514");
        assertThat(sqlStateAsOwner(insert.formatted(
                        "'9971', 'X', 2, '997', 't', date '2026-01-01', null, now(), gen_random_uuid()")))
                .isEqualTo("23503");
        assertThat(sqlStateAsOwner(insert.formatted(
                        "'991', 'X', 1, null, 't', date '2026-01-01', null, now(), gen_random_uuid()")))
                .isEqualTo("23505");
    }

    private static String sqlStateAsOwner(String sql) {
        return AsTenantUser.sqlState(MepPostgres.OWNER, TenantFixtures.TENANT_A, sql);
    }

    @Test
    void theDatabaseKeepsTheShapeOfTheCodesAndTheCatalogIsReadOnly() {
        UUID tenant = TenantFixtures.newTenant();
        // số hiệu không bắt đầu bằng tài khoản cấp 1, hoặc bằng chính nó
        assertThat(AsTenantUser.sqlState(MepPostgres.APP, tenant, insert(tenant, "992001", "991", "null")))
                .isEqualTo("23514");
        assertThat(AsTenantUser.sqlState(MepPostgres.APP, tenant, insert(tenant, "991", "991", "null")))
                .isEqualTo("23514");
        assertThat(AsTenantUser.sqlState(MepPostgres.APP, tenant, insert(tenant, "991600", "991", "null")))
                .isEqualTo("OK");
        // cha và con phải cùng nút danh mục, kể cả khi ghi bằng SQL thuần
        Account parent = create(tenant, "991610", "Cha", "991", null);
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP, tenant, insert(tenant, "9926101", "992", "'" + parent.requireId() + "'")))
                .isEqualTo("23503");
        // nút danh mục phải có trong danh mục
        assertThat(AsTenantUser.sqlState(MepPostgres.APP, tenant, insert(tenant, "9980001", "998", "null")))
                .isEqualTo("23503");
        // danh mục TT99 dùng chung: ứng dụng không ghi được
        assertThat(
                        AsTenantUser.sqlState(
                                MepPostgres.APP,
                                tenant,
                                "insert into acc.system_account (id, code, name, account_level, source_doc, effective_from,"
                                        + " created_at, created_by) values (gen_random_uuid(), '994', 'X', 1, 't', now(), now(), gen_random_uuid())"))
                .isEqualTo("42501");
        assertThat(AsTenantUser.sqlState(MepPostgres.APP, tenant, "update acc.system_account set name = 'X'"))
                .isEqualTo("42501");
        assertThat(AsTenantUser.sqlState(MepPostgres.APP, tenant, "delete from acc.system_account"))
                .isEqualTo("42501");
    }

    @Test
    void theCatalogIsReadableAndFilterableByLevel() {
        var levelOne = AsTenantUser.call(TenantFixtures.newTenant(), () -> catalog.list(1), ALL);
        assertThat(levelOne)
                .extracting(SystemAccountService.SystemAccount::code)
                .contains("990", "991", "992");
        assertThat(levelOne)
                .extracting(SystemAccountService.SystemAccount::code)
                .doesNotContain("9901");
        var all = AsTenantUser.call(TenantFixtures.newTenant(), () -> catalog.list(null), ALL);
        assertThat(all)
                .filteredOn(account -> account.code().equals("9901"))
                .singleElement()
                .satisfies(account -> {
                    assertThat(account.level()).isEqualTo(2);
                    assertThat(account.parentCode()).isEqualTo("990");
                    assertThat(account.leaf()).isFalse();
                });
        // lá là nơi mở được tài khoản chi tiết
        assertThat(all)
                .filteredOn(account ->
                        account.code().equals("9902") || account.code().equals("991"))
                .extracting(SystemAccountService.SystemAccount::leaf)
                .containsOnly(true);
    }

    @Test
    void deactivatingAParentRacingWithANewChildNeverLeavesAnActiveChildOfAnInactiveParent() {
        for (int r = 0; r < 5; r++) {
            int round = r;
            UUID tenant = TenantFixtures.newTenant();
            Account parent = create(tenant, "991700", "Cha", "991", null);
            AtomicInteger next = new AtomicInteger();

            var outcomes = Concurrency.runTogether(2, Duration.ofSeconds(30), () -> {
                if (next.getAndIncrement() == 0) {
                    return setStatus(tenant, parent, AccountStatus.INACTIVE).requireId();
                }
                return create(tenant, "9917001", "Con", "991", parent.requireId())
                        .requireId();
            });
            // mỗi bên hoặc thành công hoặc bị từ chối đúng mã: không lỗi lạ (deadlock, hết hạn khóa, thiếu quyền)
            for (var outcome : outcomes) {
                if (!outcome.isSuccess()) {
                    assertThat(outcome.error())
                            .isInstanceOfSatisfying(
                                    BusinessException.class,
                                    e -> assertThat(e.errorCode())
                                            .isIn(
                                                    AccountingErrorCode.HAS_ACTIVE_CHILDREN,
                                                    AccountingErrorCode.PARENT_INVALID));
                }
            }
            assertThat(outcomes.stream().filter(Concurrency.Outcome::isSuccess).count())
                    .as("vòng %d: ít nhất một bên thành công, và không cả hai", round)
                    .isEqualTo(1L);

            assertThat(AsTenantUser.count(
                            MepPostgres.OWNER,
                            tenant,
                            "select count(*) from acc.account c join acc.account p on p.id = c.parent_id"
                                    + " where c.status = 'ACTIVE' and p.status = 'INACTIVE'"))
                    .as("vòng %d", round)
                    .isZero();
        }
    }

    @Test
    void twoRacingCreatesOfTheSameCodeLeaveExactlyOne() {
        for (int r = 0; r < 5; r++) {
            UUID tenant = TenantFixtures.newTenant();
            AtomicInteger conflicts = new AtomicInteger();
            Concurrency.runTogether(2, Duration.ofSeconds(30), () -> {
                try {
                    return create(tenant, "991800", "Đua", "991", null).requireId();
                } catch (BusinessException e) {
                    assertThat(e.errorCode()).isEqualTo(AccountingErrorCode.CODE_TAKEN);
                    conflicts.incrementAndGet();
                    return UUID.randomUUID();
                }
            });
            assertThat(conflicts.get()).isEqualTo(1);
            assertThat(AsTenantUser.count(MepPostgres.OWNER, tenant, "select count(*) from acc.account"))
                    .isEqualTo(1L);
        }
    }

    @Test
    void permissionsAreCheckedAtTheService() {
        UUID tenant = TenantFixtures.newTenant();
        Account account = create(tenant, "991900", "Quyền", "991", null);

        assertThatThrownBy(() -> AsTenantUser.call(tenant, () -> accounts.get(account.requireId())))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> AsTenantUser.call(
                        tenant, () -> accounts.create("9919001", "X", "991", null, null), "accounting.account:read"))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> AsTenantUser.call(
                        tenant,
                        () -> accounts.update(
                                account.requireId(), account.getVersion(), "X", AccountStatus.ACTIVE, null),
                        "accounting.account:read",
                        "accounting.account:create"))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> AsTenantUser.call(tenant, () -> catalog.list(1)))
                .isInstanceOf(AccessDeniedException.class);
    }

    // ------------------------------------------------------------------ trợ giúp

    private static String insert(UUID tenant, String code, String catalogCode, String parentSql) {
        return "insert into acc.account (id, tenant_id, code, name, catalog_code, system_code, parent_id, status, version,"
                + " created_at, created_by, updated_at, updated_by) values (gen_random_uuid(), '" + tenant + "', '"
                + code + "', 'X', '" + catalogCode + "', '" + catalogCode.substring(0, 3) + "', " + parentSql
                + ", 'ACTIVE', 0, now(), gen_random_uuid(), now(), gen_random_uuid())";
    }

    private Account create(UUID tenant, String code, String name, String systemCode, UUID parentId) {
        return as(tenant, () -> accounts.create(code, name, systemCode, parentId, null));
    }

    private Account setStatus(UUID tenant, Account account, AccountStatus status) {
        Account current = as(tenant, () -> accounts.get(account.requireId()));
        return as(
                tenant,
                () -> accounts.update(
                        current.requireId(), current.getVersion(), current.getName(), status, current.getReportTag()));
    }

    private static <T> T as(UUID tenant, Supplier<T> action) {
        return AsTenantUser.call(tenant, action, ALL);
    }

    private static void assertCode(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, ErrorCode expected) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(
                        BusinessException.class, e -> assertThat(e.errorCode()).isEqualTo(expected));
    }
}
