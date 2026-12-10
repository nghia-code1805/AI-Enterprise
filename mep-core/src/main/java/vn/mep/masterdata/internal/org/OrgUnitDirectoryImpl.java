package vn.mep.masterdata.internal.org;

import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.masterdata.internal.MasterStatus;
import vn.mep.platform.kernel.OrgUnitDirectory;

/** Cài {@link OrgUnitDirectory} cho {@code platform} (ADR 0028, mục 5): đơn vị có trong tenant hiện tại và đang dùng. */
@Component
class OrgUnitDirectoryImpl implements OrgUnitDirectory {

    private final JdbcClient jdbc;

    OrgUnitDirectoryImpl(JdbcClient jdbc) {
        this.jdbc = jdbc;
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
}
