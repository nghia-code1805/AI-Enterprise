package vn.mep.accounting.internal.gl;

import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.DataScopes;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.TextSearch;

/**
 * Đọc sổ cái (ADR 0032); quyền {@code accounting.journal:read}, và quyền đó phải được giao ở toàn doanh nghiệp (ADR 0074): cùng mã với phiếu
 * kế toán, nhưng sổ cái là số của cả doanh nghiệp. Ghi sổ chỉ qua {@link GeneralLedger}.
 */
@Service
public class JournalEntryService {

    private static final String READ = "accounting.journal:read";

    private final JournalEntryRepository entries;
    private final DataScopes scopes;

    JournalEntryService(JournalEntryRepository entries, DataScopes scopes) {
        this.entries = entries;
        this.scopes = scopes;
    }

    /** Bút toán đã ghi, kèm các dòng theo số dòng. */
    public record EntryWithLines(JournalEntry entry, List<JournalLine> lines) {}

    /**
     * Điều kiện lọc bút toán; trường trống là không lọc.
     *
     * @param q           tìm trong số chứng từ gốc và diễn giải
     * @param accountCode số hiệu bắt đầu bằng; cùng {@code partnerId} phải khớp ở một dòng
     */
    public record Filter(
            @Nullable String q,
            @Nullable LedgerSource source,
            @Nullable UUID orgUnitId,
            @Nullable UUID partnerId,
            @Nullable String accountCode) {}

    /**
     * Bút toán có ngày hạch toán trong {@code [from, to]}.
     *
     * @throws BusinessException {@code INVALID_PARAMETER} khi {@code from} sau {@code to}; {@code FORBIDDEN} khi quyền chỉ được giao ở một
     *     đơn vị
     */
    @PreAuthorize("hasAuthority('accounting.journal:read')")
    @Transactional(readOnly = true)
    public Page<JournalEntry> page(LocalDate from, LocalDate to, Filter filter, Pageable pageable) {
        requireWholeTenant();
        if (from.isAfter(to)) {
            throw new BusinessException(
                    CommonErrorCode.INVALID_PARAMETER,
                    "Khoảng ngày không hợp lệ.",
                    List.of(new FieldViolation("from", "Ngày bắt đầu phải trước hoặc bằng ngày kết thúc.")));
        }
        Specification<JournalEntry> inRange = (root, query, cb) -> cb.between(root.get("entryDate"), from, to);
        return entries.findAll(
                inRange.and(TextSearch.equal("sourceType", filter.source()))
                        .and(TextSearch.equal("orgUnitId", filter.orgUnitId()))
                        .and(withLine(filter.partnerId(), filter.accountCode()))
                        .and(TextSearch.of(filter.q()).in("sourceDocNo", "description")),
                pageable);
    }

    @PreAuthorize("hasAuthority('accounting.journal:read')")
    @Transactional(readOnly = true)
    public EntryWithLines get(UUID id) {
        requireWholeTenant();
        JournalEntry entry = entries.findById(id)
                .orElseThrow(() -> new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy bút toán " + id));
        return new EntryWithLines(entry, entries.linesOf(id));
    }

    /** Mọi bút toán của một chứng từ kèm dòng; chứng từ chưa vào sổ thì danh sách trống. */
    @PreAuthorize("hasAuthority('accounting.journal:read')")
    @Transactional(readOnly = true)
    public List<EntryWithLines> ofDocument(String documentType, UUID documentId) {
        requireWholeTenant();
        List<JournalEntry> found =
                entries.findBySourceDocTypeAndSourceDocIdOrderByCreatedAtAscIdAsc(documentType, documentId);
        if (found.isEmpty()) {
            return List.of();
        }
        Map<UUID, List<JournalLine>> lines = entries
                .linesOf(found.stream().map(JournalEntry::getId).toList())
                .stream()
                .collect(Collectors.groupingBy(JournalLine::getJournalEntryId));
        return found.stream()
                .map(entry -> new EntryWithLines(entry, lines.getOrDefault(entry.getId(), List.of())))
                .toList();
    }

    private void requireWholeTenant() {
        scopes.requireWholeTenant(READ, "sổ cái");
    }

    private static Specification<JournalEntry> withLine(@Nullable UUID partnerId, @Nullable String accountCode) {
        return (root, query, cb) -> {
            if (partnerId == null && accountCode == null) {
                return cb.conjunction();
            }
            Subquery<Integer> lines = Objects.requireNonNull(query).subquery(Integer.class);
            Root<JournalLine> line = lines.from(JournalLine.class);
            Predicate matches = cb.equal(line.get("journalEntryId"), root.get("id"));
            if (partnerId != null) {
                matches = cb.and(matches, cb.equal(line.get("partnerId"), partnerId));
            }
            if (accountCode != null) {
                String code = accountCode.strip();
                matches = cb.and(matches, cb.equal(cb.substring(line.get("accountCode"), 1, code.length()), code));
            }
            return cb.exists(lines.select(cb.literal(1)).where(matches));
        };
    }
}
