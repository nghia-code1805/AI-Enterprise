package vn.mep.platform.internal.document;

import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.internal.document.DocumentTypeCatalog.DocumentType;
import vn.mep.platform.kernel.ApprovalRequest;
import vn.mep.platform.kernel.ApprovalSource;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.DataScope;
import vn.mep.platform.kernel.DataScopes;
import vn.mep.platform.kernel.DocumentEntity;
import vn.mep.platform.kernel.DocumentParty;
import vn.mep.platform.kernel.SeparationLevel;

/**
 * Hàng chờ duyệt của người đang đăng nhập (ADR 0073): chỉ những việc người đó <b>duyệt được ngay</b> (TK-210), cũ nhất trước. Tìm ứng
 * viên ở mục lục, rồi xét từng việc bằng {@link ApprovalVerdict}. Không đòi quyền riêng: ai không giữ quyền duyệt nào thì nhận danh
 * sách rỗng.
 */
@Service
public class ApprovalInboxService {

    /** Số chứng từ đang chờ được xét mỗi lần, và số việc tối đa mỗi {@link ApprovalSource} góp vào. */
    static final int MAX_CANDIDATES = 1_000;

    private static final Comparator<ApprovalInboxItem> OLDEST_FIRST = Comparator.comparing(
                    ApprovalInboxItem::requestedAt)
            .thenComparing(item -> item.id().toString());

    private final JdbcClient jdbc;
    private final EntityManager entityManager;
    private final DocumentTypeCatalog types;
    private final DocumentEventStore events;
    private final ObjectProvider<ApprovalFlowResolver> flows;
    private final ApproverRoles approverRoles;
    private final DataScopes scopes;
    private final List<ApprovalSource> sources;

    ApprovalInboxService(
            JdbcClient jdbc,
            EntityManager entityManager,
            DocumentTypeCatalog types,
            DocumentEventStore events,
            ObjectProvider<ApprovalFlowResolver> flows,
            ApproverRoles approverRoles,
            DataScopes scopes,
            List<ApprovalSource> sources) {
        this.jdbc = jdbc;
        this.entityManager = entityManager;
        this.types = types;
        this.events = events;
        this.flows = flows;
        this.approverRoles = approverRoles;
        this.scopes = scopes;
        this.sources = List.copyOf(sources);
    }

    /**
     * Một việc chờ duyệt.
     *
     * @param type         loại chứng từ, hoặc loại việc của danh mục như {@code CUSTOMER}
     * @param amount       null khi không có số tiền, khi là tiền lương, hoặc khi người xem thiếu quyền thấy giá
     * @param requestedBy  người trình
     * @param currentLevel cấp đang chờ; null với việc của danh mục (luôn một cấp)
     */
    public record ApprovalInboxItem(
            String type,
            UUID id,
            @Nullable String summary,
            @Nullable DocumentParty party,
            @Nullable UUID orgUnitId,
            @Nullable LocalDate docDate,
            @Nullable BigDecimal amount,
            UUID requestedBy,
            Instant requestedAt,
            @Nullable Integer currentLevel,
            @Nullable Integer totalLevels) {}

    /**
     * Hàng chờ.
     *
     * @param total tổng số việc duyệt được trong phần đã xét
     * @param more  còn việc đang chờ chưa xét tới, nên {@code total} là số tối thiểu
     */
    public record ApprovalInbox(List<ApprovalInboxItem> items, int total, boolean more) {}

    /** Ứng viên đọc từ mục lục. */
    private record Candidate(
            UUID id,
            DocumentType type,
            UUID orgUnitId,
            LocalDate docDate,
            @Nullable String summary,
            @Nullable DocumentParty party,
            @Nullable BigDecimal amount,
            SeparationLevel separationLevel,
            int extraLevels,
            String approvalFlowType,
            boolean requiresConfiguredFlow,
            UUID createdBy,
            @Nullable UUID submittedBy,
            @Nullable Instant submittedAt,
            Instant updatedAt) {}

