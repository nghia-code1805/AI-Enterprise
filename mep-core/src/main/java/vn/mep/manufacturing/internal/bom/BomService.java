package vn.mep.manufacturing.internal.bom;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.manufacturing.internal.ManufacturingErrorCode;
import vn.mep.manufacturing.internal.ManufacturingLocks;
import vn.mep.manufacturing.internal.ProducedItems;
import vn.mep.manufacturing.internal.VersionStatus;
import vn.mep.masterdata.ItemInfo;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Định mức vật tư (thiết kế GĐ 3 mục 4): xem ({@code manufacturing.bom:read}), lập và chép phiên bản ({@code :create}), sửa, xóa bản nháp,
 * đưa vào dùng, ngừng dùng ({@code :update}). Không duyệt (Q-3): đưa vào dùng là khóa nội dung. Cả tenant không bao giờ có vòng giữa các
 * phiên bản đang dùng, nên cấp BOM luôn tính được; việc kiểm xếp hàng ở một khóa theo tenant.
 */
@Service
public class BomService {

    static final String TOPIC = "mfg.bom";

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private final BomRepository boms;
    private final MasterDataApi masterData;
    private final ManufacturingLocks locks;
    private final PlatformApi platform;

    BomService(BomRepository boms, MasterDataApi masterData, ManufacturingLocks locks, PlatformApi platform) {
        this.boms = boms;
        this.masterData = masterData;
        this.locks = locks;
        this.platform = platform;
    }

    /** Một dòng khi lập hoặc sửa; {@code scrapPercent} trống là 0. */
    public record LineInput(
            BomLineKind kind,
            UUID itemId,
            UUID uomId,
            BigDecimal quantity,
            @Nullable BigDecimal scrapPercent,
            @Nullable BigDecimal estimatedUnitValue) {}

    /** Nội dung một phiên bản khi lập hoặc sửa. */
    public record Content(LocalDate effectiveFrom, BigDecimal outputQuantity, List<LineInput> lines) {

        public Content {
            lines = List.copyOf(lines);
        }
    }

    @PreAuthorize("hasAuthority('manufacturing.bom:read')")
    @Transactional(readOnly = true)
    public Page<Bom> page(@Nullable UUID itemId, @Nullable VersionStatus status, Pageable pageable) {
        if (itemId != null) {
            return status == null
                    ? boms.findByItemId(itemId, pageable)
                    : boms.findByItemIdAndStatus(itemId, status, pageable);
        }
        return status == null ? boms.findAll(pageable) : boms.findByStatus(status, pageable);
    }

    @PreAuthorize("hasAuthority('manufacturing.bom:read')")
    @Transactional(readOnly = true)
    public Bom get(UUID id) {
        return loaded(boms.findById(id).orElseThrow(() -> notFound(id)));
    }

    /** Phiên bản hiệu lực của mặt hàng ở {@code onDate}. @throws BusinessException {@code NOT_FOUND} khi chưa có */
    @PreAuthorize("hasAuthority('manufacturing.bom:read')")
    @Transactional(readOnly = true)
    public Bom effective(UUID itemId, LocalDate onDate) {
        return loaded(findEffective(itemId, onDate)
                .orElseThrow(() -> new BusinessException(
                        CommonErrorCode.NOT_FOUND, "Mặt hàng chưa có BOM hiệu lực ở ngày " + onDate + ".")));
    }

    /** Như {@link #effective} nhưng không kiểm quyền: cho lệnh sản xuất, người gọi đã kiểm quyền của mình. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Bom> findEffective(UUID itemId, LocalDate onDate) {
        return boms.findFirstByItemIdAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
                itemId, VersionStatus.ACTIVE, onDate);
    }

    /** @throws BusinessException {@code BOM_INVALID} */
    @PreAuthorize("hasAuthority('manufacturing.bom:create')")
    @Transactional
    public Bom create(UUID itemId, Content content) {
        List<BomLine.Content> lines = checked(itemId, content);
        return insert(itemId, content.effectiveFrom(), content.outputQuantity(), lines);
    }

    /** Chép một phiên bản (mọi trạng thái) thành bản nháp mới, hiệu lực từ {@code effectiveFrom}. */
    @PreAuthorize("hasAuthority('manufacturing.bom:create')")
    @Transactional
    public Bom copy(UUID id, LocalDate effectiveFrom) {
        Bom source = boms.findById(id).orElseThrow(() -> notFound(id));
        return insert(
                source.getItemId(),
                effectiveFrom,
                source.getOutputQuantity(),
                source.sortedLines().stream().map(BomService::content).toList());
    }

