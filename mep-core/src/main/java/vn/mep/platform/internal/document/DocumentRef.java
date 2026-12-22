package vn.mep.platform.internal.document;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.DocumentEntity;
import vn.mep.platform.kernel.SeparationLevel;

/**
 * Thông tin của một chứng từ đủ để luồng duyệt quyết định (loại, đơn vị, ngày, người lập, giá trị, tiến độ duyệt), không kèm
 * thực thể: điểm mở rộng {@link ApprovalFlowResolver} không phụ thuộc kiểu chứng từ của module nào.
 *
 * @param tenantId        tenant của chứng từ (lấy từ {@code TenantContext})
 * @param documentType    mã loại chứng từ, khớp {@link DocumentEntity#DOCUMENT_TYPE_FORMAT}
 * @param documentId      id chứng từ
 * @param createdBy       người lập chứng từ
 * @param orgUnitId       đơn vị lập chứng từ
 * @param docDate         ngày chứng từ
 * @param separationLevel mức tách nhiệm của loại chứng từ ({@link DocumentEntity#separationLevel()})
 * @param amount          giá trị để chọn luồng theo hạn mức ({@link DocumentEntity#approvalAmount()}), {@code null} khi không có
 * @param approvedLevels  số cấp đã duyệt xong trong lượt trình hiện tại (cấp đang chờ là {@code approvedLevels + 1})
 * @param extraLevels     số cấp duyệt thêm sau luồng ({@link DocumentEntity#extraApprovalLevels()}, ADR 0036)
 * @param approvalFlowType loại luồng duyệt để chọn {@code plt.approval_flow} ({@link DocumentEntity#approvalFlowType()})
 * @param requiresConfiguredFlow không có luồng khớp thì từ chối ({@link DocumentEntity#requiresConfiguredFlow()})
 */
public record DocumentRef(
        UUID tenantId,
        String documentType,
        UUID documentId,
        UUID createdBy,
        UUID orgUnitId,
        LocalDate docDate,
        SeparationLevel separationLevel,
        @Nullable BigDecimal amount,
        int approvedLevels,
        int extraLevels,
        String approvalFlowType,
        boolean requiresConfiguredFlow) {

    public DocumentRef {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(documentType, "documentType");
        Objects.requireNonNull(documentId, "documentId");
        Objects.requireNonNull(createdBy, "createdBy");
        Objects.requireNonNull(orgUnitId, "orgUnitId");
        Objects.requireNonNull(docDate, "docDate");
        Objects.requireNonNull(separationLevel, "separationLevel");
        Objects.requireNonNull(approvalFlowType, "approvalFlowType");
        if (approvedLevels < 0) {
            throw new IllegalArgumentException("Số cấp đã duyệt không âm, nhận " + approvedLevels + ".");
        }
        if (extraLevels < 0) {
            throw new IllegalArgumentException("Số cấp duyệt thêm không âm, nhận " + extraLevels + ".");
        }
        if (!DocumentEntity.DOCUMENT_TYPE_FORMAT.matcher(documentType).matches()) {
            throw new IllegalArgumentException("Mã loại chứng từ phải khớp " + DocumentEntity.DOCUMENT_TYPE_FORMAT
                    + " (chữ hoa, số, gạch dưới, 2–30 ký tự), nhận \"" + documentType + "\".");
        }
        if (!DocumentEntity.DOCUMENT_TYPE_FORMAT.matcher(approvalFlowType).matches()) {
            throw new IllegalArgumentException("Loại luồng duyệt phải khớp " + DocumentEntity.DOCUMENT_TYPE_FORMAT
                    + ", nhận \"" + approvalFlowType + "\".");
        }
    }

    /** Chứng từ mức tách nhiệm mặc định ({@link SeparationLevel#FULL}), không có giá trị, chưa cấp nào được duyệt. */
    public DocumentRef(
            UUID tenantId, String documentType, UUID documentId, UUID createdBy, UUID orgUnitId, LocalDate docDate) {
        this(
                tenantId,
                documentType,
                documentId,
                createdBy,
                orgUnitId,
                docDate,
                SeparationLevel.FULL,
                null,
                0,
                0,
                documentType,
                false);
    }

    /** Cấp đang chờ duyệt (bắt đầu từ 1). */
    public int currentLevel() {
        return approvedLevels + 1;
    }

    /** Bản sao với số cấp đã duyệt trong lượt trình hiện tại. */
    DocumentRef withApprovedLevels(int levels) {
        return new DocumentRef(
                tenantId,
                documentType,
                documentId,
                createdBy,
                orgUnitId,
                docDate,
                separationLevel,
                amount,
                levels,
                extraLevels,
                approvalFlowType,
                requiresConfiguredFlow);
    }
}