    /** @param limit số dòng trả về; tổng số vẫn đếm trên mọi việc đã xét */
    @Transactional(readOnly = true)
    public ApprovalInbox inbox(int limit) {
        CurrentUser user = CurrentUser.require();
        List<ApprovalInboxItem> items = new ArrayList<>();
        boolean more = documents(user, items);
        for (ApprovalSource source : sources) {
            List<ApprovalRequest> requests = source.approvableBy(user, MAX_CANDIDATES);
            more |= requests.size() >= MAX_CANDIDATES;
            requests.forEach(request -> items.add(item(request)));
        }
        items.sort(OLDEST_FIRST);
        return new ApprovalInbox(List.copyOf(items.subList(0, Math.min(limit, items.size()))), items.size(), more);
    }

    /** Thêm các chứng từ duyệt được vào {@code items}; trả true khi còn chứng từ đang chờ chưa xét. */
    private boolean documents(CurrentUser user, List<ApprovalInboxItem> items) {
        Map<String, DataScope> scopeOf = scopes.of(types.all().stream()
                .map(DocumentType::approvePermission)
                .filter(user::hasPermission)
                .collect(Collectors.toSet()));
        if (scopeOf.isEmpty()) {
            return false;
        }
        List<Candidate> found = candidates(user, scopeOf);
        boolean more = found.size() > MAX_CANDIDATES;
        List<Candidate> candidates = more ? found.subList(0, MAX_CANDIDATES) : found;
        if (candidates.isEmpty()) {
            return false;
        }
        Set<String> documentTypes =
                candidates.stream().map(candidate -> candidate.type().type()).collect(Collectors.toSet());
        Map<UUID, List<DocumentEvent>> histories = events.histories(
                documentTypes, candidates.stream().map(Candidate::id).toList());
        Map<UUID, BigDecimal> confidential = confidentialAmounts(candidates);
        ApproverRoles.Held roles = approverRoles.heldBy(user.userId());
        ApprovalFlows approvalFlows = flows.getIfAvailable(SingleStepApprovalFlowResolver::new)
                .load(candidates.stream().map(Candidate::approvalFlowType).collect(Collectors.toSet()));
        for (Candidate candidate : candidates) {
            BigDecimal flowAmount =
                    candidate.type().confidentialAmount() ? confidential.get(candidate.id()) : candidate.amount();
            ApprovalVerdict verdict = ApprovalVerdict.of(
                    ref(user.tenantId(), candidate, flowAmount),
                    histories.getOrDefault(candidate.id(), List.of()),
                    user.userId(),
                    scopeOf.get(candidate.type().approvePermission()),
                    roles,
                    approvalFlows);
            if (verdict.approvable()) {
                items.add(item(user, candidate, verdict.step()));
            }
        }
        return more;
    }

