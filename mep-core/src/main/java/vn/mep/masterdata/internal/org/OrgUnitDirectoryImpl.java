package vn.mep.masterdata.internal.org;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.masterdata.internal.MasterStatus;
import vn.mep.masterdata.internal.StockReferences;
import vn.mep.platform.kernel.OrgUnitDirectory;

/** Cài {@link OrgUnitDirectory} cho {@code platform} (ADR 0028, mục 5): đơn vị có trong tenant hiện tại và đang dùng. */
@Component
class OrgUnitDirectoryImpl implements OrgUnitDirectory {

    private final JdbcClient jdbc;
    private final StockReferences stock;

    OrgUnitDirectoryImpl(JdbcClient jdbc, StockReferences stock) {
        this.jdbc = jdbc;
        this.stock = stock;
    }

    /**
     * Tham gia transaction đang chạy; ngoài transaction thì tự mở một transaction để RLS nhận đúng tenant. Đọc kèm
     * {@code FOR SHARE} và giữ tới hết transaction của người gọi: việc ngừng dùng đơn vị (khóa dòng {@code FOR UPDATE} ở
     * {@code OrgUnitService}) phải chờ người đang đặt kho hay giao vai trò vào đơn vị này, và ngược lại người đến sau thấy
     * đơn vị đã ngừng dùng.
     */
    @Transactional
    @Override
    public boolean existsActive(UUID orgUnitId) {
        return !jdbc.sql("select 1 from md.org_unit where id = :id and status = :status for share")
                .param("id", orgUnitId)
                .param("status", MasterStatus.ACTIVE.name())
                .query(Integer.class)
                .list()
                .isEmpty();
    }

    /** Không khóa: đơn vị không bị xóa ({@code mep_app} không có {@code delete}), trạng thái không quan trọng ở đây. */
    @Transactional
    @Override
    public boolean exists(UUID orgUnitId) {
        return !jdbc.sql("select 1 from md.org_unit where id = :id")
                .param("id", orgUnitId)
                .query(Integer.class)
                .list()
                .isEmpty();
    }

    @Transactional
    @Override
    public Optional<UUID> idByCode(String code) {
        return jdbc.sql("select id from md.org_unit where lower(code) = lower(:code)")
                .param("code", code)
                .query(UUID.class)
                .optional();
    }

    @Transactional
    @Override
    public Map<UUID, Set<UUID>> withDescendants(Collection<UUID> rootIds) {
        return stock.orgUnitsWithin(rootIds);
    }
}
