package vn.mep.platform.kernel;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import vn.mep.accounting.internal.AccountingErrorCode;
import vn.mep.finance.internal.FinanceErrorCode;
import vn.mep.hr.internal.HrErrorCode;
import vn.mep.inventory.internal.InventoryErrorCode;
import vn.mep.maintenance.internal.MaintenanceErrorCode;
import vn.mep.manufacturing.internal.ManufacturingErrorCode;
import vn.mep.masterdata.internal.MasterDataErrorCode;
import vn.mep.platform.internal.account.AccountRequestErrorCode;
import vn.mep.platform.internal.approval.ApprovalErrorCode;
import vn.mep.platform.internal.iam.AccessErrorCode;
import vn.mep.platform.internal.importing.ImportErrorCode;
import vn.mep.platform.internal.legalparam.LegalParamErrorCode;
import vn.mep.platform.internal.tenant.TenantErrorCode;
import vn.mep.purchasing.internal.PurchasingErrorCode;
import vn.mep.quality.internal.QualityErrorCode;
import vn.mep.reporting.internal.ReportingErrorCode;
import vn.mep.sales.internal.SalesErrorCode;

/**
 * Mã lỗi dùng chung ở {@code kernel} ({@link CommonErrorCode}, nhóm {@code API}, và {@link DocumentErrorCode}, nhóm {@code PLT})
 * khớp {@code docs/api/ma-loi.md} theo cả hai chiều: mỗi mã có một dòng bảng, và mỗi dòng bảng của hai nhóm này còn mã trong
 * enum. Enum mã lỗi riêng của module nghiệp vụ (đặt ở {@code internal} của module, ADR 0014) tự giữ khớp bảng: thêm test cùng
 * kiểu khi có enum đầu tiên.
 */
class ErrorCodeCatalogTest {

    private static final Pattern CODE_FORMAT = Pattern.compile("^MEP-[A-Z]{2,4}-[A-Z0-9]+(-[A-Z0-9]+)*$");

    /** Dòng bảng của mã dùng chung: ô đầu là mã trong dấu backtick, thuộc nhóm {@code API} hoặc {@code PLT}. */
    private static final Pattern CATALOG_ROW =
            Pattern.compile("^\\| `(MEP-(?:API|PLT|MD|ACC|FIN|INV|PUR|SAL|MFG|HR|QMS|BI|MNT)-[A-Z0-9-]+)` \\|");

    /** Mọi mã của hai enum, theo thứ tự khai báo. */
    private static List<ErrorCode> allCodes() {
        return Stream.<ErrorCode[]>of(
                        CommonErrorCode.values(),
                        DocumentErrorCode.values(),
                        AccessErrorCode.values(),
                        TenantErrorCode.values(),
                        ApprovalErrorCode.values(),
                        LegalParamErrorCode.values(),
                        AccountRequestErrorCode.values(),
                        ImportErrorCode.values(),
                        MasterDataErrorCode.values(),
                        AccountingErrorCode.values(),
                        FinanceErrorCode.values(),
                        InventoryErrorCode.values(),
                        PurchasingErrorCode.values(),
                        SalesErrorCode.values(),
                        ManufacturingErrorCode.values(),
                        HrErrorCode.values(),
                        QualityErrorCode.values(),
                        ReportingErrorCode.values(),
                        MaintenanceErrorCode.values())
                .flatMap(Stream::of)
                .toList();
    }

    @Test
    void codesMatchTheConventionAndAreUniqueAcrossEnums() {
        Set<String> seen = new HashSet<>();
        for (ErrorCode errorCode : allCodes()) {
            assertThat(errorCode.code()).as("mã của %s", errorCode).matches(CODE_FORMAT);
            assertThat(seen.add(errorCode.code()))
                    .as("mã %s không được trùng giữa các enum", errorCode.code())
                    .isTrue();
        }
    }