    /** Chứng từ đang chờ của các loại người này giữ quyền duyệt, trong phạm vi của quyền, không phải do chính họ lập. */
    private List<Candidate> candidates(CurrentUser user, Map<String, DataScope> scopeOf) {
        // Mỗi loại có phạm vi riêng: loại có hiệu lực cả doanh nghiệp gộp một nhóm, loại bị giới hạn đi theo cặp (loại,
        // đơn vị).
        List<String> everywhere = new ArrayList<>();
        StringBuilder where = new StringBuilder();
        Map<String, Object> params = new HashMap<>();
        for (DocumentType type : types.all()) {
            DataScope scope = scopeOf.get(type.approvePermission());
            if (scope == null) {
                continue;
            }
            Set<UUID> units = scope.units();
            if (units == null) {
                everywhere.add(type.type());
            } else if (!units.isEmpty()) {
                String n = Integer.toString(params.size());
                where.append(where.isEmpty() ? "" : " or ")
                        .append("(document_type = :type")
                        .append(n)
                        .append(" and org_unit_id in (:units")
                        .append(n)
                        .append("))");
                params.put("type" + n, type.type());
                params.put("units" + n, units);
            }
        }
        if (!everywhere.isEmpty()) {
            where.append(where.isEmpty() ? "" : " or ").append("document_type in (:everywhere)");
            params.put("everywhere", everywhere);
        }
        if (where.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                        select id, document_type, org_unit_id, doc_date, summary, party_kind, party_id, amount,
                            separation_level, extra_levels, approval_flow_type, requires_configured_flow, created_by,
                            submitted_by, submitted_at, updated_at
                        from plt.document_index
                        where status = 'PENDING_APPROVAL' and created_by <> :me and (
                        """ + where + ") order by submitted_at, id limit " + (MAX_CANDIDATES + 1))
                .param("me", user.userId())
                .params(params)
                .query((rs, row) -> read(rs))
                .list();
    }

    private Candidate read(ResultSet rs) throws SQLException {
        java.sql.Timestamp submittedAt = rs.getTimestamp("submitted_at");
        return new Candidate(
                rs.getObject("id", UUID.class),
                types.require(rs.getString("document_type")),
                rs.getObject("org_unit_id", UUID.class),
                rs.getObject("doc_date", LocalDate.class),
                rs.getString("summary"),
                DocumentIndexQueries.party(rs),
                rs.getBigDecimal("amount"),
                SeparationLevel.valueOf(rs.getString("separation_level")),
                rs.getInt("extra_levels"),
                rs.getString("approval_flow_type"),
                rs.getBoolean("requires_configured_flow"),
                rs.getObject("created_by", UUID.class),
                rs.getObject("submitted_by", UUID.class),
                submittedAt == null ? null : submittedAt.toInstant(),
                rs.getTimestamp("updated_at").toInstant());
    }

    /**
     * Số tiền lương không nằm ở mục lục (TK-213) nhưng vẫn quyết định luồng duyệt, nên đọc từ chính chứng từ, chỉ để chọn luồng. Mỗi loại
     * một câu.
     */
    private Map<UUID, BigDecimal> confidentialAmounts(List<Candidate> candidates) {
        Map<UUID, BigDecimal> amounts = new HashMap<>();
        candidates.stream()
                .filter(candidate -> candidate.type().confidentialAmount())
                .collect(Collectors.groupingBy(Candidate::type, Collectors.mapping(Candidate::id, Collectors.toList())))
                .forEach((type, ids) -> entityManager
                        .createQuery(
                                "select d from " + type.entityName() + " d where d.id in (:ids)", DocumentEntity.class)
                        .setParameter("ids", ids)
                        .getResultList()
                        .forEach(document -> {
                            BigDecimal amount = document.approvalAmount();
                            if (amount != null) {
                                amounts.put(document.requireId(), amount);
                            }
                        }));
        return amounts;
    }

    private static DocumentRef ref(UUID tenantId, Candidate candidate, @Nullable BigDecimal amount) {
        return new DocumentRef(
                tenantId,
                candidate.type().type(),
                candidate.id(),
                candidate.createdBy(),
                candidate.orgUnitId(),
                candidate.docDate(),
                candidate.separationLevel(),
                amount,
                0,
                candidate.extraLevels(),
                candidate.approvalFlowType(),
                candidate.requiresConfiguredFlow());
    }

    private static ApprovalInboxItem item(CurrentUser user, Candidate candidate, ApprovalStep step) {
        return new ApprovalInboxItem(
                candidate.type().type(),
                candidate.id(),
                candidate.summary(),
                candidate.party(),
                candidate.orgUnitId(),
                candidate.docDate(),
                DocumentIndexQueries.visibleAmount(user, candidate.type(), candidate.amount()),
                candidate.submittedBy() == null ? candidate.createdBy() : candidate.submittedBy(),
                candidate.submittedAt() == null ? candidate.updatedAt() : candidate.submittedAt(),
                step.currentLevel(),
                Math.max(step.currentLevel(), step.totalLevels()));
    }

    private static ApprovalInboxItem item(ApprovalRequest request) {
        return new ApprovalInboxItem(
                request.type(),
                request.id(),
                DocumentIndexRow.shorten(request.summary()),
                request.party(),
                null,
                null,
                request.amount(),
                request.requestedBy(),
                request.requestedAt(),
                null,
                null);
    }
}
