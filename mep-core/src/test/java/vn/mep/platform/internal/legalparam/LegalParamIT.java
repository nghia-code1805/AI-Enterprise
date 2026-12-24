package vn.mep.platform.internal.legalparam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static vn.mep.testsupport.TenantFixtures.TENANT_A;
import static vn.mep.testsupport.TenantFixtures.USER_A;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.platform.LegalParamValue;
import vn.mep.platform.LegalParamValue.Unit;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.internal.legalparam.LegalParamService.NewLegalParam;
import vn.mep.platform.internal.security.MepAuthenticationToken;
import vn.mep.platform.internal.security.ServiceClient;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.SqlStates;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Tham số pháp lý có ngày hiệu lực trên PostgreSQL thật (ADR 0006, ADR 0027): dữ liệu 2026 theo bảng mục 8 đã nạp đủ và tái hiện
 * đúng ví dụ lương 20 triệu; tra theo ngày kể cả ca chuyển giao giữa hai mức, hết hạn, vùng, dòng sửa nhập sai; chỉ bên vận hành
 * thêm được và bảng chỉ thêm dòng. Mỗi test dùng khóa riêng ({@code tst.p…}) vì bảng dùng chung mọi tenant và mọi test.
 */
@MepIntegrationTest
class LegalParamIT {

    private static final LocalDate IN_2026 = LocalDate.of(2026, 3, 15);
    private static final Set<String> OPERATOR_GRANT = Set.of("operator.legal-param:create");

    @Autowired
    LegalParamService service;

    @Autowired
    PlatformApi platform;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    // ---------------------------------------------------------------- dữ liệu nạp sẵn

    /** Mọi dòng của bảng "Tham số pháp lý nạp sẵn cho 2026" ở mục 8 (và hệ số tăng ca), đúng giá trị và đơn vị. */
    @Test
    void payrollParametersFollowTheirEffectiveDates() {
        LocalDate june = LocalDate.of(2026, 6, 30);
        LocalDate july = LocalDate.of(2026, 7, 1);
        LocalDate january = LocalDate.of(2027, 1, 1);

        assertThat(value("si.reference_level", null, june)).isEqualByComparingTo("2340000");
        assertThat(value("si.reference_level", null, july)).isEqualByComparingTo("2530000");
        assertThat(value("min_wage.monthly", "I", january.minusDays(1))).isEqualByComparingTo("5310000");
        assertThat(value("min_wage.monthly", "I", january)).isEqualByComparingTo("5700000");
        assertThat(value("min_wage.monthly", "II", january)).isEqualByComparingTo("5080000");
        assertThat(value("min_wage.monthly", "III", january)).isEqualByComparingTo("4450000");
        assertThat(value("min_wage.monthly", "IV", january)).isEqualByComparingTo("4040000");
        assertThat(value("ui.wage_cap.multiple", null, january)).isEqualByComparingTo("20");
        assertThat(value("night.allowance", null, january)).isEqualByComparingTo("30");
        assertThat(value("night.overtime_extra", null, january)).isEqualByComparingTo("20");
        assertThat(value("pit.exempt.meal", null, july)).isEqualByComparingTo("1200000");
        assertThat(value("pit.flat.rate", null, july)).isEqualByComparingTo("10");
        assertThat(value("pit.flat.threshold", null, july)).isEqualByComparingTo("5000000");
        assertThat(value("pit.non_resident.rate", null, july)).isEqualByComparingTo("20");
        assertThat(value("overtime.limit.month", null, january)).isEqualByComparingTo("40");
        assertThat(value("overtime.limit.year", null, january)).isEqualByComparingTo("200");
        assertThat(value("overtime.limit.year_extended", null, january)).isEqualByComparingTo("300");
        assertThat(platform.legalParam("overtime.limit.month", null, january).unit())
                .isEqualTo(Unit.HOURS);
        LegalParamValue unpaidDays = platform.legalParam("si.no_contribution.unpaid_days", null, january);
        assertThat(unpaidDays.value()).isEqualByComparingTo("14");
        assertThat(unpaidDays.unit()).isEqualTo(Unit.DAYS);
    }

