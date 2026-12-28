package vn.mep.masterdata.internal.org;

import java.util.UUID;
import org.springframework.stereotype.Component;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.DataScopes;

/**
 * Phạm vi dữ liệu theo đơn vị tổ chức cho thao tác ghi (mục 10.1, ADR 0020 và 0028). Luật nằm ở {@link DataScopes} (ADR 0074), lớp này
 * chỉ là lối vào của {@code masterdata} cho kho, vị trí và cho {@code MasterDataApi.requireWriteScope}. Gọi trong transaction của
 * service.
 */
@Component
public class OrgScope {

    private final DataScopes scopes;

    OrgScope(DataScopes scopes) {
        this.scopes = scopes;
    }

    /**
     * Bảo đảm người dùng hiện tại giữ {@code permission} ở một phạm vi chứa {@code orgUnitId}.
     *
     * @throws BusinessException {@code MEP-API-FORBIDDEN} khi mọi lần giao quyền đều ở đơn vị khác
     */
    public void requireWriteScope(String permission, UUID orgUnitId, String what) {
        scopes.requireWriteScope(permission, orgUnitId, what);
    }
}
