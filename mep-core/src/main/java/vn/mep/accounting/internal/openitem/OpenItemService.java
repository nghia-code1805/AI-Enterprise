package vn.mep.accounting.internal.openitem;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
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

/**
 * Đọc công nợ mở, khớp tay và hủy lần khớp (ADR 0034). Quyền {@code accounting.open-item:read|update|cancel}; ghi đi qua
 * {@link OpenItemBook}.
 */
@Service
public class OpenItemService {

    /** Số khoản tối đa trong một lần khớp tay. */
    static final int MAX_PARTS = 100;

    /** Khoản mở kèm các dòng khớp đã chạm nó và lần khớp tương ứng. */
    public record OpenItemDetail(OpenItem item, List<ClearingLine> lines, List<Clearing> clearings) {}

    /** Lần khớp kèm các dòng. */
    public record ClearingDetail(Clearing clearing, List<ClearingLine> lines) {}

    private final OpenItemRepository items;
    private final ClearingRepository clearings;
    private final OpenItemBook book;

    OpenItemService(OpenItemRepository items, ClearingRepository clearings, OpenItemBook book) {
        this.items = items;
        this.clearings = clearings;
        this.book = book;
    }

    @PreAuthorize("hasAuthority('accounting.open-item:read')")
    @Transactional(readOnly = true)
    public Page<OpenItem> pageItems(
            @Nullable UUID partnerId,
            @Nullable String accountCode,
            @Nullable OpenItemStatus status,
            Pageable pageable) {
        return items.search(partnerId, accountCode == null ? null : accountCode.strip(), status, pageable);
    }

    @PreAuthorize("hasAuthority('accounting.open-item:read')")
    @Transactional(readOnly = true)
    public OpenItemDetail getItem(UUID id) {
        OpenItem item = items.findById(id)
                .orElseThrow(() -> new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy khoản mở " + id));
        List<ClearingLine> lines = clearings.linesOfItem(id);
        List<Clearing> touched = lines.isEmpty()
                ? List.of()
                : clearings.findAllByIdIn(lines.stream()
                        .map(ClearingLine::getClearingId)
                        .distinct()
                        .toList());
        return new OpenItemDetail(item, lines, touched);
    }

    @PreAuthorize("hasAuthority('accounting.open-item:read')")
    @Transactional(readOnly = true)
    public Page<Clearing> pageClearings(@Nullable UUID partnerId, @Nullable ClearingStatus status, Pageable pageable) {
        return clearings.search(partnerId, status, pageable);
    }

    @PreAuthorize("hasAuthority('accounting.open-item:read')")
    @Transactional(readOnly = true)
    public ClearingDetail getClearing(UUID id) {
        return detail(id);
    }

    /**
     * Khớp tay (ADR 0034): các khoản cùng tài khoản và đối tượng, tổng phần bên Nợ bằng bên Có, mỗi phần không vượt số còn mở.
     *
     * @throws BusinessException {@code VALIDATION} (ít hơn hai khoản, khoản lặp, số tiền không phải VND nguyên dương),
     *     {@code CLEARING_INVALID}
     */
    @PreAuthorize("hasAuthority('accounting.open-item:update')")
    @Transactional
    public ClearingDetail clear(List<OpenItemBook.Part> parts, @Nullable String note) {
        List<FieldViolation> violations = new ArrayList<>();
        if (parts.size() < 2 || parts.size() > MAX_PARTS) {
            violations.add(new FieldViolation("items", "Khớp từ 2 tới " + MAX_PARTS + " khoản mở."));
        }
        Set<UUID> seen = new HashSet<>();
        for (int i = 0; i < parts.size(); i++) {
            OpenItemBook.Part part = parts.get(i);
            if (!seen.add(part.openItemId())) {
                violations.add(new FieldViolation("items[" + i + "].openItemId", "Khoản mở đã có ở dòng trước."));
            }
            BigDecimal amount = part.amount();
            if (amount.signum() <= 0 || amount.stripTrailingZeros().scale() > 0) {
                violations.add(new FieldViolation("items[" + i + "].amount", "Số khớp là số VND nguyên dương."));
            }
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(CommonErrorCode.VALIDATION, "Lần khớp không hợp lệ.", violations);
        }
        String trimmed = note == null || note.isBlank() ? null : note.strip();
        UUID id = book.clearManually(
                parts.stream()
                        .map(part -> new OpenItemBook.Part(
                                part.openItemId(), part.amount().setScale(0)))
                        .toList(),
                trimmed);
        return detail(id);
    }

    /**
     * Hủy một lần khớp kèm lý do; số đã khớp trả về các khoản mở.
     *
     * @throws BusinessException {@code VALIDATION} (lý do ngoài 10–500 ký tự), {@code NOT_FOUND}, {@code CONFLICT},
     *     {@code CLEARING_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('accounting.open-item:cancel')")
    @Transactional
    public ClearingDetail cancel(UUID id, long expectedVersion, String reason) {
        String trimmed = reason.strip();
        if (trimmed.length() < 10 || trimmed.length() > 500) {
            throw new BusinessException(
                    CommonErrorCode.VALIDATION,
                    "Lý do hủy lần khớp không hợp lệ.",
                    List.of(new FieldViolation("reason", "Lý do dài từ 10 tới 500 ký tự.")));
        }
        book.cancel(id, expectedVersion, trimmed);
        return detail(id);
    }

    private ClearingDetail detail(UUID id) {
        Clearing clearing = clearings
                .findById(id)
                .orElseThrow(() -> new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy lần khớp " + id));
        return new ClearingDetail(clearing, clearings.linesOf(id));
    }
}