    private BigDecimal value(String key, String region, LocalDate on) {
        return platform.legalParam(key, region, on).value();
    }

    @Test
    void everyValueOfTheSpecTableIsSeeded() {
        record Expected(String key, String region, String value, Unit unit) {}
        List<Expected> expected = List.of(
                new Expected("si.pension_survivor.employee", null, "8", Unit.PERCENT),
                new Expected("si.pension_survivor.employer", null, "14", Unit.PERCENT),
                new Expected("si.sickness_maternity.employer", null, "3", Unit.PERCENT),
                new Expected("si.work_accident.employer", null, "0.5", Unit.PERCENT),
                new Expected("si.work_accident.employer_reduced", null, "0.3", Unit.PERCENT),
                new Expected("hi.employee", null, "1.5", Unit.PERCENT),
                new Expected("hi.employer", null, "3", Unit.PERCENT),
                new Expected("ui.employee", null, "1", Unit.PERCENT),
                new Expected("ui.employer", null, "1", Unit.PERCENT),
                new Expected("union_fee.employer", null, "2", Unit.PERCENT),
                new Expected("si.wage_cap.multiple", null, "20", Unit.MULTIPLE),
                new Expected("min_wage.monthly", "I", "5310000", Unit.VND),
                new Expected("min_wage.monthly", "II", "4730000", Unit.VND),
                new Expected("min_wage.monthly", "III", "4140000", Unit.VND),
                new Expected("min_wage.monthly", "IV", "3700000", Unit.VND),
                new Expected("pit.deduction.self", null, "15500000", Unit.VND),
                new Expected("pit.deduction.dependent", null, "6200000", Unit.VND),
                new Expected("pit.bracket.1.floor", null, "0", Unit.VND),
                new Expected("pit.bracket.1.rate", null, "5", Unit.PERCENT),
                new Expected("pit.bracket.2.floor", null, "10000000", Unit.VND),
                new Expected("pit.bracket.2.rate", null, "10", Unit.PERCENT),
                new Expected("pit.bracket.3.floor", null, "30000000", Unit.VND),
                new Expected("pit.bracket.3.rate", null, "20", Unit.PERCENT),
                new Expected("pit.bracket.4.floor", null, "60000000", Unit.VND),
                new Expected("pit.bracket.4.rate", null, "30", Unit.PERCENT),
                new Expected("pit.bracket.5.floor", null, "100000000", Unit.VND),
                new Expected("pit.bracket.5.rate", null, "35", Unit.PERCENT),
                new Expected("overtime.weekday", null, "150", Unit.PERCENT),
                new Expected("overtime.weekly_rest", null, "200", Unit.PERCENT),
                new Expected("overtime.holiday", null, "300", Unit.PERCENT));

        for (Expected e : expected) {
            LegalParamValue found = platform.legalParam(e.key(), e.region(), IN_2026);

            assertThat(found.value()).as("%s %s", e.key(), e.region()).isEqualByComparingTo(e.value());
            assertThat(found.unit()).as("đơn vị của %s", e.key()).isEqualTo(e.unit());
            assertThat(found.sourceDoc()).as("căn cứ của %s", e.key()).isNotBlank();
        }
    }

