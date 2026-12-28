package vn.mep.platform.internal.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.platform.DocumentLifecycle;
import vn.mep.platform.internal.document.DocumentTypeCatalog.DocumentType;
import vn.mep.platform.kernel.TenantContext;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.SqlStates;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;
import vn.mep.testsupport.sample.SampleVoucher;
import vn.mep.testsupport.sample.SampleVoucherService;

/** Mục lục chứng từ (ADR 0073): ghi cùng transaction với chứng từ, và mọi loại chứng từ khai đúng mã chức năng. */
@MepIntegrationTest
class DocumentIndexIT {

    private static final Pattern APPROVE = Pattern.compile("'([a-z.-]+):approve'");

    @Autowired
    SampleVoucherService service;

    @Autowired
    DocumentTypeCatalog types;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    EntityManager entityManager;

    @Autowired
    JdbcClient jdbc;

    private UUID tenant = UUID.randomUUID();
    private final UUID creator = UUID.randomUUID();
    private final UUID approver = UUID.randomUUID();

    private record Row(
            String status, String docNo, String summary, BigDecimal amount, UUID submittedBy, long version) {}

    /** Chạy sau khi context đã migrate: khởi tạo ở trường thì hỏng khi lớp này chạy đầu tiên. */
    @BeforeEach
    void newTenant() {
        tenant = TenantFixtures.newTenant();
    }

    @Test
    void theRowFollowsTheDocumentThroughItsWholeLife() {
        UUID id = create("PHIEU-1", "5000");
        assertThat(row(id)).satisfies(row -> {
            assertThat(row.status()).isEqualTo("DRAFT");
            assertThat(row.docNo()).isNull();
            assertThat(row.summary()).isEqualTo("PHIEU-1");
            assertThat(row.amount()).isEqualByComparingTo("5000");
            assertThat(row.submittedBy()).isNull();
        });

        as(creator, () -> service.submit(id));
        assertThat(row(id).status()).isEqualTo("PENDING_APPROVAL");
        assertThat(row(id).submittedBy()).isEqualTo(creator);

        as(approver, () -> service.returnToDraft(id));
        assertThat(row(id).status()).isEqualTo("DRAFT");
        assertThat(row(id).submittedBy()).isNull();

        as(creator, () -> service.submit(id));
        UUID other = UUID.randomUUID();
        as(other, () -> service.approve(id));
        assertThat(row(id).status()).isEqualTo("APPROVED");
        assertThat(row(id).docNo()).startsWith("SV-2026-");

        as(other, () -> service.post(id));
        assertThat(row(id).status()).isEqualTo("POSTED");
        assertThat(row(id).version()).isEqualTo(versionOf(id));
    }

    @Test
    void deletingADraftRemovesTheRow() {
        UUID id = create("PHIEU-2", "100");
        long version = versionOf(id);
        as(creator, () -> {
            service.delete(id, version);
            return true;
        });
        assertThat(count(id)).isZero();
    }

    @Test
    void aRolledBackChangeLeavesNoTrace() {
        UUID id = create("PHIEU-3", "100");
        as(
                creator,
                () -> tx.execute(status -> {
                    service.submit(id);
                    entityManager.flush();
                    status.setRollbackOnly();
                    return true;
                }));
        assertThat(row(id).status()).isEqualTo("DRAFT");

        UUID[] lost = new UUID[1];
        as(
                creator,
                () -> tx.execute(status -> {
                    lost[0] = newVoucher("PHIEU-4", "100").requireId();
                    entityManager.flush();
                    status.setRollbackOnly();
                    return true;
                }));
        assertThat(count(lost[0])).isZero();
    }

    /** Phiên đã {@code clear()} giữa chừng: chứng từ rời khỏi phiên vẫn được ghi đúng trạng thái cuối. */
    @Test
    void aClearedSessionStillWritesTheFinalState() {
        UUID id = as(
                creator,
                () -> tx.execute(status -> {
                    UUID created = newVoucher("PHIEU-5", "700").requireId();
                    entityManager.flush();
                    entityManager.clear();
                    return created;
                }));
        assertThat(row(id).amount()).isEqualByComparingTo("700");
    }

    /** Đổi dòng con không đổi cột nào của chứng từ, nhưng phiên bản ở mục lục vẫn theo kịp. */
    @Test
    void changingALineRefreshesTheRow() {
        UUID id = create("PHIEU-6", "100");
        long before = row(id).version();
        long version = versionOf(id);
        as(creator, () -> service.addLine(id, version, 1, BigDecimal.ONE, BigDecimal.TEN));
        assertThat(row(id).version()).isEqualTo(versionOf(id)).isGreaterThan(before);
    }

    @Test
    void otherTenantsAndTheReportingRoleCannotRead() {
        UUID id = create("PHIEU-7", "100");
        assertThat(count(TenantFixtures.newTenant(), id)).isZero();
        assertThat(SqlStates.of(catchThrowable(() -> MepPostgres.jdbcAs(MepPostgres.READONLY)
                        .queryForObject("select count(*) from plt.document_index", Long.class))))
                .isEqualTo("42501");
    }

    @Test
    void theSummaryIsOneShortLine() {
        assertThat(DocumentIndexRow.shorten("  Mua\n  vật tư ")).isEqualTo("Mua vật tư");
        assertThat(DocumentIndexRow.shorten("   ")).isNull();
        assertThat(DocumentIndexRow.shorten("ă".repeat(500)))
                .hasSize(DocumentIndexRow.SUMMARY_LENGTH)
                .endsWith("…");
    }

