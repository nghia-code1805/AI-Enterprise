package vn.mep.masterdata.internal.uom;

import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.simple.JdbcClient;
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
import vn.mep.platform.kernel.TextSearch;

/** Đơn vị tính (ADR 0028); quyền {@code masterdata.uom:*} kiểm ở đây. */
@Service
public class UomService {

    private static final String LOCK = "md.uom";

    private static final String TOPIC = "md.uom";

    private final UomRepository uoms;
    private final MasterDataLocks locks;
    private final JdbcClient jdbc;
    private final PlatformApi platform;

    UomService(UomRepository uoms, MasterDataLocks locks, JdbcClient jdbc, PlatformApi platform) {
        this.uoms = uoms;
        this.locks = locks;
        this.jdbc = jdbc;
        this.platform = platform;
    }

    @PreAuthorize("hasAuthority('masterdata.uom:read')")
    @Transactional(readOnly = true)
    public Page<Uom> page(@Nullable String q, @Nullable MasterStatus status, Pageable pageable) {
        return TextSearch.of(q).page(uoms, TextSearch.equal("status", status), pageable);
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
        Uom saved = uoms.saveAndFlush(new Uom(code, name, decimals));
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    @PreAuthorize("hasAuthority('masterdata.uom:update')")
    @Transactional
    public Uom update(UUID id, long expectedVersion, String name, int decimals, MasterStatus status) {
        // Khóa dòng trước khi đếm mặt hàng dùng nó: mặt hàng chọn đơn vị này giữ khóa chia sẻ, nên hai bên xếp hàng.
        Uom uom = uoms.findForUpdate(id).orElseThrow(() -> MasterDataNotFound.of("đơn vị tính", id));
        ETags.requireVersion(uom, expectedVersion);
        if (status == MasterStatus.INACTIVE && uom.getStatus() == MasterStatus.ACTIVE) {
            requireUnused(uom);
        }
        uom.update(name, decimals, status);
        Uom saved = uoms.saveAndFlush(uom);
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    private void requireUnused(Uom uom) {
        Long items = jdbc.sql("select count(*) from md.item where base_uom_id = :id and status = 'ACTIVE'")
                .param("id", uom.requireId())
                .query(Long.class)
                .single();
        Long conversions = jdbc.sql("select count(*) from md.uom_conversion where uom_id = :id and status = 'ACTIVE'")
                .param("id", uom.requireId())
                .query(Long.class)
                .single();
        if (items > 0 || conversions > 0) {
            throw new BusinessException(
                    MasterDataErrorCode.IN_USE,
                    "Đơn vị tính \"" + uom.getCode()
                            + "\" còn mặt hàng hoặc quy đổi đang dùng; ngừng dùng chúng trước");
        }
    }
}
