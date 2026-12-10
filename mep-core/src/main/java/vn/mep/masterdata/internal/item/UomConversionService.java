package vn.mep.masterdata.internal.item;

import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.masterdata.internal.MasterDataErrorCode;
import vn.mep.masterdata.internal.MasterDataLocks;
import vn.mep.masterdata.internal.MasterDataNotFound;
import vn.mep.masterdata.internal.MasterStatus;
import vn.mep.masterdata.internal.uom.Uom;
import vn.mep.masterdata.internal.uom.UomRepository;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.ETags;

/**
 * Quy đổi đơn vị tính của mặt hàng (ADR 0028); quyền {@code masterdata.uom-conversion:*} kiểm ở đây. Quy đổi gắn mặt hàng đang
 * dùng và đơn vị đang dùng (cả hai giữ khóa chia sẻ tới hết transaction), đơn vị khác đơn vị cơ sở, mỗi cặp (mặt hàng, đơn vị)
 * chỉ một dòng đang dùng. Hệ số không sửa: đổi hệ số là ngừng dùng dòng cũ và thêm dòng mới.
 */
@Service
public class UomConversionService {

    private static final String LOCK = "md.uom_conversion";
    private static final String TOPIC = "md.uom_conversion";
    private static final int FACTOR_SCALE = 6;
    private static final int FACTOR_INTEGER_DIGITS = 13;

    private final UomConversionRepository conversions;
    private final ItemRepository items;
    private final UomRepository uoms;
    private final MasterDataLocks locks;
    private final PlatformApi platform;

    UomConversionService(
            UomConversionRepository conversions,
            ItemRepository items,
            UomRepository uoms,
            MasterDataLocks locks,
            PlatformApi platform) {
        this.conversions = conversions;
        this.items = items;
        this.uoms = uoms;
        this.locks = locks;
        this.platform = platform;
    }

    @PreAuthorize("hasAuthority('masterdata.uom-conversion:read')")
    @Transactional(readOnly = true)
    public Page<UomConversion> page(UUID itemId, Pageable pageable) {
        if (!items.existsById(itemId)) {
            throw MasterDataNotFound.of("mặt hàng", itemId);
        }
        return conversions.findByItemId(itemId, pageable);
    }

    @PreAuthorize("hasAuthority('masterdata.uom-conversion:read')")
    @Transactional(readOnly = true)
    public UomConversion get(UUID itemId, UUID id) {
        return owned(itemId, id);
    }

    @PreAuthorize("hasAuthority('masterdata.uom-conversion:create')")
    @Transactional
    public UomConversion create(UUID itemId, UUID uomId, BigDecimal factor) {
        locks.lock(LOCK);
        BigDecimal normalized = normalizeFactor(factor);
        Item item = items.findForShare(itemId).orElseThrow(() -> MasterDataNotFound.of("mặt hàng", itemId));
        if (item.getStatus() != MasterStatus.ACTIVE) {
            throw new BusinessException(MasterDataErrorCode.REFERENCE_INACTIVE, "Mặt hàng đã ngừng dùng");
        }
        requireUsableUom(item, uomId);
        requireNoActiveDuplicate(itemId, uomId);
        UomConversion saved = conversions.saveAndFlush(new UomConversion(itemId, uomId, normalized));
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    @PreAuthorize("hasAuthority('masterdata.uom-conversion:update')")
    @Transactional
    public UomConversion update(UUID itemId, UUID id, long expectedVersion, MasterStatus status) {
        locks.lock(LOCK);
        UomConversion conversion = owned(itemId, id);
        ETags.requireVersion(conversion, expectedVersion);
        if (status == MasterStatus.ACTIVE && conversion.getStatus() == MasterStatus.INACTIVE) {
            Item item = items.findForShare(itemId).orElseThrow(() -> MasterDataNotFound.of("mặt hàng", itemId));
            if (item.getStatus() != MasterStatus.ACTIVE) {
                throw new BusinessException(MasterDataErrorCode.REFERENCE_INACTIVE, "Mặt hàng đã ngừng dùng");
            }
            requireUsableUom(item, conversion.getUomId());
            requireNoActiveDuplicate(itemId, conversion.getUomId());
        }
        conversion.changeStatus(status);
        UomConversion saved = conversions.saveAndFlush(conversion);
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    private UomConversion owned(UUID itemId, UUID id) {
        UomConversion conversion =
                conversions.findById(id).orElseThrow(() -> MasterDataNotFound.of("quy đổi đơn vị tính", id));
        if (!conversion.getItemId().equals(itemId)) {
            throw MasterDataNotFound.of("quy đổi đơn vị tính", id);
        }
        return conversion;
    }

    private void requireUsableUom(Item item, UUID uomId) {
        if (uomId.equals(item.getBaseUomId())) {
            throw invalid("Đơn vị quy đổi trùng đơn vị cơ sở của mặt hàng (hệ số luôn là 1)");
        }
        Uom uom = uoms.findForShare(uomId)
                .orElseThrow(() -> new BusinessException(
                        MasterDataErrorCode.REFERENCE_INACTIVE,
                        "Đơn vị tính đã ngừng dùng hoặc không có trong doanh nghiệp"));
        if (uom.getStatus() != MasterStatus.ACTIVE) {
            throw new BusinessException(
                    MasterDataErrorCode.REFERENCE_INACTIVE,
                    "Đơn vị tính đã ngừng dùng hoặc không có trong doanh nghiệp");
        }
    }

    private void requireNoActiveDuplicate(UUID itemId, UUID uomId) {
        if (conversions.existsByItemIdAndUomIdAndStatus(itemId, uomId, MasterStatus.ACTIVE)) {
            throw new BusinessException(
                    MasterDataErrorCode.CODE_TAKEN,
                    "Mặt hàng đã có quy đổi đang dùng cho đơn vị này; ngừng dùng dòng cũ trước khi thêm hệ số mới");
        }
    }

    /** Hệ số dương, tối đa 6 chữ số lẻ và 13 chữ số nguyên (khớp {@code numeric(19,6)}); chuẩn hóa về đúng 6 chữ số lẻ. */
    private static BigDecimal normalizeFactor(BigDecimal factor) {
        if (factor.signum() <= 0) {
            throw invalid("Hệ số quy đổi phải lớn hơn 0");
        }
        BigDecimal stripped = factor.stripTrailingZeros();
        if (stripped.scale() > FACTOR_SCALE || stripped.precision() - stripped.scale() > FACTOR_INTEGER_DIGITS) {
            throw invalid("Hệ số quy đổi tối đa " + FACTOR_INTEGER_DIGITS + " chữ số nguyên và " + FACTOR_SCALE
                    + " chữ số lẻ");
        }
        return stripped.setScale(FACTOR_SCALE);
    }

    private static BusinessException invalid(String detail) {
        return new BusinessException(MasterDataErrorCode.CONVERSION_INVALID, detail);
    }
}