    @Test
    void everyCodeStartsWithTheGroupOfItsEnum() {
        for (CommonErrorCode errorCode : CommonErrorCode.values()) {
            assertThat(errorCode.code())
                    .as("mã của %s bắt đầu bằng nhóm API", errorCode)
                    .startsWith("MEP-API-");
        }
        for (DocumentErrorCode errorCode : DocumentErrorCode.values()) {
            assertThat(errorCode.code())
                    .as("mã của %s bắt đầu bằng nhóm PLT", errorCode)
                    .startsWith("MEP-PLT-");
        }
        for (AccessErrorCode errorCode : AccessErrorCode.values()) {
            assertThat(errorCode.code())
                    .as("mã của %s bắt đầu bằng nhóm PLT", errorCode)
                    .startsWith("MEP-PLT-");
        }
        for (TenantErrorCode errorCode : TenantErrorCode.values()) {
            assertThat(errorCode.code())
                    .as("mã của %s bắt đầu bằng nhóm PLT", errorCode)
                    .startsWith("MEP-PLT-");
        }
        for (ApprovalErrorCode errorCode : ApprovalErrorCode.values()) {
            assertThat(errorCode.code())
                    .as("mã của %s bắt đầu bằng nhóm PLT", errorCode)
                    .startsWith("MEP-PLT-");
        }
        for (LegalParamErrorCode errorCode : LegalParamErrorCode.values()) {
            assertThat(errorCode.code())
                    .as("mã của %s bắt đầu bằng nhóm PLT", errorCode)
                    .startsWith("MEP-PLT-");
        }
        for (AccountRequestErrorCode errorCode : AccountRequestErrorCode.values()) {
            assertThat(errorCode.code())
                    .as("mã của %s bắt đầu bằng nhóm PLT", errorCode)
                    .startsWith("MEP-PLT-");
        }
        for (ImportErrorCode errorCode : ImportErrorCode.values()) {
            assertThat(errorCode.code())
                    .as("mã của %s bắt đầu bằng nhóm PLT", errorCode)
                    .startsWith("MEP-PLT-");
        }
        for (MasterDataErrorCode errorCode : MasterDataErrorCode.values()) {
            assertThat(errorCode.code())
                    .as("mã của %s bắt đầu bằng nhóm MD", errorCode)
                    .startsWith("MEP-MD-");
        }
        for (AccountingErrorCode errorCode : AccountingErrorCode.values()) {
            assertThat(errorCode.code())
                    .as("mã của %s bắt đầu bằng nhóm ACC", errorCode)
                    .startsWith("MEP-ACC-");
        }
        for (FinanceErrorCode errorCode : FinanceErrorCode.values()) {
            assertThat(errorCode.code())
                    .as("mã của %s bắt đầu bằng nhóm FIN", errorCode)
                    .startsWith("MEP-FIN-");
        }
        for (InventoryErrorCode errorCode : InventoryErrorCode.values()) {
            assertThat(errorCode.code())
                    .as("mã của %s bắt đầu bằng nhóm INV", errorCode)
                    .startsWith("MEP-INV-");
        }
        for (PurchasingErrorCode errorCode : PurchasingErrorCode.values()) {
            assertThat(errorCode.code())
                    .as("mã của %s bắt đầu bằng nhóm PUR", errorCode)
                    .startsWith("MEP-PUR-");
        }
        for (SalesErrorCode errorCode : SalesErrorCode.values()) {
            assertThat(errorCode.code())
                    .as("mã của %s bắt đầu bằng nhóm SAL", errorCode)
                    .startsWith("MEP-SAL-");
        }
        for (ManufacturingErrorCode errorCode : ManufacturingErrorCode.values()) {
            assertThat(errorCode.code())
                    .as("mã của %s bắt đầu bằng nhóm MFG", errorCode)
                    .startsWith("MEP-MFG-");
        }
        for (HrErrorCode errorCode : HrErrorCode.values()) {
            assertThat(errorCode.code())
                    .as("mã của %s bắt đầu bằng nhóm HR", errorCode)
                    .startsWith("MEP-HR-");
        }
        for (QualityErrorCode errorCode : QualityErrorCode.values()) {
            assertThat(errorCode.code())
                    .as("mã của %s bắt đầu bằng nhóm QMS", errorCode)
                    .startsWith("MEP-QMS-");
        }
        for (ReportingErrorCode errorCode : ReportingErrorCode.values()) {
            assertThat(errorCode.code())
                    .as("mã của %s bắt đầu bằng nhóm BI", errorCode)
                    .startsWith("MEP-BI-");
        }
        for (MaintenanceErrorCode errorCode : MaintenanceErrorCode.values()) {
            assertThat(errorCode.code())
                    .as("mã của %s bắt đầu bằng nhóm MNT", errorCode)
                    .startsWith("MEP-MNT-");
        }
    }

