package vn.mep.testsupport.sample;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.DocumentEntity;
import vn.mep.platform.kernel.RetentionClass;

/**
 * Chứng từ mẫu theo khung chứng từ, ánh xạ {@code tst.sample_voucher}: kế thừa {@link DocumentEntity} (cột chứng từ,
 * vòng đời, hạn lưu, mã băm) và thêm cột nghiệp vụ {@code code}, {@code amount} cùng các dòng
 * ({@link SampleVoucherLine}). Mô phỏng một loại chứng từ thật (đơn bán, phiếu kho…) để kiểm khung trước GĐ 1–2:
 * <ul>
 *   <li>mọi hàm sửa gọi {@code requireDraft()} qua {@link DocumentEntity} (chứng từ không còn là nháp thì
 *       {@code DOCUMENT_INVALID_STATE});</li>
 *   <li>dòng nằm ở collection <b>nghịch đảo</b> ({@code mappedBy}): nhật ký thay đổi từ chối collection sở hữu của thực thể
 *       {@code @AuditTrail}; phía sở hữu là {@code SampleVoucherLine.sampleVoucher};</li>
 *   <li>sửa dòng đi qua chứng từ gốc ({@link #editLine}) và nạp gốc bằng
 *       {@link SampleVoucherRepository#findForLineEdit} (khóa {@code PESSIMISTIC_FORCE_INCREMENT}, xem Javadoc của
 *       {@code DocumentEntity}).</li>
 * </ul>
 */
@Entity
@Table(schema = "tst", name = "sample_voucher")
@AuditTrail
public class SampleVoucher extends DocumentEntity {

    /** Mã loại chứng từ của khung (khóa của bộ cấp số). */
    public static final String DOCUMENT_TYPE = "SAMPLE_VOUCHER";

    /**
     * Loại luồng của phiếu "ngoại lệ" (mã bắt đầu bằng {@link #EXCEPTION_CODE_PREFIX}): duyệt theo luồng riêng và chỉ theo luồng
     * đã cấu hình ({@code approvalFlowType}, {@code requiresConfiguredFlow}; GĐ 2 D-9). Mã là cột đã lưu nên ổn định suốt lượt
     * trình.
     */
    public static final String EXCEPTION_FLOW_TYPE = "SAMPLE_VOUCHER_EXCEPTION";

    public static final String EXCEPTION_CODE_PREFIX = "EXC";

    @Column(name = "code", nullable = false, length = 30)
    private String code;

    @Column(name = "amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal amount;

    /** Dòng của chứng từ (phía nghịch đảo); nạp lười, lưu/xóa theo chứng từ. */
    @OneToMany(mappedBy = "sampleVoucher", cascade = CascadeType.ALL)
    private List<SampleVoucherLine> lines = new ArrayList<>();

    /** Dành cho JPA. */
    protected SampleVoucher() {
        this.code = "";
        this.amount = BigDecimal.ZERO;
    }

    public SampleVoucher(UUID orgUnitId, LocalDate docDate, String code, BigDecimal amount) {
        super(orgUnitId, docDate, RetentionClass.R10);
        this.code = Objects.requireNonNull(code, "code");
        this.amount = Amounts.vnd(Objects.requireNonNull(amount, "amount"));
    }

    @Override
    public String documentType() {
        return DOCUMENT_TYPE;
    }

    @Override
    public String numberPrefix() {
        return "SV";
    }

    @Override
    public String permissionBase() {
        return "tst.voucher";
    }

    @Override
    public String documentSummary() {
        return code;
    }

    @Override
    public String approvalFlowType() {
        return isException() ? EXCEPTION_FLOW_TYPE : DOCUMENT_TYPE;
    }

    @Override
    public List<String> exceptionFlowTypes() {
        return List.of(EXCEPTION_FLOW_TYPE);
    }

    @Override
    public boolean requiresConfiguredFlow() {
        return isException();
    }

    private boolean isException() {
        return code.startsWith(EXCEPTION_CODE_PREFIX);
    }

    /** Giá trị để chọn luồng duyệt theo hạn mức: chính số tiền của chứng từ. */
    @Override
    public BigDecimal approvalAmount() {
        return amount;
    }

    /**
     * Nội dung băm lúc ghi sổ: cột nghiệp vụ, số chứng từ và các dòng theo số dòng. Mọi số tiền, số lượng, đơn giá đã qua
     * {@code Amounts} ở hàm khởi tạo và hàm sửa nên bằng giá trị lưu ở cột ({@code numeric} cùng scale). {@code Map} nên thứ tự khóa không ảnh
     * hưởng mã băm (JSON chuẩn tắc sắp khóa theo chữ cái).
     */
    @Override
    public Object contentForHash() {
        Map<String, Object> content = new LinkedHashMap<>();
        content.put("code", code);
        content.put("amount", amount);
        content.put("docDate", getDocDate());
        content.put("docNo", getDocNo());
        content.put("orgUnitId", getOrgUnitId());
        content.put(
                "lines",
                lines.stream()
                        .sorted(Comparator.comparingInt(SampleVoucherLine::getLineNo))
                        .map(SampleVoucherLine::contentForHash)
                        .toList());
        return content;
    }

    public String getCode() {
        return code;
    }

    public void rename(String newCode) {
        requireDraft();
        this.code = Objects.requireNonNull(newCode, "newCode");
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public void changeAmount(BigDecimal newAmount) {
        requireDraft();
        this.amount = Amounts.vnd(Objects.requireNonNull(newAmount, "newAmount"));
    }

    /** Đổi ngày chứng từ (chỉ khi còn nháp). */
    public void moveTo(LocalDate newDocDate) {
        changeDocDate(newDocDate);
    }

    /** Danh sách dòng (chỉ đọc). */
    public List<SampleVoucherLine> getLines() {
        return Collections.unmodifiableList(lines);
    }

    /** Thêm một dòng (chỉ khi còn nháp); thành tiền của dòng làm tròn VND một lần bởi {@code Amounts}. */
    public SampleVoucherLine addLine(int lineNo, BigDecimal quantity, BigDecimal unitPrice) {
        requireDraft();
        SampleVoucherLine line = new SampleVoucherLine(this, lineNo, quantity, unitPrice);
        lines.add(line);
        return line;
    }

    /**
     * Sửa dòng {@code lineNo} (chỉ khi còn nháp). Người gọi nạp chứng từ này bằng
     * {@link SampleVoucherRepository#findForLineEdit} trước khi gọi, để {@code version} của gốc tăng và các lần sửa dòng
     * đồng thời xếp hàng thay vì deadlock.
     *
     * @throws BusinessException {@code NOT_FOUND} khi không có dòng đó
     */
    public SampleVoucherLine editLine(int lineNo, BigDecimal quantity, BigDecimal unitPrice) {
        requireDraft();
        SampleVoucherLine line = lines.stream()
                .filter(candidate -> candidate.getLineNo() == lineNo)
                .findFirst()
                .orElseThrow(() -> new BusinessException(CommonErrorCode.NOT_FOUND, "Không có dòng số " + lineNo));
        line.change(quantity, unitPrice);
        return line;
    }
}