    /**
     * Ví dụ minh họa của mục 8, tính hoàn toàn từ tham số trong database: lương 20 triệu, đóng bảo hiểm trên 20 triệu, không người
     * phụ thuộc → bảo hiểm 2,1 triệu; thu nhập tính thuế 2,4 triệu; thuế 120.000 đ; thực nhận 17,78 triệu; doanh nghiệp chi thêm
     * 4,3 triệu bảo hiểm và 0,4 triệu KPCĐ. Không có con số của luật nào nằm trong test này ngoài chính ví dụ.
     */
    @Test
    void specExampleOfTwentyMillionIsReproducedFromTheStoredParameters() {
        BigDecimal salary = new BigDecimal("20000000");

        BigDecimal employeeRate =
                rate("si.pension_survivor.employee").add(rate("hi.employee")).add(rate("ui.employee"));
        BigDecimal employeeInsurance = Amounts.vndPercentOf(salary, employeeRate);
        BigDecimal taxable = salary.subtract(employeeInsurance).subtract(amount("pit.deduction.self"));
        // Bậc 1 áp cho thu nhập tính thuế tới 10 triệu: 2,4 triệu nằm trọn trong bậc này.
        assertThat(taxable).isLessThan(amount("pit.bracket.2.floor"));
        BigDecimal tax = Amounts.vndPercentOf(taxable, rate("pit.bracket.1.rate"));
        BigDecimal net = salary.subtract(employeeInsurance).subtract(tax);

        BigDecimal employerRate = rate("si.pension_survivor.employer")
                .add(rate("si.sickness_maternity.employer"))
                .add(rate("si.work_accident.employer"))
                .add(rate("hi.employer"))
                .add(rate("ui.employer"));
        BigDecimal employerInsurance = Amounts.vndPercentOf(salary, employerRate);
        BigDecimal unionFee = Amounts.vndPercentOf(salary, rate("union_fee.employer"));

        assertThat(employeeInsurance).isEqualByComparingTo("2100000");
        assertThat(taxable).isEqualByComparingTo("2400000");
        assertThat(tax).isEqualByComparingTo("120000");
        assertThat(net).isEqualByComparingTo("17780000");
        assertThat(employerInsurance).isEqualByComparingTo("4300000");
        assertThat(unionFee).isEqualByComparingTo("400000");
    }

    // ---------------------------------------------------------------- tra theo ngày

    /** Ca chuyển giao: đúng ngày hiệu lực của mức mới thì ra mức mới, hôm trước vẫn ra mức cũ, trước mức đầu thì không có. */
    @Test
    void lookupFollowsTheEffectiveDateAcrossAChange() {
        String key = uniqueKey();
        asOperator(() -> service.add(percent(key, "10", "2026-01-01")));
        asOperator(() -> service.add(percent(key, "12", "2026-07-01")));

        assertThat(platform.legalParam(key, null, LocalDate.of(2026, 1, 1)).value())
                .isEqualByComparingTo("10");
        assertThat(platform.legalParam(key, null, LocalDate.of(2026, 6, 30)).value())
                .isEqualByComparingTo("10");
        assertThat(platform.legalParam(key, null, LocalDate.of(2026, 7, 1)).value())
                .isEqualByComparingTo("12");
        assertThat(platform.legalParam(key, null, LocalDate.of(2030, 1, 1)).value())
                .isEqualByComparingTo("12");
        BusinessException beforeAny = catchThrowableOfType(
                BusinessException.class, () -> platform.legalParam(key, null, LocalDate.of(2025, 12, 31)));
        assertThat(beforeAny.errorCode()).isEqualTo(LegalParamErrorCode.LEGAL_PARAM_NOT_FOUND);
        assertThat(beforeAny.errorCode().httpStatus()).isEqualTo(422);
    }

    /** Dòng cũ chưa có hạn không được "sống lại" khi dòng thay nó hết hạn: dòng mới nhất quyết định, rồi mới xét hạn. */
    @Test
    void anExpiredReplacementDoesNotReviveTheOlderOpenRow() {
        String key = uniqueKey();
        asOperator(() -> service.add(percent(key, "5", "2025-01-01")));
        asOperator(() -> service.add(new NewLegalParam(
                key,
                null,
                new BigDecimal("6"),
                Unit.PERCENT,
                LocalDate.of(2026, 1, 1),
                LocalDate.of(2026, 6, 30),
                "tst")));

        assertThat(platform.legalParam(key, null, LocalDate.of(2025, 6, 1)).value())
                .isEqualByComparingTo("5");
        assertThat(platform.legalParam(key, null, LocalDate.of(2026, 6, 30)).value())
                .isEqualByComparingTo("6");
        BusinessException after = catchThrowableOfType(
                BusinessException.class, () -> platform.legalParam(key, null, LocalDate.of(2026, 7, 1)));
        assertThat(after.errorCode()).isEqualTo(LegalParamErrorCode.LEGAL_PARAM_NOT_FOUND);
    }