    // ---- khai báo của từng loại ----

    /** 36 loại thật cộng chứng từ mẫu của test: thêm loại mới thì sửa số này và xem lại {@code confidentialAmount}. */
    @Test
    void salaryAmountsAreTheOnlyConfidentialOnes() {
        assertThat(types.all())
                .filteredOn(type -> !type.type().equals(SampleVoucher.DOCUMENT_TYPE))
                .hasSize(36);
        assertThat(types.all())
                .filteredOn(DocumentType::confidentialAmount)
                .extracting(DocumentType::type)
                .containsExactlyInAnyOrder("PAYROLL", "SALARY_ADVANCE");
    }

    @Test
    void everyTypeUsesPermissionsOfTheCatalog() {
        List<String> known =
                jdbc.sql("select code from plt.permission").query(String.class).list();
        for (DocumentType type : types.all()) {
            if (type.type().equals(SampleVoucher.DOCUMENT_TYPE)) {
                continue;
            }
            assertThat(known).as(type.type()).contains(type.readPermission(), type.approvePermission());
            if (type.amountPermission() != null) {
                assertThat(known).as(type.type()).contains(type.amountPermission());
            }
        }
    }

    /**
     * Mã chức năng khai ở chứng từ phải là mã mà service của chính nó đòi lúc duyệt. Service của một loại là lớp cùng gói có gọi
     * {@code DocumentLifecycle.approve}; gói có nhiều service thì lấy lớp có tên bắt đầu bằng tên chứng từ.
     */
    @Test
    void everyTypeDeclaresThePermissionItsServiceChecks() {
        Map<String, Map<String, Set<String>>> codesByPackage = new TreeMap<>();
        JavaClasses classes = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("vn.mep");
        for (JavaClass owner : classes) {
            boolean approves = owner.getMethodCallsFromSelf().stream()
                    .anyMatch(call -> call.getTargetOwner().isEquivalentTo(DocumentLifecycle.class)
                            && call.getTarget().getName().equals("approve"));
            if (approves) {
                codesByPackage
                        .computeIfAbsent(owner.getPackageName(), name -> new TreeMap<>())
                        .put(owner.getSimpleName(), approveCodes(owner));
            }
        }
        for (DocumentType type : types.all()) {
            if (type.type().equals(SampleVoucher.DOCUMENT_TYPE)) {
                continue;
            }
            Map<String, Set<String>> services =
                    codesByPackage.getOrDefault(type.entityClass().getPackageName(), Map.of());
            String own = type.entityClass().getSimpleName() + "Service";
            Set<String> codes = new TreeSet<>();
            if (services.containsKey(own)) {
                codes.addAll(services.get(own));
            } else {
                assertThat(services).as("service duyệt %s", type.type()).hasSize(1);
                services.values().forEach(codes::addAll);
            }
            assertThat(codes).as(type.type()).containsExactly(type.permissionBase());
        }
    }

    private static Set<String> approveCodes(JavaClass owner) {
        Set<String> codes = new TreeSet<>();
        for (JavaMethod method : owner.getMethods()) {
            if (method.isAnnotatedWith(PreAuthorize.class)) {
                Matcher matcher = APPROVE.matcher(
                        method.getAnnotationOfType(PreAuthorize.class).value());
                while (matcher.find()) {
                    codes.add(matcher.group(1));
                }
            }
        }
        return codes;
    }

    // ---- trợ giúp ----

    private UUID create(String code, String amount) {
        return as(creator, () -> newVoucher(code, amount)).requireId();
    }

    private SampleVoucher newVoucher(String code, String amount) {
        return service.create(SampleVoucherService.ORG_UNIT, LocalDate.of(2026, 3, 15), code, new BigDecimal(amount));
    }

    private Row row(UUID id) {
        return as(
                creator,
                () -> tx.execute(status -> jdbc.sql(
                                "select status, doc_no, summary, amount, submitted_by, doc_version as version"
                                        + " from plt.document_index where id = :id and document_type = 'SAMPLE_VOUCHER'")
                        .param("id", id)
                        .query((rs, n) -> new Row(
                                rs.getString(1),
                                rs.getString(2),
                                rs.getString(3),
                                rs.getBigDecimal(4),
                                rs.getObject(5, UUID.class),
                                rs.getLong(6)))
                        .single()));
    }

    private long versionOf(UUID id) {
        return as(
                creator,
                () -> tx.execute(status -> jdbc.sql("select version from tst.sample_voucher where id = :id")
                        .param("id", id)
                        .query(Long.class)
                        .single()));
    }

    private long count(UUID id) {
        return count(tenant, id);
    }

    private long count(UUID ofTenant, UUID id) {
        return TenantContext.callAs(
                ofTenant,
                creator,
                () -> tx.execute(status -> jdbc.sql("select count(*) from plt.document_index where id = :id")
                        .param("id", id)
                        .query(Long.class)
                        .single()));
    }

    private <T> T as(UUID user, Supplier<T> action) {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(TestPrincipals.user(
                tenant, user, "tst.voucher:create", "tst.voucher:approve", "tst.voucher:post", "tst.voucher:update"));
        SecurityContextHolder.setContext(context);
        try {
            return TenantContext.callAs(tenant, user, action);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
