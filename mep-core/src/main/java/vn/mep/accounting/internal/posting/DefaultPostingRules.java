package vn.mep.accounting.internal.posting;

import java.time.LocalDate;
import java.util.List;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.accounting.internal.gl.PartnerType;
import vn.mep.platform.kernel.TenantInitializer;

/**
 * Quy tắc hạch toán mặc định theo TT99 cho tenant mới (ADR 0033, mục 3; ADR 0035): nạp khi khởi tạo tenant
 * ({@link TenantInitializer}, chạy lại không hại: mã sự kiện đã có quy tắc thì bỏ qua). Mỗi loại sự kiện mang bút toán thêm quy
 * tắc của nó vào {@link #DEFAULTS}; tenant đã khởi tạo từ trước khi loại sự kiện đó có thì kế toán thêm quy tắc qua
 * {@code /api/posting-rules} (bước khởi tạo không chạy lại cho tenant đã khởi tạo).
 * <p>
 * Ngày hiệu lực {@link #EFFECTIVE_FROM} đủ xa về trước để phủ mọi chứng từ; đổi tài khoản từ một ngày là thêm quy tắc mới có ngày
 * đó, không sửa quy tắc mặc định.
 */
@Component
class DefaultPostingRules implements TenantInitializer {

    /** Hiệu lực từ đầu thời gian nghiệp vụ: không chứng từ nào có ngày trước đó. */
    static final LocalDate EFFECTIVE_FROM = LocalDate.of(2000, 1, 1);

    /** FIN-RCV: Nợ tài khoản quỹ / Có 131 theo khách hàng, đóng từng phiếu kế toán nêu ở dòng; phần chưa phân bổ là tiền ứng trước. */
    static final DefaultRule FIN_RCV = new DefaultRule(
            "FIN-RCV",
            "Thu tiền khách hàng: Nợ tài khoản quỹ / Có 131 theo khách hàng, đóng công nợ của chứng từ được chỉ đích danh; "
                    + "phần chưa phân bổ nằm lại làm khoản ứng trước bên Có 131 (mục 6)",
            List.of(
                    new PostingRuleLineSpec(
                            PostingSide.DEBIT, null, "cashAccountCode", "amount", null, null, null, null),
                    new PostingRuleLineSpec(
                            PostingSide.CREDIT,
                            "131",
                            null,
                            "line.amount",
                            "journalVoucherLines",
                            PartnerType.CUSTOMER,
                            "customerId",
                            null,
                            "JOURNAL_VOUCHER",
                            "line.settleDocId"),
                    new PostingRuleLineSpec(
                            PostingSide.CREDIT,
                            "131",
                            null,
                            "unallocatedAmount",
                            null,
                            PartnerType.CUSTOMER,
                            "customerId",
                            null)));

    /** FIN-PAY: Nợ 331 theo nhà cung cấp, đóng từng phiếu kế toán nêu ở dòng (phần chưa phân bổ là tiền ứng trước) / Có tài khoản quỹ. */
    static final DefaultRule FIN_PAY = new DefaultRule(
            "FIN-PAY",
            "Chi tiền nhà cung cấp: Nợ 331 theo nhà cung cấp, đóng công nợ của chứng từ được chỉ đích danh; phần chưa phân bổ "
                    + "nằm lại làm khoản ứng trước bên Nợ 331 / Có tài khoản quỹ (mục 6)",
            List.of(
                    new PostingRuleLineSpec(
                            PostingSide.DEBIT,
                            "331",
                            null,
                            "line.amount",
                            "journalVoucherLines",
                            PartnerType.SUPPLIER,
                            "supplierId",
                            null,
                            "JOURNAL_VOUCHER",
                            "line.settleDocId"),
                    new PostingRuleLineSpec(
                            PostingSide.DEBIT,
                            "331",
                            null,
                            "unallocatedAmount",
                            null,
                            PartnerType.SUPPLIER,
                            "supplierId",
                            null),
                    new PostingRuleLineSpec(
                            PostingSide.CREDIT, null, "cashAccountCode", "amount", null, null, null, null)));

    private static final List<DefaultRule> DEFAULTS = List.of(FIN_RCV, FIN_PAY);

    /** Một quy tắc mặc định: mã sự kiện, diễn giải và các dòng. */
    record DefaultRule(String eventCode, String description, List<PostingRuleLineSpec> lines) {}

    private final PostingRuleRepository rules;

    DefaultPostingRules(PostingRuleRepository rules) {
        this.rules = rules;
    }

    @Override
    public String name() {
        return "accounting-posting-rules";
    }

    @Override
    @Transactional
    public void initializeCurrentTenant() {
        for (DefaultRule rule : DEFAULTS) {
            if (!rules.existsByEventCode(rule.eventCode())) {
                rules.saveAndFlush(new PostingRule(rule.eventCode(), EFFECTIVE_FROM, rule.description(), rule.lines()));
            }
        }
    }
}
