package vn.mep.inventory.internal.movement;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.DiscriminatorColumn;
import jakarta.persistence.DiscriminatorType;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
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
import vn.mep.inventory.MoveDirection;
import vn.mep.inventory.MoveType;
import vn.mep.inventory.StockPartnerType;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentEntity;
import vn.mep.platform.kernel.DocumentParty;
import vn.mep.platform.kernel.RetentionClass;

/**
 * Phiếu kho (ADR 0046, thiết kế GĐ 2 mục 4): một bảng {@code inv.stock_move} cho ba loại chứng từ, phân biệt bằng cột
 * {@code direction} (single table, phương án dự phòng của D-2): mỗi lớp con trả một {@code documentType()} và mã số riêng
 * nên ba dãy số độc lập. Đơn vị của phiếu là đơn vị của kho (kho đi của phiếu chuyển). Thủ kho xác nhận bằng duyệt; duyệt đủ
 * cấp thì tồn, giá trị và lớp giá đổi trong cùng transaction rồi phiếu sang {@code POSTED}.
 * <p>
 * Phiếu đảo ({@code reversal_of_id}) cùng lớp, cùng kho, dòng chép dòng gốc ({@code original_line_id}) và không sửa được; ghi sổ
 * phiếu đảo hoàn lại đúng số lượng và giá trị của phiếu gốc.
 */
@Entity
@Table(schema = "inv", name = "stock_move")
@Inheritance(strategy = InheritanceType.SINGLE_TABLE)
@DiscriminatorColumn(name = "direction", discriminatorType = DiscriminatorType.STRING)
@AuditTrail
public abstract class StockMove extends DocumentEntity {

    /** Loại luồng duyệt của phiếu xuất vượt định mức lệnh sản xuất (ADR 0051); bắt buộc có luồng cấu hình. */
    public static final String OVER_NORM_FLOW_TYPE = "STOCK_ISSUE_OVER_NORM";

    /** Cột phân biệt, ánh xạ chỉ đọc để lọc danh sách theo hướng (Hibernate tự ghi nó theo lớp con). */
    @Column(name = "direction", insertable = false, updatable = false)
    private @Nullable String directionColumn;

    @Column(name = "move_type", nullable = false, updatable = false)
    private String moveType;

    @Column(name = "warehouse_id", nullable = false)
    private UUID warehouseId;

    @Column(name = "to_warehouse_id")
    private @Nullable UUID toWarehouseId;

    @Column(name = "source_doc_type", length = 30, updatable = false)
    private @Nullable String sourceDocType;

    @Column(name = "source_doc_id", updatable = false)
    private @Nullable UUID sourceDocId;

    @Enumerated(EnumType.STRING)
    @Column(name = "partner_type")
    private @Nullable StockPartnerType partnerType;

    @Column(name = "partner_id")
    private @Nullable UUID partnerId;

    @Column(name = "note")
    private @Nullable String note;

    /** Đơn vị của chứng từ nguồn, hoặc của kho đến với phiếu chuyển; không vào mã băm. */
    @Column(name = "related_org_unit_id")
    private @Nullable UUID relatedOrgUnitId;

    @Column(name = "source_exception", nullable = false)
    private boolean sourceException;

