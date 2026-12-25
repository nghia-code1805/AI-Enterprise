package vn.mep.masterdata.internal.item;

import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.masterdata.internal.MasterDataErrorCode;
import vn.mep.masterdata.internal.MasterDataLocks;
import vn.mep.masterdata.internal.MasterDataNotFound;
import vn.mep.masterdata.internal.MasterStatus;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.ETags;

/**
 * Mã vạch của mặt hàng (GĐ 5 lát 5b, KN-4); dùng quyền đọc và sửa của mặt hàng. Mỗi mã gắn một đơn vị tính mà mặt hàng dùng được, và một mã
 * đang dùng chỉ thuộc một mặt hàng ({@code BARCODE_TAKEN}).
 */
@Service
public class ItemBarcodeService {

    /**
     * Chữ in được của bảng mã ASCII, như đầu đọc mã vạch trả về. Mã mở đầu như tem của MEP ({@code I|}, {@code L|}, {@code V|}) thì không
     * nhận: quét nó sẽ ra tem chứ không ra mặt hàng.
     */
    public static final String CODE_PATTERN = "^(?![ILV]\\|)[!-~](?:[ -~]*[!-~])?$";

    public static final int MAX_CODE_LENGTH = 100;

    private static final Pattern CODE = Pattern.compile(CODE_PATTERN);

    private static final String LOCK = "md.item_barcode";
    private static final String TOPIC = "md.item_barcode";

    private final ItemBarcodeRepository barcodes;
    private final ItemRepository items;
    private final UomConversionRepository conversions;
    private final MasterDataLocks locks;
    private final PlatformApi platform;

    ItemBarcodeService(
            ItemBarcodeRepository barcodes,
            ItemRepository items,
            UomConversionRepository conversions,
            MasterDataLocks locks,
            PlatformApi platform) {
        this.barcodes = barcodes;
        this.items = items;
        this.conversions = conversions;
        this.locks = locks;
        this.platform = platform;
    }

    @PreAuthorize("hasAuthority('masterdata.item:read')")
    @Transactional(readOnly = true)
    public Page<ItemBarcode> page(UUID itemId, Pageable pageable) {
        if (!items.existsById(itemId)) {
            throw MasterDataNotFound.of("mặt hàng", itemId);
        }
        return barcodes.findByItemId(itemId, pageable);
    }

    @PreAuthorize("hasAuthority('masterdata.item:read')")
    @Transactional(readOnly = true)
    public ItemBarcode get(UUID itemId, UUID id) {
        return owned(itemId, id);
    }

    /** @throws BusinessException {@code BARCODE_TAKEN}, {@code REFERENCE_INACTIVE}, {@code CONVERSION_INVALID} */
    @PreAuthorize("hasAuthority('masterdata.item:update')")
    @Transactional
    public ItemBarcode create(UUID itemId, UUID uomId, String code) {
        String normalized = code.strip();
        if (normalized.length() > MAX_CODE_LENGTH || !CODE.matcher(normalized).matches()) {
            throw new IllegalArgumentException("Mã vạch chưa qua kiểm tra dạng");
        }
        locks.lock(LOCK);
        requireUsable(itemId, uomId);
        requireFree(normalized);
        return save(new ItemBarcode(itemId, uomId, normalized));
    }

    @PreAuthorize("hasAuthority('masterdata.item:update')")
    @Transactional
    public ItemBarcode update(UUID itemId, UUID id, long expectedVersion, MasterStatus status) {
        locks.lock(LOCK);
        ItemBarcode barcode = owned(itemId, id);
        ETags.requireVersion(barcode, expectedVersion);
        if (status == MasterStatus.ACTIVE && barcode.getStatus() == MasterStatus.INACTIVE) {
            requireUsable(itemId, barcode.getUomId());
            requireFree(barcode.getCode());
        }
        barcode.changeStatus(status);
        return save(barcode);
    }

    private ItemBarcode save(ItemBarcode barcode) {
        ItemBarcode saved = barcodes.saveAndFlush(barcode);
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    private ItemBarcode owned(UUID itemId, UUID id) {
        ItemBarcode barcode = barcodes.findById(id).orElseThrow(() -> MasterDataNotFound.of("mã vạch", id));
        if (!barcode.getItemId().equals(itemId)) {
            throw MasterDataNotFound.of("mã vạch", id);
        }
        return barcode;
    }

    private void requireUsable(UUID itemId, UUID uomId) {
        Item item = items.findForShare(itemId).orElseThrow(() -> MasterDataNotFound.of("mặt hàng", itemId));
        if (item.getStatus() != MasterStatus.ACTIVE) {
            throw new BusinessException(MasterDataErrorCode.REFERENCE_INACTIVE, "Mặt hàng đã ngừng dùng");
        }
        if (!item.getBaseUomId().equals(uomId)
                && !conversions.existsByItemIdAndUomIdAndStatus(itemId, uomId, MasterStatus.ACTIVE)) {
            throw new BusinessException(
                    MasterDataErrorCode.CONVERSION_INVALID,
                    "Mặt hàng \"" + item.getCode() + "\" không có quy đổi đang dùng cho đơn vị tính này");
        }
    }

    private void requireFree(String code) {
        barcodes.findByCodeAndStatus(code, MasterStatus.ACTIVE).ifPresent(taken -> {
            String owner = items.findById(taken.getItemId()).map(Item::getCode).orElse("khác");
            throw new BusinessException(
                    MasterDataErrorCode.BARCODE_TAKEN, "Mã vạch \"" + code + "\" đang dùng cho mặt hàng " + owner);
        });
    }
}
