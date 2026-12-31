package vn.mep.accounting.internal.gl;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/** Sổ cái, chỉ đọc ({@code /api/journal-entries}, ADR 0032). Quyền kiểm ở {@link JournalEntryService}. */
@RestController
@Profile("api")
@RequestMapping("/api/journal-entries")
public class JournalEntryController {

    private final JournalEntryService service;

    JournalEntryController(JournalEntryService service) {
        this.service = service;
    }

    /** Bút toán có ngày hạch toán trong {@code [from, to]} (bắt buộc); {@code accountCode} là số hiệu bắt đầu bằng. */
    @GetMapping
    public PageResult<JournalEntryView> list(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) @Nullable String q,
            @RequestParam(required = false) @Nullable LedgerSource source,
            @RequestParam(required = false) @Nullable UUID orgUnitId,
            @RequestParam(required = false) @Nullable UUID partnerId,
            @RequestParam(required = false) @Nullable String accountCode,
            @SortableBy(
                            value = {"entryDate", "createdAt"},
                            defaultSort = "entryDate,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(
                        from,
                        to,
                        new JournalEntryService.Filter(q, source, orgUnitId, partnerId, accountCode),
                        pageQuery.toPageable()))
                .map(JournalEntryController::view);
    }

    /** Một bút toán kèm các dòng. */
    @GetMapping("/{id}")
    public JournalEntryDetailView get(@PathVariable UUID id) {
        return detail(service.get(id));
    }

    /** Mọi bút toán của một chứng từ kèm dòng, theo thứ tự ghi sổ; chứng từ chưa vào sổ thì danh sách trống. */
    @GetMapping("/of-document")
    public List<JournalEntryDetailView> ofDocument(@RequestParam String documentType, @RequestParam UUID documentId) {
        return service.ofDocument(documentType, documentId).stream()
                .map(JournalEntryController::detail)
                .toList();
    }

    private static JournalEntryDetailView detail(JournalEntryService.EntryWithLines found) {
        return new JournalEntryDetailView(
                view(found.entry()),
                found.lines().stream().map(JournalEntryController::lineView).toList());
    }

    private static JournalEntryView view(JournalEntry entry) {
        return new JournalEntryView(
                entry.getId(),
                entry.getEntryDate(),
                entry.getFiscalPeriodId(),
                entry.getOrgUnitId(),
                entry.getSourceType(),
                entry.getSourceDocType(),
                entry.getSourceDocId(),
                entry.getSourceDocNo(),
                entry.getSourceEventId(),
                entry.getReversalOfId(),
                entry.getDescription(),
                entry.getTotalAmount(),
                entry.getCreatedAt(),
                entry.getCreatedBy());
    }

    private static JournalEntryLineView lineView(JournalLine line) {
        return new JournalEntryLineView(
                line.getLineNo(),
                line.getAccountCode(),
                line.getSystemCode(),
                line.getDebit(),
                line.getCredit(),
                line.getDescription(),
                line.getPartnerType(),
                line.getPartnerId(),
                line.getOrgUnitId(),
                line.getCurrency(),
                line.getFxAmount(),
                line.getFxRate(),
                line.getProductionOrderId());
    }

    public record JournalEntryView(
            UUID id,
            LocalDate entryDate,
            UUID fiscalPeriodId,
            UUID orgUnitId,
            LedgerSource sourceType,
            String sourceDocType,
            UUID sourceDocId,
            @Nullable String sourceDocNo,
            @Nullable UUID sourceEventId,
            @Nullable UUID reversalOfId,
            String description,
            BigDecimal totalAmount,
            Instant createdAt,
            UUID createdBy) {}

    public record JournalEntryLineView(
            int lineNo,
            String accountCode,
            String systemCode,
            BigDecimal debit,
            BigDecimal credit,
            @Nullable String description,
            @Nullable PartnerType partnerType,
            @Nullable UUID partnerId,
            @Nullable UUID orgUnitId,
            @Nullable String currency,
            @Nullable BigDecimal fxAmount,
            @Nullable BigDecimal fxRate,
            @Nullable UUID productionOrderId) {}

    public record JournalEntryDetailView(JournalEntryView entry, List<JournalEntryLineView> lines) {}
}