    @Test
    void regionsAreSeparateAndAKeyWithOnlyRegionalRowsHasNoDefault() {
        String key = uniqueKey();
        asOperator(() -> service.add(new NewLegalParam(
                key, "I", new BigDecimal("5310000"), Unit.VND, LocalDate.of(2026, 1, 1), null, "tst vùng I")));
        asOperator(() -> service.add(new NewLegalParam(
                key, "II", new BigDecimal("4730000"), Unit.VND, LocalDate.of(2026, 1, 1), null, "tst vùng II")));

        assertThat(platform.legalParam(key, "I", IN_2026).value()).isEqualByComparingTo("5310000");
        assertThat(platform.legalParam(key, "II", IN_2026).value()).isEqualByComparingTo("4730000");
        assertThat(catchThrowableOfType(BusinessException.class, () -> platform.legalParam(key, null, IN_2026))
                        .errorCode())
                .isEqualTo(LegalParamErrorCode.LEGAL_PARAM_NOT_FOUND);
        assertThat(catchThrowableOfType(BusinessException.class, () -> platform.legalParam(key, "III", IN_2026))
                        .errorCode())
                .isEqualTo(LegalParamErrorCode.LEGAL_PARAM_NOT_FOUND);
        // Vùng rỗng coi như không phân vùng (giao diện hay gửi chuỗi rỗng).
        assertThat(catchThrowableOfType(BusinessException.class, () -> platform.legalParam(key, " ", IN_2026))
                        .errorCode())
                .isEqualTo(LegalParamErrorCode.LEGAL_PARAM_NOT_FOUND);
    }

    /** Sửa dòng nhập sai không phải sửa dòng cũ: thêm dòng cùng khóa và ngày hiệu lực, dòng ghi sau thắng, cả hai còn ở lịch sử. */
    @Test
    void aLaterRowWithTheSameEffectiveDateCorrectsTheEarlierOne() {
        String key = uniqueKey();
        asOperator(() -> service.add(percent(key, "10", "2026-01-01")));
        asOperator(() -> service.add(percent(key, "11", "2026-01-01")));

        assertThat(platform.legalParam(key, null, IN_2026).value()).isEqualByComparingTo("11");
        List<LegalParamEntry> history = asReader(() -> service.history(key, null));
        assertThat(history)
                .extracting(entry -> entry.value().value().toPlainString())
                .containsExactly("11", "10");
        assertThat(history).extracting(LegalParamEntry::actor).containsOnly("mep-ops");
        assertThat(history.get(0).seq()).isGreaterThan(history.get(1).seq());
    }

    @Test
    void inForceListsOneRowPerKeyAndRegionAtTheGivenDate() {
        String key = uniqueKey();
        asOperator(() -> service.add(percent(key, "10", "2026-01-01")));
        asOperator(() -> service.add(percent(key, "12", "2026-07-01")));

        List<LegalParamValue> march = asReader(() -> service.inForce(IN_2026));
        List<LegalParamValue> august = asReader(() -> service.inForce(LocalDate.of(2026, 8, 1)));

        assertThat(march)
                .filteredOn(v -> v.key().equals(key))
                .singleElement()
                .satisfies(v -> assertThat(v.value()).isEqualByComparingTo("10"));
        assertThat(august)
                .filteredOn(v -> v.key().equals(key))
                .singleElement()
                .satisfies(v -> assertThat(v.value()).isEqualByComparingTo("12"));
        assertThat(march).extracting(LegalParamValue::key).contains("pit.deduction.self", "min_wage.monthly");
        assertThat(march.stream().filter(v -> v.key().equals("min_wage.monthly")))
                .extracting(LegalParamValue::region)
                .containsExactly("I", "II", "III", "IV");
    }