    /** Sửa bản nháp, thay cả bộ dòng. @throws BusinessException {@code BOM_INVALID}, {@code VERSION_INVALID_STATE}, {@code CONFLICT} */
    @PreAuthorize("hasAuthority('manufacturing.bom:update')")
    @Transactional
    public Bom update(UUID id, long expectedVersion, Content content) {
        Bom bom = boms.findForLineEdit(id).orElseThrow(() -> notFound(id));
        ETags.requireVersion(bom, expectedVersion + 1);
        bom.requireDraft();
        bom.change(content.effectiveFrom(), content.outputQuantity(), checked(bom.getItemId(), content));
        return saved(bom);
    }

    /** Xóa bản nháp. @throws BusinessException {@code VERSION_INVALID_STATE}, {@code CONFLICT} */
    @PreAuthorize("hasAuthority('manufacturing.bom:update')")
    @Transactional
    public void delete(UUID id, long expectedVersion) {
        Bom bom = boms.findForUpdate(id).orElseThrow(() -> notFound(id));
        ETags.requireVersion(bom, expectedVersion);
        bom.requireDraft();
        boms.delete(bom);
        boms.flush();
        platform.notifyChange(TOPIC, id);
    }

    /**
     * Đưa bản nháp vào dùng: kiểm lại mặt hàng và quy đổi đơn vị tính, ngày hiệu lực không trùng, không tạo vòng.
     *
     * @throws BusinessException {@code BOM_INVALID}, {@code BOM_CYCLE}, {@code EFFECTIVE_DATE_TAKEN}, {@code VERSION_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('manufacturing.bom:update')")
    @Transactional
    public Bom activate(UUID id, long expectedVersion) {
        locks.lock(TOPIC);
        Bom bom = boms.findForUpdate(id).orElseThrow(() -> notFound(id));
        ETags.requireVersion(bom, expectedVersion);
        bom.requireDraft();
        // Quy đổi có thể đã đổi từ lúc lập nháp: tính lại số lượng cơ sở trước khi khóa nội dung.
        bom.replaceLines(checked(
                bom.getItemId(),
                new Content(
                        bom.getEffectiveFrom(),
                        bom.getOutputQuantity(),
                        bom.sortedLines().stream().map(BomService::input).toList())));
        if (boms.existsByItemIdAndStatusAndEffectiveFrom(
                bom.getItemId(), VersionStatus.ACTIVE, bom.getEffectiveFrom())) {
            throw new BusinessException(
                    ManufacturingErrorCode.EFFECTIVE_DATE_TAKEN,
                    "Mặt hàng đã có BOM đang dùng hiệu lực từ " + bom.getEffectiveFrom() + ".");
        }
        if (boms.reachesItself(id, bom.getItemId())) {
            throw new BusinessException(
                    ManufacturingErrorCode.BOM_CYCLE,
                    "Mặt hàng làm ra lại là vật tư của chính nó qua các BOM đang dùng ở cấp dưới.");
        }
        bom.activate();
        return saved(bom);
    }

    /** Ngừng dùng: phiên bản trước đó (nếu có) hiệu lực trở lại. Không dùng lại được, chép thành phiên bản mới. */
    @PreAuthorize("hasAuthority('manufacturing.bom:update')")
    @Transactional
    public Bom deactivate(UUID id, long expectedVersion) {
        Bom bom = boms.findForUpdate(id).orElseThrow(() -> notFound(id));
        ETags.requireVersion(bom, expectedVersion);
        bom.deactivate();
        return saved(bom);
    }

    private Bom insert(UUID itemId, LocalDate effectiveFrom, BigDecimal outputQuantity, List<BomLine.Content> lines) {
        locks.lock(TOPIC);
        return saved(new Bom(itemId, boms.lastVersionNo(itemId) + 1, effectiveFrom, outputQuantity, lines));
    }

    private Bom saved(Bom bom) {
        Bom saved = boms.saveAndFlush(bom);
        platform.notifyChange(TOPIC, saved.requireId());
        return loaded(saved);
    }

    /** Lỗi của nội dung một BOM, không ném: mẫu nhập báo lỗi theo dòng tệp. Gọi trong transaction của người gọi. */
    List<FieldViolation> problems(UUID itemId, Content content) {
        List<FieldViolation> violations = new ArrayList<>();
        check(itemId, content, violations);
        return violations;
    }

    private List<BomLine.Content> checked(UUID itemId, Content content) {
        List<FieldViolation> violations = new ArrayList<>();
        List<BomLine.Content> lines = check(itemId, content, violations);
        if (!violations.isEmpty()) {
            throw new BusinessException(ManufacturingErrorCode.BOM_INVALID, "BOM không hợp lệ.", violations);
        }
        return lines;
    }

