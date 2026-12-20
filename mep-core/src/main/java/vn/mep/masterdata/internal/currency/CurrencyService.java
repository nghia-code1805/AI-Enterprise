package vn.mep.masterdata.internal.currency;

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
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.ETags;

/** Ngoại tệ (ADR 0041); quyền {@code masterdata.currency:*} kiểm ở đây. */
@Service
public class CurrencyService {

    private static final String LOCK = "md.currency";

    private static final String TOPIC = "md.currency";

    private final CurrencyRepository currencies;
    private final MasterDataLocks locks;
    private final PlatformApi platform;

    CurrencyService(CurrencyRepository currencies, MasterDataLocks locks, PlatformApi platform) {
        this.currencies = currencies;
        this.locks = locks;
        this.platform = platform;
    }

    @PreAuthorize("hasAuthority('masterdata.currency:read')")
    @Transactional(readOnly = true)
    public Page<Currency> page(Pageable pageable) {
        return currencies.findAll(pageable);
    }

    @PreAuthorize("hasAuthority('masterdata.currency:read')")
    @Transactional(readOnly = true)
    public Currency get(UUID id) {
        return currencies.findById(id).orElseThrow(() -> MasterDataNotFound.of("ngoại tệ", id));
    }

    @PreAuthorize("hasAuthority('masterdata.currency:create')")
    @Transactional
    public Currency create(String code, String name, int minorUnits) {
        locks.lock(LOCK);
        if (currencies.existsByCode(code)) {
            throw new BusinessException(MasterDataErrorCode.CODE_TAKEN, "Ngoại tệ \"" + code + "\" đã có");
        }
        Currency saved = currencies.saveAndFlush(new Currency(code, name, minorUnits));
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    /**
     * Đổi tên hoặc ngừng dùng, dùng lại. Ngừng dùng không bị chặn khi tỷ giá hay số dư còn dùng loại tiền này: tỷ giá chỉ thêm
     * và số dư ngoại tệ nằm ở sổ cái (module khác); loại tiền ngừng dùng chỉ không nhận thêm tỷ giá hay dòng mới.
     */
    @PreAuthorize("hasAuthority('masterdata.currency:update')")
    @Transactional
    public Currency update(UUID id, long expectedVersion, String name, MasterStatus status) {
        Currency currency = currencies.findForUpdate(id).orElseThrow(() -> MasterDataNotFound.of("ngoại tệ", id));
        ETags.requireVersion(currency, expectedVersion);
        currency.update(name, status);
        Currency saved = currencies.saveAndFlush(currency);
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }
}