    /** {@code inForce} có câu SQL riêng: phải theo cùng quy tắc với tra một khóa (dòng ghi sau thắng; dòng thay hết hạn thì không có). */
    @Test
    void inForceFollowsTheSameRulesAsASingleLookup() {
        String corrected = uniqueKey();
        asOperator(() -> service.add(percent(corrected, "10", "2026-01-01")));
        asOperator(() -> service.add(percent(corrected, "11", "2026-01-01")));
        String expired = uniqueKey();
        asOperator(() -> service.add(percent(expired, "5", "2025-01-01")));
        asOperator(() -> service.add(new NewLegalParam(
                expired,
                null,
                new BigDecimal("6"),
                Unit.PERCENT,
                LocalDate.of(2026, 1, 1),
                LocalDate.of(2026, 6, 30),
                "tst")));

        List<LegalParamValue> inMarch = asReader(() -> service.inForce(IN_2026));
        List<LegalParamValue> inAugust = asReader(() -> service.inForce(LocalDate.of(2026, 8, 1)));

        assertThat(inMarch)
                .filteredOn(v -> v.key().equals(corrected))
                .singleElement()
                .satisfies(v -> assertThat(v.value()).isEqualByComparingTo("11"));
        assertThat(inMarch)
                .filteredOn(v -> v.key().equals(expired))
                .singleElement()
                .satisfies(v -> assertThat(v.value()).isEqualByComparingTo("6"));
        assertThat(inAugust)
                .extracting(LegalParamValue::key)
                .doesNotContain(expired)
                .contains(corrected);
    }

    // ---------------------------------------------------------------- kiểm dữ liệu thêm vào

    @Test
    void anUnitChangeOnAnExistingKeyIsRefused() {
        String key = uniqueKey();
        asOperator(() -> service.add(percent(key, "10", "2026-01-01")));

        BusinessException refused = catchThrowableOfType(
                BusinessException.class,
                () -> asOperator(() -> service.add(new NewLegalParam(
                        key, null, new BigDecimal("1000"), Unit.VND, LocalDate.of(2026, 7, 1), null, "tst"))));

        assertThat(refused.errorCode()).isEqualTo(LegalParamErrorCode.LEGAL_PARAM_UNIT_MISMATCH);
        assertThat(asReader(() -> service.history(key, null))).hasSize(1);
    }

    @Test
    void malformedRowsAreRefusedWithFieldViolations() {
        String key = uniqueKey();
        List<NewLegalParam> bad = List.of(
                new NewLegalParam("Sai Khoa", null, BigDecimal.ONE, Unit.PERCENT, IN_2026, null, "tst"),
                new NewLegalParam(key, "vung i", BigDecimal.ONE, Unit.PERCENT, IN_2026, null, "tst"),
                new NewLegalParam(key, null, new BigDecimal("-1"), Unit.PERCENT, IN_2026, null, "tst"),
                new NewLegalParam(key, null, new BigDecimal("0.1234567"), Unit.PERCENT, IN_2026, null, "tst"),
                new NewLegalParam(key, null, new BigDecimal("12345678901234"), Unit.VND, IN_2026, null, "tst"),
                new NewLegalParam(key, null, BigDecimal.ONE, Unit.PERCENT, IN_2026, IN_2026.minusDays(1), "tst"),
                new NewLegalParam(key, null, BigDecimal.ONE, Unit.PERCENT, IN_2026, null, "  "),
                new NewLegalParam(key, null, new BigDecimal("1000.5"), Unit.VND, IN_2026, null, "tst"));
        List<String> fields = List.of("key", "region", "value", "value", "value", "effectiveTo", "sourceDoc", "value");

        for (int i = 0; i < bad.size(); i++) {
            NewLegalParam row = bad.get(i);
            BusinessException refused =
                    catchThrowableOfType(BusinessException.class, () -> asOperator(() -> service.add(row)));
            assertThat(refused.errorCode()).as("dòng %d", i).isEqualTo(CommonErrorCode.VALIDATION);
            assertThat(refused.violations())
                    .as("dòng %d", i)
                    .extracting(v -> v.field())
                    .containsExactly(fields.get(i));
        }
        assertThat(asReader(() -> service.history(key, null))).isEmpty();
    }

