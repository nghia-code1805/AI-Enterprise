package vn.mep.accounting.internal.posting;

import java.time.LocalDate;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.masterdata.AccountingGroup;

/**
 * Số hiệu tài khoản mà quy tắc hạch toán của tenant đang dùng cho kho, chi phí sản xuất và giá vốn. Chứng từ giá thành do kế toán tự ghi
 * sổ, không qua quy tắc, nhưng phải ghi đúng những tài khoản mà các sự kiện MFG-RCV, MFG-ISS, SAL-DLV đã ghi (tenant có thể đã đổi sang tài
 * khoản chi tiết). Tenant không có quy tắc hiệu lực hoặc quy tắc lấy số hiệu từ sự kiện thì dùng số hiệu của {@link DefaultPostingRules}.
 */
@Component
public class PostingAccounts {

    private final PostingRuleRepository rules;

    PostingAccounts(PostingRuleRepository rules) {
        this.rules = rules;
    }

    /** Hàng trong kho thường của một nhóm hạch toán. */
    @Transactional(propagation = Propagation.MANDATORY)
    public String stock(AccountingGroup group, LocalDate date) {
        return account(DefaultPostingRules.MFG_RCV, "byGroup." + InventoryPostings.fieldOf(group), date);
    }

    /** Hàng ở kho gửi bán (157). */
    @Transactional(propagation = Propagation.MANDATORY)
    public String consignment(LocalDate date) {
        return account(DefaultPostingRules.SAL_DLV, "consignmentAmount", date);
    }

    /** Giá vốn hàng bán (632). */
    @Transactional(propagation = Propagation.MANDATORY)
    public String costOfSales(LocalDate date) {
        return account(DefaultPostingRules.SAL_DLV, "totalCost", date);
    }

    /** Chi phí nguyên vật liệu trực tiếp (621). */
    @Transactional(propagation = Propagation.MANDATORY)
    public String material(LocalDate date) {
        return account(DefaultPostingRules.MFG_ISS, "total", date);
    }

    /** Chi phí dở dang của lệnh (154). */
    @Transactional(propagation = Propagation.MANDATORY)
    public String workInProgress(LocalDate date) {
        return account(DefaultPostingRules.MFG_RCV, "total", date);
    }

    private String account(DefaultPostingRules.DefaultRule fallback, String amountField, LocalDate date) {
        return rules.findApplicable(fallback.eventCode(), date, PageRequest.of(0, 1)).stream()
                .flatMap(rule -> rule.lineSpecs().stream())
                .filter(line -> line.amountField().equals(amountField) && line.accountCode() != null)
                .map(PostingRuleLineSpec::accountCode)
                .findFirst()
                .orElseGet(() -> fallback.lines().stream()
                        .filter(line -> line.amountField().equals(amountField))
                        .map(PostingRuleLineSpec::accountCode)
                        .findFirst()
                        .orElseThrow());
    }
}