    private List<BomLine.Content> check(UUID itemId, Content content, List<FieldViolation> violations) {
        ProducedItems.check(masterData, itemId, violations);
        if (!positive(content.outputQuantity())) {
            violations.add(new FieldViolation("outputQuantity", "Số lượng lớn hơn 0, tối đa bốn chữ số lẻ."));
        }
        if (content.lines().stream().noneMatch(line -> line.kind() == BomLineKind.MATERIAL)) {
            violations.add(new FieldViolation("lines", "BOM cần ít nhất một dòng vật tư."));
        }
        Set<String> seen = new HashSet<>();
        List<BomLine.Content> lines = new ArrayList<>();
        for (int i = 0; i < content.lines().size(); i++) {
            LineInput line = content.lines().get(i);
            String path = "lines[" + i + "].";
            if (line.itemId().equals(itemId)) {
                violations.add(new FieldViolation(path + "itemId", "Mặt hàng làm ra không là dòng của chính nó."));
            }
            if (!seen.add(line.kind() + "/" + line.itemId())) {
                violations.add(new FieldViolation(path + "itemId", "Mặt hàng này đã có ở dòng khác cùng loại."));
            }
            BomLine.Content checked = checkedLine(path, line, violations);
            if (checked != null) {
                lines.add(checked);
            }
        }
        return lines;
    }

    private BomLine.@Nullable Content checkedLine(String path, LineInput line, List<FieldViolation> violations) {
        int before = violations.size();
        if (!positive(line.quantity())) {
            violations.add(new FieldViolation(path + "quantity", "Số lượng lớn hơn 0, tối đa bốn chữ số lẻ."));
        }
        BigDecimal scrapPercent = line.scrapPercent() == null ? BigDecimal.ZERO : line.scrapPercent();
        BigDecimal unitValue = line.estimatedUnitValue();
        if (line.kind() == BomLineKind.SCRAP) {
            if (unitValue == null || !positive(unitValue)) {
                violations.add(new FieldViolation(
                        path + "estimatedUnitValue",
                        "Dòng phế liệu cần giá ước tính lớn hơn 0, tối đa bốn chữ số lẻ."));
            }
            if (scrapPercent.signum() != 0) {
                violations.add(new FieldViolation(path + "scrapPercent", "Dòng phế liệu không có tỷ lệ hao hụt."));
            }
        } else {
            if (unitValue != null) {
                violations.add(new FieldViolation(path + "estimatedUnitValue", "Chỉ dòng phế liệu có giá ước tính."));
            }
            if (scrapPercent.signum() < 0
                    || scrapPercent.compareTo(HUNDRED) > 0
                    || scrapPercent.stripTrailingZeros().scale() > 4) {
                violations.add(
                        new FieldViolation(path + "scrapPercent", "Tỷ lệ hao hụt từ 0 đến 100, tối đa bốn chữ số lẻ."));
            }
        }
        ItemInfo item = masterData.item(line.itemId()).orElse(null);
        if (item == null) {
            violations.add(new FieldViolation(path + "itemId", "Không có mặt hàng này."));
            return null;
        }
        if (!item.active()) {
            violations.add(new FieldViolation(path + "itemId", "Mặt hàng " + item.code() + " đã ngừng dùng."));
        }
        if (!item.stocked()) {
            violations.add(new FieldViolation(path + "itemId", "Dịch vụ " + item.code() + " không lưu kho."));
        }
        BigDecimal factor = masterData.uomFactor(line.itemId(), line.uomId()).orElse(null);
        if (factor == null) {
            violations.add(new FieldViolation(
                    path + "uomId", "Đơn vị tính không quy đổi được về đơn vị cơ sở của " + item.code() + "."));
            return null;
        }
        BigDecimal baseQuantity = Amounts.quantity(line.quantity().multiply(factor));
        if (line.quantity().signum() > 0 && baseQuantity.signum() == 0) {
            violations.add(new FieldViolation(path + "quantity", "Số lượng quy đổi về đơn vị cơ sở bằng 0."));
        }
        return violations.size() > before
                ? null
                : new BomLine.Content(
                        line.kind(),
                        line.itemId(),
                        line.uomId(),
                        Amounts.quantity(line.quantity()),
                        baseQuantity,
                        scrapPercent.setScale(4),
                        unitValue == null ? null : Amounts.unitPrice(unitValue));
    }

    private static boolean positive(BigDecimal value) {
        return value.signum() > 0 && value.stripTrailingZeros().scale() <= Amounts.QUANTITY_SCALE;
    }

    private static LineInput input(BomLine line) {
        return new LineInput(
                line.getKind(),
                line.getItemId(),
                line.getUomId(),
                line.getQuantity(),
                line.getScrapPercent(),
                line.getEstimatedUnitValue());
    }

    private static BomLine.Content content(BomLine line) {
        return new BomLine.Content(
                line.getKind(),
                line.getItemId(),
                line.getUomId(),
                line.getQuantity(),
                line.getBaseQuantity(),
                line.getScrapPercent(),
                line.getEstimatedUnitValue());
    }

    private static Bom loaded(Bom bom) {
        bom.sortedLines();
        return bom;
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy BOM " + id);
    }
}
