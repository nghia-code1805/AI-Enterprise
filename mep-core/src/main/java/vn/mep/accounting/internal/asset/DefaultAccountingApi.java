package vn.mep.accounting.internal.asset;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.accounting.AccountingApi;

/** Cài đặt {@link AccountingApi}; không kiểm quyền, người gọi đã kiểm quyền của mình. */
@Service
class DefaultAccountingApi implements AccountingApi {

    private final JdbcClient jdbc;

    DefaultAccountingApi(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<FixedAssetInfo> fixedAsset(UUID fixedAssetId) {
        return fixedAssets(List.of(fixedAssetId)).stream().findFirst();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<FixedAssetInfo> fixedAssets(Collection<UUID> fixedAssetIds) {
        if (fixedAssetIds.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("select id, code, name, status from acc.fixed_asset where id in (:ids)")
                .param("ids", fixedAssetIds)
                .query((rs, row) -> new FixedAssetInfo(
                        rs.getObject("id", UUID.class),
                        rs.getString("code"),
                        rs.getString("name"),
                        FixedAssetState.valueOf(rs.getString("status"))))
                .list();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<UUID> fixedAssetIdByCode(String code) {
        return jdbc.sql("select id from acc.fixed_asset where lower(code) = lower(:code) and status = 'ACTIVE'")
                .param("code", code)
                .query(UUID.class)
                .optional();
    }
}