    @Test
    void titlesAreVietnameseAndStatusesAreHttpErrors() {
        for (ErrorCode errorCode : allCodes()) {
            assertThat(errorCode.title()).as("tiêu đề của %s", errorCode.code()).isNotBlank();
            assertThat(errorCode.httpStatus())
                    .as("status của %s", errorCode.code())
                    .isBetween(400, 599);
            // Tiêu đề viết tiếng Việt có dấu: mỗi tiêu đề phải chứa ít nhất một ký tự ngoài ASCII (chặn lỡ viết tiếng
            // Anh).
            assertThat(errorCode.title()).as("tiêu đề của %s", errorCode.code()).matches(".*[^\\x00-\\x7F].*");
        }
    }

    /** Mã của khung chứng từ giữ đúng status ghi ở {@code docs/api/ma-loi.md} (giao diện rẽ nhánh theo mã, không theo status). */
    @Test
    void documentCodesKeepTheirPublishedStatuses() {
        assertThat(DocumentErrorCode.DOCUMENT_INVALID_STATE.code()).isEqualTo("MEP-PLT-DOCUMENT-INVALID-STATE");
        assertThat(DocumentErrorCode.DOCUMENT_INVALID_STATE.httpStatus()).isEqualTo(409);
        assertThat(DocumentErrorCode.SELF_APPROVAL.code()).isEqualTo("MEP-PLT-SELF-APPROVAL");
        assertThat(DocumentErrorCode.SELF_APPROVAL.httpStatus()).isEqualTo(403);
        assertThat(DocumentErrorCode.NUMBERING_UNAVAILABLE.code()).isEqualTo("MEP-PLT-NUMBERING-UNAVAILABLE");
        assertThat(DocumentErrorCode.NUMBERING_UNAVAILABLE.httpStatus()).isEqualTo(503);
    }

    /**
     * Mỗi mã của enum có một dòng riêng ở bảng của {@code docs/api/ma-loi.md}: neo vào ô đầu của dòng bảng
     * ({@code | `MEP-API-X` |}), không chỉ nhắc tới mã ở đâu đó trong văn bản.
     */
    @Test
    void everyCodeIsListedInTheCatalog() throws IOException {
        Path catalog = findCatalog();
        List<String> lines = Files.readAllLines(catalog, StandardCharsets.UTF_8);

        List<String> missing = allCodes().stream()
                .map(ErrorCode::code)
                .filter(code -> lines.stream().noneMatch(line -> line.startsWith("| `" + code + "` |")))
                .toList();

        assertThat(missing)
                .as("Mã lỗi có trong CommonErrorCode hoặc DocumentErrorCode nhưng chưa có dòng bảng ở %s", catalog)
                .isEmpty();
    }

