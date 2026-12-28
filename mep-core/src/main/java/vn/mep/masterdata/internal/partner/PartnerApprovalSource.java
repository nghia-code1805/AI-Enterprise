package vn.mep.masterdata.internal.partner;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import vn.mep.platform.kernel.ApprovalRequest;
import vn.mep.platform.kernel.ApprovalSource;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.DocumentParty;

/**
 * Năm việc chờ duyệt của danh mục cho hàng chờ chung (ADR 0073, TK-211): khách hàng và nhà cung cấp mới, liên kết bù trừ, đề nghị tăng
 * hạn mức công nợ, đề nghị sửa tên hoặc mã số thuế. Điều kiện giống lúc bấm duyệt: đủ quyền và không phải người lập (hay người đã sửa
 * bản nháp).
 */
@Component
class PartnerApprovalSource implements ApprovalSource {

    private static final String CUSTOMER_APPROVE = "masterdata.customer:approve";
    private static final String SUPPLIER_APPROVE = "masterdata.supplier:approve";

    /** Một nguồn: loại việc, quyền duyệt, câu đọc trả (id, summary, party_kind, party_id, amount, created_by, created_at). */
    private record Queue(String type, String permission, String sql) {}

    private static final List<Queue> QUEUES = List.of(
            draft("CUSTOMER", CUSTOMER_APPROVE, "md.customer"),
            draft("SUPPLIER", SUPPLIER_APPROVE, "md.supplier"),
            new Queue("CUSTOMER_SUPPLIER_LINK", "masterdata.customer-supplier-link:approve", """
                    select l.id, c.code || ' – ' || s.code as summary, 'CUSTOMER' as party_kind,
                        l.customer_id as party_id, null::numeric as amount, l.created_by, l.created_at
                    from md.customer_supplier_link l
                    join md.customer c on c.tenant_id = l.tenant_id and c.id = l.customer_id
                    join md.supplier s on s.tenant_id = l.tenant_id and s.id = l.supplier_id
                    where l.status = 'PENDING' and l.created_by <> :me"""),
            new Queue("CUSTOMER_CREDIT_LIMIT_CHANGE", "masterdata.customer-credit-limit:approve", """
                    select l.id, l.reason as summary, 'CUSTOMER' as party_kind, l.customer_id as party_id,
                        l.requested_limit as amount, l.created_by, l.created_at
                    from md.customer_credit_limit_change l
                    where l.status = 'PENDING' and l.created_by <> :me"""),
            identity("CUSTOMER", CUSTOMER_APPROVE, "customer_id"),
            identity("SUPPLIER", SUPPLIER_APPROVE, "supplier_id"));

    private final JdbcClient jdbc;

    PartnerApprovalSource(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    private static Queue draft(String kind, String permission, String table) {
        return new Queue(
                kind,
                permission,
                "select l.id, l.code || ' – ' || l.name as summary, '" + kind + "' as party_kind, l.id as party_id,"
                        + " null::numeric as amount, l.created_by, l.created_at from " + table
                        + " l where l.status = 'DRAFT' and l.created_by <> :me and not (:me = any (l.draft_editors))");
    }

    private static Queue identity(String kind, String permission, String column) {
        return new Queue(
                "PARTNER_IDENTITY_CHANGE",
                permission,
                "select l.id, l.reason as summary, '" + kind + "' as party_kind, l." + column + " as party_id,"
                        + " null::numeric as amount, l.created_by, l.created_at from md.partner_identity_change l"
                        + " where l.status = 'PENDING' and l." + column + " is not null and l.created_by <> :me");
    }

    @Override
    public List<ApprovalRequest> approvableBy(CurrentUser user, int limit) {
        List<ApprovalRequest> requests = new ArrayList<>();
        for (Queue queue : QUEUES) {
            if (!user.hasPermission(queue.permission())) {
                continue;
            }
            requests.addAll(jdbc.sql(queue.sql() + " order by l.created_at, l.id limit :limit")
                    .param("me", user.userId())
                    .param("limit", limit)
                    .query((rs, row) -> {
                        BigDecimal amount = rs.getBigDecimal("amount");
                        return new ApprovalRequest(
                                queue.type(),
                                rs.getObject("id", UUID.class),
                                rs.getString("summary"),
                                new DocumentParty(rs.getString("party_kind"), rs.getObject("party_id", UUID.class)),
                                amount,
                                rs.getObject("created_by", UUID.class),
                                rs.getTimestamp("created_at").toInstant());
                    })
                    .list());
        }
        return requests;
    }
}
