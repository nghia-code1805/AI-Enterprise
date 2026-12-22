package vn.mep.inventory.internal.stock;

import java.time.Clock;
import java.time.LocalDate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.inventory.internal.InventoryErrorCode;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.ETags;

/**
 * Phương pháp giá xuất kho của tenant (ADR 0046, Q-1): mặc định bình quân di động; đổi chỉ khi năm hiện tại chưa có phiếu kho
 * nào ghi sổ (nhất quán trong niên độ, VAS 02), cần đăng nhập hai lớp (quyền {@code inventory.costing-policy:update}). Phiên bản
 * khi chưa có dòng là 0.
 */
@Service
public class CostingPolicyService {

    /** Chủ đề change feed. */
    public static final String TOPIC = "inv.costing_policy";

    private final CostingPolicyRepository policies;
    private final StockLedger ledger;
    private final JdbcClient jdbc;
    private final PlatformApi platform;
    private final Clock clock;

    CostingPolicyService(
            CostingPolicyRepository policies, StockLedger ledger, JdbcClient jdbc, PlatformApi platform, Clock clock) {
        this.policies = policies;
        this.ledger = ledger;
        this.jdbc = jdbc;
        this.platform = platform;
        this.clock = clock;
    }

    /** Phương pháp hiện tại và phiên bản (ETag). */
    public record Current(CostingMethod method, long version) {}

    @PreAuthorize("hasAuthority('inventory.costing-policy:read')")
    @Transactional(readOnly = true)
    public Current current() {
        return policies.findCurrent()
                .map(policy -> new Current(policy.getMethod(), versionOf(policy)))
                .orElse(new Current(CostingMethod.MOVING_AVERAGE, 0));
    }

    /**
     * Đổi phương pháp.
     *
     * @throws BusinessException {@code CONFLICT} (phiên bản lệch), {@code COSTING_POLICY_LOCKED}
     */
    @PreAuthorize("hasAuthority('inventory.costing-policy:update')")
    @Transactional
    public Current change(long expectedVersion, CostingMethod method) {
        CostingPolicy policy = policies.findForUpdate().orElse(null);
        if (policy == null) {
            if (expectedVersion != 0) {
                throw new BusinessException(CommonErrorCode.CONFLICT, "Phương pháp giá đã đổi; tải lại rồi thử lại.");
            }
        } else {
            ETags.requireVersion(policy, expectedVersion);
        }
        CostingMethod currentMethod = policy == null ? CostingMethod.MOVING_AVERAGE : policy.getMethod();
        if (currentMethod == method) {
            return new Current(method, policy == null ? 0 : versionOf(policy));
        }
        LocalDate today = LocalDate.now(clock);
        Boolean posted = jdbc.sql("""
                        select exists (select 1 from inv.stock_move
                                       where status = 'POSTED' and doc_date between :from and :to)
                        """)
                .param("from", today.withDayOfYear(1))
                .param("to", today.withDayOfYear(today.lengthOfYear()))
                .query(Boolean.class)
                .single();
        if (Boolean.TRUE.equals(posted)) {
            throw new BusinessException(
                    InventoryErrorCode.COSTING_POLICY_LOCKED,
                    "Năm " + today.getYear() + " đã có phiếu kho ghi sổ; chỉ đổi phương pháp giá từ đầu năm sau.");
        }
        CostingPolicy saved;
        if (policy == null) {
            saved = policies.saveAndFlush(new CostingPolicy(method));
        } else {
            policy.change(method);
            saved = policies.saveAndFlush(policy);
        }
        ledger.switchMethod(method, today);
        platform.notifyChange(TOPIC, saved.requireId());
        return new Current(saved.getMethod(), versionOf(saved));
    }

    private static long versionOf(CostingPolicy policy) {
        Long version = policy.getVersion();
        return version == null ? 0 : version;
    }
}
