package vn.mep.accounting.internal.gl;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.FieldViolation;

/** Đọc sổ cái (ADR 0032); quyền {@code accounting.journal:read}. Ghi sổ chỉ qua {@link GeneralLedger}. */
@Service
public class JournalEntryService {

    private final JournalEntryRepository entries;

    JournalEntryService(JournalEntryRepository entries) {
        this.entries = entries;
    }

    /** Bút toán đã ghi, kèm các dòng theo số dòng. */
    public record EntryWithLines(JournalEntry entry, List<JournalLine> lines) {}

    /**
     * Bút toán có ngày hạch toán trong {@code [from, to]}, lọc theo nguồn nếu có.
     *
     * @throws BusinessException {@code INVALID_PARAMETER} khi {@code from} sau {@code to}
     */
    @PreAuthorize("hasAuthority('accounting.journal:read')")
    @Transactional(readOnly = true)
    public Page<JournalEntry> page(LocalDate from, LocalDate to, @Nullable LedgerSource source, Pageable pageable) {
        if (from.isAfter(to)) {
            throw new BusinessException(
                    CommonErrorCode.INVALID_PARAMETER,
                    "Khoảng ngày không hợp lệ.",
                    List.of(new FieldViolation("from", "Ngày bắt đầu phải trước hoặc bằng ngày kết thúc.")));
        }
        return source == null
                ? entries.findByEntryDateBetween(from, to, pageable)
                : entries.findByEntryDateBetweenAndSourceType(from, to, source, pageable);
    }

    @PreAuthorize("hasAuthority('accounting.journal:read')")
    @Transactional(readOnly = true)
    public EntryWithLines get(UUID id) {
        JournalEntry entry = entries.findById(id)
                .orElseThrow(() -> new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy bút toán " + id));
        return new EntryWithLines(entry, entries.linesOf(id));
    }
}
