package vn.mep.accounting.internal.asset;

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
        return jdbc.sql("select id, code, name, status = 'CANCELLED' as cancelled from acc.fixed_asset where id = :id")
                .param("id", fixedAssetId)
                .query((rs, row) -> new FixedAssetInfo(
                        rs.getObject("id", UUID.class),
                        rs.getString("code"),
                        rs.getString("name"),
                        rs.getBoolean("cancelled")))
                .optional();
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
