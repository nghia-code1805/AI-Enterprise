package vn.mep.accounting.internal.voucher;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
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
import org.jspecify.annotations.Nullable;
import vn.mep.accounting.internal.gl.LedgerLine;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentEntity;
import vn.mep.platform.kernel.RetentionClass;

/**
 * Phiếu kế toán, ánh xạ {@code acc.journal_voucher} (ADR 0032): chứng từ loại {@value #DOCUMENT_TYPE}, số {@code PKT-<năm>-<6 chữ số>}
 * cấp khi duyệt, lưu {@code R10}, tách nhiệm {@code FULL}, chọn luồng duyệt theo tổng Nợ. Dòng ở collection nghịch đảo
 * ({@code mappedBy}), chỉ đổi qua {@link #replaceLines} khi còn nháp. Phiếu đảo ({@code reversal_of_id}) lập bằng
 * {@link #reversalOf} và không sửa được.
 */
@Entity
@Table(schema = "acc", name = "journal_voucher")
@AuditTrail
public class JournalVoucher extends DocumentEntity {

    /** Mã loại chứng từ (khóa của bộ cấp số và luồng duyệt). */
    public static final String DOCUMENT_TYPE = "JOURNAL_VOUCHER";

    @Column(name = "description", nullable = false)
    private String description;

    /** Dòng của phiếu (phía nghịch đảo); nạp lười, lưu và xóa theo phiếu. */
    @OneToMany(mappedBy = "journalVoucher", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<JournalVoucherLine> lines = new ArrayList<>();

    /** Phiếu đảo của chứng từ này, kể cả còn nháp; service điền khi trả ra ngoài, không phải cột. */
    @Transient
    private @Nullable UUID reversedById;

    /** Dành cho JPA. */
    protected JournalVoucher() {
        this.description = "";
    }

    /** Phiếu nháp mới với các dòng {@code lines} (đánh số từ 1). */
    JournalVoucher(UUID orgUnitId, LocalDate docDate, String description, List<LedgerLine> lines) {
        super(orgUnitId, docDate, RetentionClass.R10);
        this.description = Objects.requireNonNull(description, "description");
        replaceLines(lines);
    }

    /**
     * Phiếu đảo nháp của {@code original}: dòng đổi bên Nợ/Có, cùng đơn vị, ngày {@code docDate}. Người gọi đã kiểm phiếu gốc
     * đã ghi sổ và chưa có phiếu đảo.
     */
    static JournalVoucher reversalOf(JournalVoucher original, LocalDate docDate, String description) {
        JournalVoucher reversal = new JournalVoucher(
                original.getOrgUnitId(),
                docDate,
                description,
                original.sortedLines().stream()
                        .map(line -> line.toLedgerLine().reversed())
                        .toList());
        reversal.reverseOf(original.requireId());
        return reversal;
    }

    @Override
    public String documentType() {
        return DOCUMENT_TYPE;
    }

    @Override
    public String numberPrefix() {
        return "PKT";
    }

    @Override
    public String permissionBase() {
        return "accounting.journal";
    }

    @Override
    public String documentSummary() {
        return description;
    }

    /** Giá trị chọn luồng duyệt theo hạn mức: tổng Nợ của phiếu. */
    @Override
    public BigDecimal approvalAmount() {
        return totalDebit();
    }

    /** Nội dung băm lúc ghi sổ: cột của phiếu, số chứng từ và các dòng theo số dòng. */
    @Override
    public Object contentForHash() {
        Map<String, @Nullable Object> content = new LinkedHashMap<>();
        content.put("docNo", getDocNo());
        content.put("docDate", getDocDate());
        content.put("orgUnitId", getOrgUnitId());
        content.put("description", description);
        content.put("reversalOfId", getReversalOfId());
        content.put(
                "lines",
                sortedLines().stream().map(JournalVoucherLine::contentForHash).toList());
        return content;
    }

    public String getDescription() {
        return description;
    }

    /** Dòng theo số dòng (chỉ đọc). */
    public List<JournalVoucherLine> sortedLines() {
        List<JournalVoucherLine> sorted = new ArrayList<>(lines);
        sorted.sort(Comparator.comparingInt(JournalVoucherLine::getLineNo));
        return Collections.unmodifiableList(sorted);
    }

    /** Dòng dưới dạng đầu vào của sổ cái, theo số dòng. */
    public List<LedgerLine> ledgerLines() {
        return sortedLines().stream().map(JournalVoucherLine::toLedgerLine).toList();
    }

    public BigDecimal totalDebit() {
        return lines.stream().map(JournalVoucherLine::getDebit).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** Sửa phần đầu của phiếu nháp. */
    void changeHeader(UUID orgUnitId, LocalDate docDate, String description) {
        requireDraft();
        changeOrgUnit(orgUnitId);
        changeDocDate(docDate);
        this.description = Objects.requireNonNull(description, "description");
    }

    /**
     * Thay cả bộ dòng của phiếu nháp. Dòng số {@code i} đã có thì sửa tại chỗ, thiếu thì thêm, thừa thì xóa: số dòng không bao giờ
     * vừa xóa vừa thêm trong một lần nên không đụng chỉ mục duy nhất {@code (phiếu, số dòng)} (Hibernate ghi {@code insert}
     * trước {@code delete}).
     */
    void replaceLines(List<LedgerLine> newLines) {
        requireDraft();
        List<JournalVoucherLine> current = new ArrayList<>(sortedLines());
        for (int i = 0; i < newLines.size(); i++) {
            if (i < current.size()) {
                current.get(i).change(newLines.get(i));
            } else {
                lines.add(new JournalVoucherLine(this, i + 1, newLines.get(i)));
            }
        }
        for (int i = newLines.size(); i < current.size(); i++) {
            lines.remove(current.get(i));
        }
    }

    public @Nullable UUID getReversedById() {
        return reversedById;
    }

    void showReversedBy(@Nullable UUID reversalId) {
        this.reversedById = reversalId;
    }
}