    // ---------------------------------------------------------------- ai được ghi

    /** Người dùng của tenant không thêm được dù token mang cả chuỗi quyền của bên vận hành (ADR 0021, ADR 0027). */
    @Test
    void onlyAServiceClientWithTheOperatorAuthorityCanAdd() {
        NewLegalParam row = percent(uniqueKey(), "10", "2026-01-01");

        Throwable tenantUser = catchThrowable(() -> asAuthenticated(
                TestPrincipals.user(TENANT_A, USER_A, "operator.legal-param:create", "platform.legal-param:read"),
                () -> service.add(row)));
        Throwable clientWithoutGrant = catchThrowable(() -> asAuthenticated(
                new MepAuthenticationToken(new ServiceClient("mep-integration", Set.of())), () -> service.add(row)));

        assertThat(tenantUser).isInstanceOf(AccessDeniedException.class);
        assertThat(clientWithoutGrant).isInstanceOf(AccessDeniedException.class);
        assertThat(asReader(() -> service.history(row.key(), null))).isEmpty();
    }

    @Test
    void readingNeedsThePlatformLegalParamReadAuthority() {
        Throwable noAuthority = catchThrowable(() -> asAuthenticated(
                TestPrincipals.user(TENANT_A, USER_A, "platform.role:read"), () -> service.inForce(null)));
        Throwable history = catchThrowable(() -> asAuthenticated(
                TestPrincipals.user(TENANT_A, USER_A, "platform.role:read"),
                () -> service.history("pit.deduction.self", null)));

        assertThat(noAuthority).isInstanceOf(AccessDeniedException.class);
        assertThat(history).isInstanceOf(AccessDeniedException.class);
    }

    /** Ứng dụng không ghi trực tiếp được; hàm ghi từ chối khi đang ở phạm vi tenant (một request của tenant, dù bị chiếm). */
    @Test
    void theApplicationRoleCannotWriteDirectlyAndTheWriterRefusesATenantScope() {
        JdbcTemplate app = MepPostgres.jdbcAs(MepPostgres.APP);

        Throwable insert = catchThrowable(() -> app.update("""
                insert into plt.legal_param (id, param_key, value, unit, effective_from, source_doc, actor, created_at, created_by)
                values (gen_random_uuid(), 'tst.direct', 1, 'PERCENT', date '2026-01-01', 'tst', 'tst', now(), gen_random_uuid())
                """));
        Throwable inTenant = catchThrowable(() -> TenantFixtures.asTenant(
                TENANT_A,
                () -> tx.execute(status -> jdbc.sql("""
                                select plt.add_legal_param(gen_random_uuid(), 'tst.intenant', null, 1, 'PERCENT',
                                    date '2026-01-01', null, 'tst', 'tst', gen_random_uuid(), now())
                                """).query(UUID.class).single())));

        assertThat(SqlStates.of(insert)).isEqualTo("42501");
        assertThat(SqlStates.of(inTenant)).isEqualTo("42501");
        assertThat(app.queryForObject(
                        "select count(*) from plt.legal_param where param_key in ('tst.direct', 'tst.intenant')",
                        Long.class))
                .isZero();
    }

