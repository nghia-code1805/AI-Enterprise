package vn.mep.quality.internal.ncr;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.masterdata.ItemInfo;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.DocumentHistoryEntry;
import vn.mep.platform.DocumentLifecycle;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.DocumentErrorCode;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.OrgUnitDirectory;
import vn.mep.quality.internal.QualityErrorCode;
import vn.mep.quality.internal.inspection.Inspection;
import vn.mep.quality.internal.inspection.InspectionService;
import vn.mep.quality.internal.inspection.InspectionStage;

/**
 * NCR (ADR 0055): lập từ phiếu kiểm tra đã kết luận (mặt hàng và đơn vị theo phiếu, tổng các NCR không vượt số không đạt) hoặc lập rời khi
 * phát hiện lỗi ngoài lần kiểm tra. Số còn lại của phiếu kiểm tra xét dưới khóa dòng của phiếu ở mỗi lần ghi.
 */
@Service
public class NcrService {

    static final String TOPIC = "qms.ncr";

    private final NcrRepository ncrs;
    private final InspectionService inspections;
    private final DocumentLifecycle lifecycle;
    private final MasterDataApi masterData;
    private final OrgUnitDirectory orgUnits;
    private final PlatformApi platform;

    NcrService(
            NcrRepository ncrs,
            InspectionService inspections,
            DocumentLifecycle lifecycle,
            MasterDataApi masterData,
            OrgUnitDirectory orgUnits,
            PlatformApi platform) {
        this.ncrs = ncrs;
        this.inspections = inspections;
        this.lifecycle = lifecycle;
        this.masterData = masterData;
        this.orgUnits = orgUnits;
        this.platform = platform;
    }

    /** Nội dung khi lập hoặc sửa; có {@code inspectionId} thì mặt hàng và đơn vị để trống được, gửi thì phải trùng phiếu kiểm tra. */
    public record NcrInput(
            UUID orgUnitId,
            LocalDate docDate,
            @Nullable UUID inspectionId,
            @Nullable UUID itemId,
            @Nullable UUID uomId,
            BigDecimal quantity,
            String defect,
            @Nullable String cause,
            Disposition disposition) {}

    @PreAuthorize("hasAuthority('quality.ncr:read')")
    @Transactional(readOnly = true)
    public Page<Ncr> page(
            LocalDate from,
            LocalDate to,
            @Nullable DocumentStatus status,
            @Nullable UUID inspectionId,
            Pageable pageable) {
        if (from.isAfter(to)) {
            throw new BusinessException(
                    CommonErrorCode.INVALID_PARAMETER,
                    "Khoảng ngày không hợp lệ.",
                    List.of(new FieldViolation("from", "Ngày bắt đầu phải trước hoặc bằng ngày kết thúc.")));
        }
        return ncrs.search(from, to, status, inspectionId, pageable);
    }

    @PreAuthorize("hasAuthority('quality.ncr:read')")
    @Transactional(readOnly = true)
    public Ncr get(UUID id) {
        return find(id);
    }

    /** @throws BusinessException {@code NCR_INVALID} */
    @PreAuthorize("hasAuthority('quality.ncr:create')")
    @Transactional
    public Ncr create(NcrInput input) {
        return saved(new Ncr(checked(input, null)));
    }

    /** @throws BusinessException {@code NCR_INVALID}, {@code CONFLICT}, {@code DOCUMENT_INVALID_STATE} */
    @PreAuthorize("hasAuthority('quality.ncr:create')")
    @Transactional
    public Ncr update(UUID id, long expectedVersion, NcrInput input) {
        Ncr ncr = find(id);
        ETags.requireVersion(ncr, expectedVersion);
        requireDraft(ncr);
        ncr.change(checked(input, id));
        return saved(ncr);
    }

    @PreAuthorize("hasAuthority('quality.ncr:create')")
    @Transactional
    public void delete(UUID id, long expectedVersion) {
        Ncr ncr = find(id);
        ETags.requireVersion(ncr, expectedVersion);
        requireDraft(ncr);
        ncrs.delete(ncr);
        ncrs.flush();
        platform.notifyChange(TOPIC, id);
    }

    /** Trình: phải có nguyên nhân. @throws BusinessException {@code NCR_INVALID}, lỗi của khung chứng từ */
    @PreAuthorize("hasAuthority('quality.ncr:create')")
    @Transactional
    public Ncr submit(UUID id, @Nullable String comment) {
        Ncr ncr = find(id);
        if (ncr.getCause() == null) {
            throw invalid(List.of(new FieldViolation("cause", "Ghi nguyên nhân trước khi trình.")));
        }
        lifecycle.submit(ncr, comment);
        return saved(ncr);
    }

