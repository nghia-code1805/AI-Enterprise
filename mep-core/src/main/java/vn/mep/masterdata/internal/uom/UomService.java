package vn.mep.masterdata.internal.uom;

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
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.ETags;

/** Đơn vị tính (ADR 0028); quyền {@code masterdata.uom:*} kiểm ở đây. */
@Service
public class UomService {

    private static final String LOCK = "md.uom";

    private final UomRepository uoms;
    private final MasterDataLocks locks;

    UomService(UomRepository uoms, MasterDataLocks locks) {
        this.uoms = uoms;
        this.locks = locks;
    }

    @PreAuthorize("hasAuthority('masterdata.uom:read')")
    @Transactional(readOnly = true)
    public Page<Uom> page(Pageable pageable) {
        return uoms.findAll(pageable);
    }

    @PreAuthorize("hasAuthority('masterdata.uom:read')")
    @Transactional(readOnly = true)
    public Uom get(UUID id) {
        return uoms.findById(id).orElseThrow(() -> MasterDataNotFound.of("đơn vị tính", id));
    }

    @PreAuthorize("hasAuthority('masterdata.uom:create')")
    @Transactional
    public Uom create(String code, String name, int decimals) {
        locks.lock(LOCK);
        if (uoms.existsByCodeIgnoreCase(code)) {
            throw new BusinessException(MasterDataErrorCode.CODE_TAKEN, "Mã đơn vị tính \"" + code + "\" đã được dùng");
        }
        return uoms.saveAndFlush(new Uom(code, name, decimals));
    }

    @PreAuthorize("hasAuthority('masterdata.uom:update')")
    @Transactional
    public Uom update(UUID id, long expectedVersion, String name, int decimals, MasterStatus status) {
        Uom uom = uoms.findById(id).orElseThrow(() -> MasterDataNotFound.of("đơn vị tính", id));
        ETags.requireVersion(uom, expectedVersion);
        uom.update(name, decimals, status);
        return uoms.saveAndFlush(uom);
    }
}
