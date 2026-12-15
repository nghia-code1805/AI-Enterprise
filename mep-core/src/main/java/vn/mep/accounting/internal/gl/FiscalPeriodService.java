package vn.mep.accounting.internal.gl;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.accounting.internal.AccountingErrorCode;
import vn.mep.accounting.internal.AccountingLocks;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Kỳ kế toán (ADR 0032): mở năm tài chính (12 kỳ), khóa theo thứ tự, mở lại ngược thứ tự kèm lý do; và kiểm "kỳ còn mở" cho
 * {@link GeneralLedger}. Mở năm, khóa và mở lại xếp hàng ở khóa advisory {@link AccountingLocks#FISCAL_PERIODS} của tenant.
 */
@Service
public class FiscalPeriodService {

    static final String TOPIC = "acc.fiscal_period";

    static final int MIN_YEAR = 2000;
    static final int MAX_YEAR = 2999;
    static final int MIN_REASON_LENGTH = 10;
    static final int MAX_REASON_LENGTH = 500;

    private final FiscalPeriodRepository periods;
    private final List<PeriodCloseCheck> closeChecks;
    private final AccountingLocks locks;
    private final PlatformApi platform;
    private final Clock clock;

    FiscalPeriodService(
            FiscalPeriodRepository periods,
            List<PeriodCloseCheck> closeChecks,
            AccountingLocks locks,
            PlatformApi platform,
            Clock clock) {
        this.periods = periods;
        this.closeChecks = closeChecks;
        this.locks = locks;
        this.platform = platform;
        this.clock = clock;
    }

    @PreAuthorize("hasAuthority('accounting.period:read')")
    @Transactional(readOnly = true)
    public List<FiscalPeriod> list(int year) {
        return periods.findByFiscalYearOrderByPeriodNo(year);
    }

    @PreAuthorize("hasAuthority('accounting.period:read')")
    @Transactional(readOnly = true)
    public FiscalPeriod get(UUID id) {
        return periods.findById(id).orElseThrow(() -> notFound(id));
    }

    /**
     * Mở năm tài chính {@code year}: tạo 12 kỳ đang mở. Năm đầu tiên tùy ý; sau đó năm mới phải liền kề các năm đã có (lớn nhất
     * + 1 hoặc nhỏ nhất − 1), để không có khoảng trống giữa các kỳ.
     *
     * @throws BusinessException {@code VALIDATION} khi năm ngoài {@value #MIN_YEAR}–{@value #MAX_YEAR};
     *     {@code FISCAL_YEAR_INVALID} khi năm đã có, không liền kề, hoặc nằm trước kỳ đã khóa
     */
    @PreAuthorize("hasAuthority('accounting.period:create')")
    @Transactional
    public List<FiscalPeriod> openYear(int year) {
        if (year < MIN_YEAR || year > MAX_YEAR) {
            throw new BusinessException(
                    CommonErrorCode.VALIDATION,
                    "Năm tài chính không hợp lệ.",
                    List.of(new FieldViolation(
                            "year", "Năm tài chính phải từ " + MIN_YEAR + " đến " + MAX_YEAR + ".")));
        }
        locks.exclusive(AccountingLocks.FISCAL_PERIODS);
        if (periods.existsByFiscalYear(year)) {
            throw new BusinessException(
                    AccountingErrorCode.FISCAL_YEAR_INVALID, "Năm tài chính " + year + " đã được mở.");
        }
        Optional<Integer> min = periods.minYear();
        Optional<Integer> max = periods.maxYear();
        if (min.isPresent() && max.isPresent() && year != max.get() + 1 && year != min.get() - 1) {
            throw new BusinessException(
                    AccountingErrorCode.FISCAL_YEAR_INVALID,
                    "Năm tài chính mới phải liền kề các năm đã mở (" + min.get() + "–" + max.get() + "): chỉ mở được "
                            + (min.get() - 1) + " hoặc " + (max.get() + 1) + ".");
        }
        // Năm mở thêm phía trước nằm trước mọi kỳ đã có: nếu đã có kỳ khóa thì ghi sổ vào năm đó làm đổi số dư đầu của
        // kỳ
        // đã khóa và phá thứ tự "kỳ trước khóa rồi kỳ sau mới khóa" (ADR 0032).
        if (min.isPresent() && year == min.get() - 1 && periods.existsByStatus(FiscalPeriodStatus.CLOSED)) {
            throw new BusinessException(
                    AccountingErrorCode.FISCAL_YEAR_INVALID,
                    "Không mở được năm " + year + " trước các kỳ đã khóa: mở lại các kỳ đã khóa trước.");
        }
        List<FiscalPeriod> created = new ArrayList<>();
        for (int month = 1; month <= 12; month++) {
            created.add(new FiscalPeriod(year, month));
        }
        List<FiscalPeriod> saved = periods.saveAllAndFlush(created);
        saved.forEach(period -> platform.notifyChange(TOPIC, period.requireId()));
        return saved;
    }

    /**
     * Khóa kỳ: kỳ ngay trước (nếu có) phải đã khóa, và không còn việc dở trong kỳ ({@link PeriodCloseCheck}).
     *
     * @throws BusinessException {@code PERIOD_ORDER}, {@code PERIOD_HAS_PENDING}, hoặc 409 khi {@code expectedVersion} lệch
     */
    @PreAuthorize("hasAuthority('accounting.period:approve')")
    @Transactional
    public FiscalPeriod close(UUID id, long expectedVersion) {
        locks.exclusive(AccountingLocks.FISCAL_PERIODS);
        FiscalPeriod period = periods.findForUpdate(id).orElseThrow(() -> notFound(id));
        ETags.requireVersion(period, expectedVersion);
        if (period.getStatus() == FiscalPeriodStatus.CLOSED) {
            throw new BusinessException(AccountingErrorCode.PERIOD_ORDER, "Kỳ " + period.label() + " đã khóa.");
        }
        Optional<FiscalPeriod> previous = periods.findFirstByStartDateBeforeOrderByStartDateDesc(period.getStartDate());
        if (previous.isPresent() && previous.get().getStatus() != FiscalPeriodStatus.CLOSED) {
            throw new BusinessException(
                    AccountingErrorCode.PERIOD_ORDER,
                    "Phải khóa kỳ " + previous.get().label() + " trước khi khóa kỳ " + period.label() + ".");
        }
        List<String> pending = new ArrayList<>();
        for (PeriodCloseCheck check : closeChecks) {
            check.pendingWork(period.getStartDate(), period.getEndDate()).ifPresent(pending::add);
        }
        if (!pending.isEmpty()) {
            throw new BusinessException(
                    AccountingErrorCode.PERIOD_HAS_PENDING,
                    "Chưa khóa được kỳ " + period.label() + ": " + String.join("; ", pending) + ".");
        }
        period.close(CurrentUser.require().userId(), Instant.now(clock));
        FiscalPeriod saved = periods.saveAndFlush(period);
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    /**
     * Mở lại kỳ đã khóa (mục 10.4: bắt buộc ghi lý do): kỳ ngay sau (nếu có) phải đang mở.
     *
     * @throws BusinessException {@code VALIDATION} khi lý do dưới {@value #MIN_REASON_LENGTH} hoặc quá
     *     {@value #MAX_REASON_LENGTH} ký tự; {@code PERIOD_ORDER}; 409 khi {@code expectedVersion} lệch
     */
    @PreAuthorize("hasAuthority('accounting.period:reopen')")
    @Transactional
    public FiscalPeriod reopen(UUID id, long expectedVersion, String reason) {
        String trimmed = reason.strip();
        if (trimmed.length() < MIN_REASON_LENGTH || trimmed.length() > MAX_REASON_LENGTH) {
            throw new BusinessException(
                    CommonErrorCode.VALIDATION,
                    "Lý do mở lại kỳ không hợp lệ.",
                    List.of(new FieldViolation(
                            "reason",
                            "Lý do mở lại kỳ dài từ " + MIN_REASON_LENGTH + " đến " + MAX_REASON_LENGTH + " ký tự.")));
        }
        locks.exclusive(AccountingLocks.FISCAL_PERIODS);
        FiscalPeriod period = periods.findForUpdate(id).orElseThrow(() -> notFound(id));
        ETags.requireVersion(period, expectedVersion);
        if (period.getStatus() == FiscalPeriodStatus.OPEN) {
            throw new BusinessException(AccountingErrorCode.PERIOD_ORDER, "Kỳ " + period.label() + " đang mở.");
        }
        Optional<FiscalPeriod> next = periods.findFirstByStartDateAfterOrderByStartDateAsc(period.getStartDate());
        if (next.isPresent() && next.get().getStatus() == FiscalPeriodStatus.CLOSED) {
            throw new BusinessException(
                    AccountingErrorCode.PERIOD_ORDER,
                    "Phải mở lại kỳ " + next.get().label() + " trước khi mở lại kỳ " + period.label() + ".");
        }
        period.reopen(trimmed);
        FiscalPeriod saved = periods.saveAndFlush(period);
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    /**
     * Kỳ đang mở chứa {@code date}, giữ khóa chia sẻ tới hết transaction của người gọi. Không kiểm quyền: người gọi (ghi sổ) đã
     * kiểm quyền của chính nó.
     *
     * @throws BusinessException {@code PERIOD_NOT_OPEN} khi chưa mở năm tài chính chứa ngày đó hoặc kỳ đã khóa
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public FiscalPeriod requireOpen(LocalDate date) {
        OpenPeriod open = openPeriod(date);
        FiscalPeriod period = open.period();
        if (period == null) {
            throw new BusinessException(AccountingErrorCode.PERIOD_NOT_OPEN, String.valueOf(open.problem()));
        }
        return period;
    }

    /**
     * Như {@link #requireOpen} nhưng trả lý do thay vì ném lỗi nghiệp vụ: ngoại lệ ném qua proxy transaction đánh dấu cả
     * transaction của người gọi phải rollback, còn bộ hạch toán cần ghi lỗi vào hàng đợi rồi commit (ADR 0033).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public OpenPeriod openPeriod(LocalDate date) {
        Optional<FiscalPeriod> found = periods.findForShareContaining(date);
        if (found.isEmpty()) {
            return new OpenPeriod(
                    null, "Chưa mở năm tài chính " + date.getYear() + " nên không ghi sổ được vào ngày " + date + ".");
        }
        FiscalPeriod period = found.get();
        if (period.getStatus() != FiscalPeriodStatus.OPEN) {
            return new OpenPeriod(
                    null, "Kỳ " + period.label() + " đã khóa nên không ghi sổ được vào ngày " + date + ".");
        }
        return new OpenPeriod(period, null);
    }

    /** Kỳ mở chứa một ngày, hoặc lý do không có ({@link #openPeriod}); đúng một trong hai khác {@code null}. */
    public record OpenPeriod(
            @Nullable FiscalPeriod period, @Nullable String problem) {}

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy kỳ kế toán " + id);
    }
}