    /** Chiều ngược lại: mã {@code MEP-API-*} hay {@code MEP-PLT-*} có ở bảng nhưng không còn trong enum là tài liệu nói dối. */
    @Test
    void everyCatalogedApiAndPltCodeExistsInAnEnum() throws IOException {
        Path catalog = findCatalog();
        Set<String> inEnums = allCodes().stream().map(ErrorCode::code).collect(Collectors.toSet());

        List<String> cataloged = new ArrayList<>();
        for (String line : Files.readAllLines(catalog, StandardCharsets.UTF_8)) {
            Matcher matcher = CATALOG_ROW.matcher(line);
            if (matcher.find()) {
                cataloged.add(matcher.group(1));
            }
        }

        assertThat(cataloged)
                .as("các dòng mã MEP-API-* và MEP-PLT-* của bảng ở %s", catalog)
                .isNotEmpty();
        assertThat(cataloged)
                .as(
                        "Mã MEP-API-* hoặc MEP-PLT-* có ở %s nhưng không có trong CommonErrorCode/DocumentErrorCode/AccessErrorCode/TenantErrorCode/ApprovalErrorCode/LegalParamErrorCode/AccountRequestErrorCode/ImportErrorCode/MasterDataErrorCode/AccountingErrorCode/FinanceErrorCode/InventoryErrorCode/PurchasingErrorCode/SalesErrorCode/ManufacturingErrorCode/HrErrorCode/QualityErrorCode/ReportingErrorCode",
                        catalog)
                .allMatch(inEnums::contains);
        assertThat(cataloged.stream().filter(code -> code.startsWith("MEP-PLT-")))
                .as("mã nhóm PLT ở bảng")
                .containsExactlyInAnyOrderElementsOf(inEnums.stream()
                        .filter(code -> code.startsWith("MEP-PLT-"))
                        .toList());
        assertThat(cataloged.stream().filter(code -> code.startsWith("MEP-MD-")))
                .as("mã nhóm MD ở bảng")
                .containsExactlyInAnyOrderElementsOf(inEnums.stream()
                        .filter(code -> code.startsWith("MEP-MD-"))
                        .toList());
        assertThat(cataloged.stream().filter(code -> code.startsWith("MEP-ACC-")))
                .as("mã nhóm ACC ở bảng")
                .containsExactlyInAnyOrderElementsOf(inEnums.stream()
                        .filter(code -> code.startsWith("MEP-ACC-"))
                        .toList());
        assertThat(cataloged.stream().filter(code -> code.startsWith("MEP-FIN-")))
                .as("mã nhóm FIN ở bảng")
                .containsExactlyInAnyOrderElementsOf(inEnums.stream()
                        .filter(code -> code.startsWith("MEP-FIN-"))
                        .toList());
        assertThat(cataloged.stream().filter(code -> code.startsWith("MEP-INV-")))
                .as("mã nhóm INV ở bảng")
                .containsExactlyInAnyOrderElementsOf(inEnums.stream()
                        .filter(code -> code.startsWith("MEP-INV-"))
                        .toList());
        assertThat(cataloged.stream().filter(code -> code.startsWith("MEP-PUR-")))
                .as("mã nhóm PUR ở bảng")
                .containsExactlyInAnyOrderElementsOf(inEnums.stream()
                        .filter(code -> code.startsWith("MEP-PUR-"))
                        .toList());
        assertThat(cataloged.stream().filter(code -> code.startsWith("MEP-SAL-")))
                .as("mã nhóm SAL ở bảng")
                .containsExactlyInAnyOrderElementsOf(inEnums.stream()
                        .filter(code -> code.startsWith("MEP-SAL-"))
                        .toList());
        for (String group : List.of("MEP-MFG-", "MEP-HR-")) {
            assertThat(cataloged.stream().filter(code -> code.startsWith(group)))
                    .as("mã nhóm %s ở bảng", group)
                    .containsExactlyInAnyOrderElementsOf(inEnums.stream()
                            .filter(code -> code.startsWith(group))
                            .toList());
        }
    }

    /** Đi ngược từ thư mục chạy test (surefire chạy ở {@code mep-core}) tới thư mục chứa {@code docs/api/ma-loi.md}. */
    private static Path findCatalog() {
        Path directory = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        for (Path candidate = directory; candidate != null; candidate = candidate.getParent()) {
            Path catalog = candidate.resolve("docs").resolve("api").resolve("ma-loi.md");
            if (Files.isRegularFile(catalog)) {
                return catalog;
            }
        }
        throw new AssertionError("Không tìm thấy docs/api/ma-loi.md khi đi ngược từ " + directory
                + ": danh mục mã lỗi phải nằm ở docs/api/ma-loi.md của repo.");
    }
}