    @OneToMany(mappedBy = "stockMove", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<StockMoveLine> lines = new ArrayList<>();

    /**
     * Đầu phiếu.
     *
     * @param orgUnitId     đơn vị của kho (kho đi)
     * @param docDate       ngày phiếu
     * @param moveType      loại nghiệp vụ, quyết định lớp con
     * @param warehouseId   kho nhập, kho xuất, hoặc kho đi
     * @param toWarehouseId kho đến, chỉ phiếu chuyển
     * @param sourceDocType loại chứng từ nguồn
     * @param sourceDocId   chứng từ nguồn
     * @param partnerType   loại đối tác (thông tin)
     * @param partnerId     đối tác
     * @param note          ghi chú
     * @param relatedOrgUnitId đơn vị khác cũng xem được phiếu: của chứng từ nguồn, hoặc của kho đến
     */
    record Header(
            UUID orgUnitId,
            LocalDate docDate,
            MoveType moveType,
            UUID warehouseId,
            @Nullable UUID toWarehouseId,
            @Nullable String sourceDocType,
            @Nullable UUID sourceDocId,
            @Nullable StockPartnerType partnerType,
            @Nullable UUID partnerId,
            @Nullable String note,
            @Nullable UUID relatedOrgUnitId) {

        Header {
            Objects.requireNonNull(orgUnitId, "orgUnitId");
            Objects.requireNonNull(docDate, "docDate");
            Objects.requireNonNull(moveType, "moveType");
            Objects.requireNonNull(warehouseId, "warehouseId");
        }
    }

    protected StockMove() {
        this.moveType = "";
        this.warehouseId = new UUID(0, 0);
    }

    StockMove(Header header, List<StockMoveLine.Content> lines) {
        super(header.orgUnitId(), header.docDate(), RetentionClass.R10);
        if (header.moveType().direction() != direction()) {
            throw new IllegalArgumentException("Loại " + header.moveType() + " không thuộc hướng " + direction() + ".");
        }
        this.moveType = header.moveType().column();
        this.warehouseId = header.warehouseId();
        this.toWarehouseId = header.toWarehouseId();
        this.sourceDocType = header.sourceDocType();
        this.sourceDocId = header.sourceDocId();
        this.partnerType = header.partnerType();
        this.partnerId = header.partnerId();
        this.note = header.note();
        this.relatedOrgUnitId = header.relatedOrgUnitId();
        replaceLines(lines);
    }

    /** Phiếu mới của lớp con theo hướng của loại nghiệp vụ. */
    static StockMove create(Header header, List<StockMoveLine.Content> lines) {
        return switch (header.moveType().direction()) {
            case RECEIPT -> new StockReceipt(header, lines);
            case ISSUE -> new StockIssue(header, lines);
            case TRANSFER -> new StockTransfer(header, lines);
        };
    }

    /** Phiếu đảo nháp của phiếu đã ghi sổ: cùng lớp, cùng kho, dòng chép dòng gốc. */
    static StockMove reversalOf(StockMove original, LocalDate docDate, String note) {
        Header header = new Header(
                original.getOrgUnitId(),
                docDate,
                original.getMoveType(),
                original.warehouseId,
                original.toWarehouseId,
                original.sourceDocType,
                original.sourceDocId,
                original.partnerType,
                original.partnerId,
                note,
                original.relatedOrgUnitId);
        List<StockMoveLine.Content> lines = original.sortedLines().stream()
                .map(StockMoveLine::reversalContent)
                .toList();
        StockMove reversal = create(header, lines);
        reversal.reverseOf(original.requireId());
        return reversal;
    }

    /** Hướng của phiếu (giá trị cột phân biệt). */
    public abstract MoveDirection direction();

    @Override
    public String documentType() {
        return direction().documentType();
    }

    @Override
    public String numberPrefix() {
        return direction().numberPrefix();
    }

    @Override
    public String permissionBase() {
        return "inventory.stock-move";
    }

    @Override
    public @Nullable String documentSummary() {
        return note != null
                ? note
                : switch (getMoveType()) {
                    case OPENING -> "Nhập tồn đầu kỳ";
                    case TRANSFER -> "Chuyển kho";
                    case OVERHEAD -> "Xuất dùng chung";
                    default -> null;
                };
    }

    @Override
    public @Nullable DocumentParty documentParty() {
        UUID partner = partnerId;
        if (partner == null) {
            return null;
        }
        return new DocumentParty(
                partnerType == StockPartnerType.CUSTOMER ? DocumentParty.CUSTOMER : DocumentParty.SUPPLIER, partner);
    }

    @Override
    public @Nullable UUID relatedOrgUnitId() {
        return relatedOrgUnitId;
    }

    @Override
    public String amountPermission() {
        return "inventory.cost:read";
    }

    /** Phiếu ngoại lệ đi luồng riêng; dấu ngoại lệ đặt lúc trình nên ổn định suốt một lượt trình. */
    @Override
    public String approvalFlowType() {
        return sourceException ? OVER_NORM_FLOW_TYPE : documentType();
    }

    @Override
    public boolean requiresConfiguredFlow() {
        return sourceException;
    }

    @Override
    public Object contentForHash() {
        Map<String, @Nullable Object> content = new LinkedHashMap<>();
        content.put("docNo", getDocNo());
        content.put("docDate", getDocDate());
        content.put("orgUnitId", getOrgUnitId());
        content.put("direction", direction().name());
        content.put("moveType", moveType);
        content.put("warehouseId", warehouseId);
        content.put("toWarehouseId", toWarehouseId);
        content.put("sourceDocType", sourceDocType);
        content.put("sourceDocId", sourceDocId);
        content.put("partnerType", partnerType == null ? null : partnerType.name());
        content.put("partnerId", partnerId);
        content.put("note", note);
        content.put("reversalOfId", getReversalOfId());
        if (sourceException) {
            // Chỉ thêm khi có, để mã băm của phiếu ghi sổ trước GĐ 3 không đổi (ADR 0044).
            content.put("sourceException", true);
        }
        content.put(
                "lines",
                sortedLines().stream().map(StockMoveLine::contentForHash).toList());
        return content;
    }

    public MoveType getMoveType() {
        return MoveType.of(direction(), moveType);
    }

    public UUID getWarehouseId() {
        return warehouseId;
    }

    public @Nullable UUID getToWarehouseId() {
        return toWarehouseId;
    }

    public @Nullable String getSourceDocType() {
        return sourceDocType;
    }

    public @Nullable UUID getSourceDocId() {
        return sourceDocId;
    }

    public @Nullable StockPartnerType getPartnerType() {
        return partnerType;
    }

    public @Nullable UUID getPartnerId() {
        return partnerId;
    }

    public @Nullable String getNote() {
        return note;
    }

    /** Phiếu được trình như ngoại lệ của chứng từ nguồn (xuất vượt định mức). */
    public boolean isSourceException() {
        return sourceException;
    }

    /** Ghi câu trả lời của chứng từ nguồn lúc trình (phiếu còn nháp). */
    void recordSourceException(boolean exception) {
        requireDraft();
        this.sourceException = exception;
    }

    public boolean isReversal() {
        return getReversalOfId() != null;
    }

    public List<StockMoveLine> sortedLines() {
        List<StockMoveLine> sorted = new ArrayList<>(lines);
        sorted.sort(Comparator.comparingInt(StockMoveLine::getLineNo));
        return Collections.unmodifiableList(sorted);
    }

    /** Đổi phần đầu sửa được của phiếu nháp: ngày, kho (phiếu không có nguồn), đơn vị theo kho, ghi chú. */
    void changeHeader(
            UUID orgUnitId,
            LocalDate docDate,
            UUID warehouseId,
            @Nullable UUID toWarehouseId,
            @Nullable String note,
            @Nullable UUID relatedOrgUnitId) {
        requireDraft();
        changeOrgUnit(orgUnitId);
        changeDocDate(docDate);
        this.warehouseId = warehouseId;
        this.toWarehouseId = toWarehouseId;
        this.note = note;
        this.relatedOrgUnitId = relatedOrgUnitId;
    }

    /** Thay cả bộ dòng của phiếu nháp (dòng giữ id theo thứ tự). */
    void replaceLines(List<StockMoveLine.Content> newLines) {
        requireDraft();
        List<StockMoveLine> current = new ArrayList<>(sortedLines());
        for (int i = 0; i < newLines.size(); i++) {
            if (i < current.size()) {
                current.get(i).change(newLines.get(i));
            } else {
                lines.add(new StockMoveLine(this, i + 1, newLines.get(i)));
            }
        }
        for (int i = newLines.size(); i < current.size(); i++) {
            lines.remove(current.get(i));
        }
    }
}