    /** Bảng chỉ thêm dòng: kể cả chủ bảng cũng không sửa, xóa hay làm rỗng được (trigger {@code MEP03}). */
    @Test
    void theTableIsAppendOnlyEvenForItsOwner() {
        JdbcTemplate owner = MepPostgres.jdbcAs(MepPostgres.OWNER);
        String key = uniqueKey();
        asOperator(() -> service.add(percent(key, "10", "2026-01-01")));

        // Chỉ nhắm dòng riêng của test: nếu trigger bị gỡ, dữ liệu nạp sẵn của các test khác không bị hỏng.
        Throwable update = catchThrowable(
                () -> owner.update("update plt.legal_param set value = value + 1 where param_key = ?", key));
        Throwable delete = catchThrowable(() -> owner.update("delete from plt.legal_param where param_key = ?", key));
        Throwable truncate = catchThrowable(() -> owner.execute("truncate plt.legal_param"));

        assertThat(SqlStates.of(update)).isEqualTo("MEP03");
        assertThat(SqlStates.of(delete)).isEqualTo("MEP03");
        assertThat(SqlStates.of(truncate)).isEqualTo("MEP03");
    }

    /** Các ràng buộc của bảng chặn dữ liệu sai dù đi đường nào tới hàm ghi. */
    @Test
    void tableConstraintsBackTheServiceChecks() {
        JdbcTemplate owner = MepPostgres.jdbcAs(MepPostgres.OWNER);
        String insert = """
                insert into plt.legal_param (id, param_key, region, value, unit, effective_from, effective_to, source_doc, actor, created_at, created_by)
                values (gen_random_uuid(), ?, null, ?, ?, date '2026-01-01', ?, 'tst', 'tst', now(), gen_random_uuid())
                """;

        List<Map<String, Object>> cases = List.of(
                Map.of("key", "KhongHopLe", "value", 1, "unit", "PERCENT", "to", java.sql.Date.valueOf("2026-12-31")),
                Map.of("key", "tst.neg", "value", -1, "unit", "PERCENT", "to", java.sql.Date.valueOf("2026-12-31")),
                Map.of("key", "tst.unit", "value", 1, "unit", "USD", "to", java.sql.Date.valueOf("2026-12-31")),
                Map.of("key", "tst.period", "value", 1, "unit", "PERCENT", "to", java.sql.Date.valueOf("2025-12-31")),
                Map.of(
                        "key",
                        "tst.vnd",
                        "value",
                        new BigDecimal("1000.5"),
                        "unit",
                        "VND",
                        "to",
                        java.sql.Date.valueOf("2026-12-31")));

        for (Map<String, Object> row : cases) {
            Throwable thrown = catchThrowable(
                    () -> owner.update(insert, row.get("key"), row.get("value"), row.get("unit"), row.get("to")));
            assertThat(SqlStates.of(thrown)).as("%s", row.get("key")).isEqualTo("23514");
        }
    }

    // ---------------------------------------------------------------- công cụ

    private BigDecimal rate(String key) {
        return platform.legalParam(key, null, IN_2026).value();
    }

    private BigDecimal amount(String key) {
        return platform.legalParam(key, null, IN_2026).value();
    }

    private static String uniqueKey() {
        return "tst.p" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }

    private static NewLegalParam percent(String key, String value, String from) {
        return new NewLegalParam(
                key, null, new BigDecimal(value), Unit.PERCENT, LocalDate.parse(from), null, "Văn bản thử");
    }

    private static <T> T asOperator(Supplier<T> action) {
        return asAuthenticated(new MepAuthenticationToken(new ServiceClient("mep-ops", OPERATOR_GRANT)), action);
    }

    private static <T> T asReader(Supplier<T> action) {
        return asAuthenticated(TestPrincipals.user(TENANT_A, USER_A, "platform.legal-param:read"), action);
    }

    private static <T> T asAuthenticated(Authentication authentication, Supplier<T> action) {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        try {
            return action.get();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