    /** Duyệt cách xử lý; người lập không tự duyệt. */
    @PreAuthorize("hasAuthority('quality.ncr:approve')")
    @Transactional
    public Ncr approve(UUID id, long expectedVersion, @Nullable String comment, @Nullable String exceptionReason) {
        Ncr ncr = find(id);
        ETags.requireVersion(ncr, expectedVersion);
        lifecycle.approve(ncr, comment, exceptionReason);
        return saved(ncr);
    }

    @PreAuthorize("hasAuthority('quality.ncr:approve')")
    @Transactional
    public Ncr returnToDraft(UUID id, long expectedVersion, @Nullable String comment) {
        Ncr ncr = find(id);
        ETags.requireVersion(ncr, expectedVersion);
        lifecycle.returnToDraft(ncr, comment);
        return saved(ncr);
    }

    @PreAuthorize("hasAuthority('quality.ncr:read')")
    @Transactional(readOnly = true)
    public List<DocumentHistoryEntry> history(UUID id) {
        return lifecycle.history(find(id));
    }

    private Ncr.Content checked(NcrInput input, @Nullable UUID id) {
        List<FieldViolation> violations = new ArrayList<>();
        if (!orgUnits.existsActive(input.orgUnitId())) {
            violations.add(new FieldViolation("orgUnitId", "Bộ phận đã ngừng dùng hoặc không có trong doanh nghiệp."));
        }
        if (input.quantity().signum() <= 0
                || input.quantity().stripTrailingZeros().scale() > Amounts.QUANTITY_SCALE) {
            violations.add(new FieldViolation("quantity", "Số lượng lớn hơn 0, tối đa bốn chữ số lẻ."));
        }
        UUID itemId = input.itemId();
        UUID uomId = input.uomId();
        UUID inspectionId = input.inspectionId();
        if (inspectionId != null) {
            Inspection inspection = inspections.lockConcluded(inspectionId).orElse(null);
            if (inspection == null) {
                violations.add(new FieldViolation("inspectionId", "Không có phiếu kiểm tra này hoặc chưa kết luận."));
            } else {
                checkInspection(input, inspection, id, violations);
                itemId = inspection.getItemId();
                uomId = inspection.getUomId();
            }
        } else {
            ItemInfo item = itemId == null ? null : masterData.item(itemId).orElse(null);
            if (item == null || !item.stocked()) {
                violations.add(new FieldViolation("itemId", "Chọn mặt hàng lưu kho, hoặc phiếu kiểm tra."));
            } else if (uomId == null || masterData.uomFactor(item.id(), uomId).isEmpty()) {
                violations.add(new FieldViolation("uomId", "Đơn vị tính không quy đổi được về đơn vị cơ sở."));
            }
        }
        if (!violations.isEmpty() || itemId == null || uomId == null) {
            throw invalid(violations);
        }
        return new Ncr.Content(
                input.orgUnitId(),
                input.docDate(),
                inspectionId,
                itemId,
                uomId,
                input.quantity(),
                input.defect(),
                input.cause(),
                input.disposition());
    }

    private void checkInspection(
            NcrInput input, Inspection inspection, @Nullable UUID id, List<FieldViolation> violations) {
        if ((input.itemId() != null && !input.itemId().equals(inspection.getItemId()))
                || (input.uomId() != null && !input.uomId().equals(inspection.getUomId()))) {
            violations.add(new FieldViolation("itemId", "Mặt hàng và đơn vị tính theo phiếu kiểm tra."));
        }
        if (input.disposition() == Disposition.RETURN_TO_SUPPLIER && inspection.getStage() != InspectionStage.IQC) {
            violations.add(new FieldViolation("disposition", "Chỉ hàng kiểm tra đầu vào mới trả nhà cung cấp."));
        }
        BigDecimal remaining =
                inspection.getRejectedQuantity().subtract(ncrs.quantityOfInspection(inspection.requireId(), id));
        if (input.quantity().compareTo(remaining) > 0) {
            violations.add(new FieldViolation(
                    "quantity",
                    "Số không đạt của phiếu kiểm tra chỉ còn "
                            + remaining.stripTrailingZeros().toPlainString() + " chưa có NCR."));
        }
    }

    private Ncr saved(Ncr ncr) {
        Ncr saved = ncrs.saveAndFlush(ncr);
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    private Ncr find(UUID id) {
        return ncrs.findById(id)
                .orElseThrow(() -> new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy NCR " + id));
    }

    private static void requireDraft(Ncr ncr) {
        if (ncr.getStatus() != DocumentStatus.DRAFT) {
            throw new BusinessException(DocumentErrorCode.DOCUMENT_INVALID_STATE, "Chỉ sửa, xóa được NCR còn nháp.");
        }
    }

    private static BusinessException invalid(List<FieldViolation> violations) {
        return new BusinessException(QualityErrorCode.NCR_INVALID, "Phiếu xử lý lỗi không hợp lệ.", violations);
    }
}
