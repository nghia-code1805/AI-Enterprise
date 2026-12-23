package vn.mep.accounting.internal.posting;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.accounting.internal.AccountingErrorCode;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Quy tắc hạch toán của tenant ({@code /api/posting-rules}, ADR 0033, mục 3): thêm, sửa (thay diễn giải và cả bộ dòng), ngừng dùng,
 * dùng lại. Mã sự kiện và ngày hiệu lực không đổi sau khi tạo. Sửa áp cho lần hạch toán sau (kể cả hạch toán lại); bút toán đã ghi
 * không đổi.
 */
@Service
public class PostingRuleService {

    static final String TOPIC = "acc.posting_rule";

    /** Số dòng tối đa của một quy tắc. */
    static final int MAX_LINES = 50;

    /** Dạng loại chứng từ (như {@code DocumentEntity.documentType()}). */
    private static final Pattern SETTLE_DOC_TYPE = Pattern.compile("^[A-Z][A-Z0-9_]{0,29}$");

    private final PostingRuleRepository rules;
    private final JdbcClient jdbc;
    private final PlatformApi platform;

    PostingRuleService(PostingRuleRepository rules, JdbcClient jdbc, PlatformApi platform) {
        this.rules = rules;
        this.jdbc = jdbc;
        this.platform = platform;
    }

    /** Quy tắc kèm bộ dòng, nạp đủ trong transaction (controller không nạp lười). */
    public record PostingRuleDetail(PostingRule rule, List<PostingRuleLineSpec> lines) {}

    @PreAuthorize("hasAuthority('accounting.posting-rule:read')")
    @Transactional(readOnly = true)
    public Page<PostingRule> page(@Nullable String eventCode, Pageable pageable) {
        return eventCode == null ? rules.findAll(pageable) : rules.findByEventCode(eventCode, pageable);
    }

    @PreAuthorize("hasAuthority('accounting.posting-rule:read')")
    @Transactional(readOnly = true)
    public PostingRuleDetail get(UUID id) {
        return detail(rules.findById(id).orElseThrow(() -> notFound(id)));
    }

    @PreAuthorize("hasAuthority('accounting.posting-rule:create')")
    @Transactional
    public PostingRuleDetail create(
            String eventCode, LocalDate effectiveFrom, String description, List<PostingRuleLineSpec> lines) {
        validate(lines);
        if (rules.existsByEventCodeAndEffectiveFrom(eventCode, effectiveFrom)) {
            throw new BusinessException(
                    AccountingErrorCode.POSTING_RULE_EXISTS,
                    "Đã có quy tắc " + eventCode + " hiệu lực từ " + effectiveFrom
                            + ": sửa quy tắc đó, hoặc chọn ngày khác.");
        }
        PostingRule saved = rules.saveAndFlush(new PostingRule(eventCode, effectiveFrom, description.strip(), lines));
        platform.notifyChange(TOPIC, saved.requireId());
        return detail(saved);
    }

    @PreAuthorize("hasAuthority('accounting.posting-rule:update')")
    @Transactional
    public PostingRuleDetail update(
            UUID id, long expectedVersion, String description, List<PostingRuleLineSpec> lines) {
        PostingRule rule = rules.findForUpdate(id).orElseThrow(() -> notFound(id));
        ETags.requireVersion(rule, expectedVersion + 1);
        validate(lines);
        rule.change(description.strip(), lines);
        PostingRule saved = rules.saveAndFlush(rule);
        platform.notifyChange(TOPIC, id);
        return detail(saved);
    }

    @PreAuthorize("hasAuthority('accounting.posting-rule:update')")
    @Transactional
    public PostingRuleDetail deactivate(UUID id, long expectedVersion) {
        PostingRule rule = rules.findForUpdate(id).orElseThrow(() -> notFound(id));
        ETags.requireVersion(rule, expectedVersion + 1);
        rule.deactivate();
        platform.notifyChange(TOPIC, id);
        return detail(rules.saveAndFlush(rule));
    }

    @PreAuthorize("hasAuthority('accounting.posting-rule:update')")
    @Transactional
    public PostingRuleDetail reactivate(UUID id, long expectedVersion) {
        PostingRule rule = rules.findForUpdate(id).orElseThrow(() -> notFound(id));
        ETags.requireVersion(rule, expectedVersion + 1);
        rule.reactivate();
        platform.notifyChange(TOPIC, id);
        return detail(rules.saveAndFlush(rule));
    }

    private static PostingRuleDetail detail(PostingRule rule) {
        return new PostingRuleDetail(rule, rule.lineSpecs());
    }

    /**
     * Kiểm bộ dòng (ADR 0033, mục 3): có Nợ và Có, đúng một nguồn tài khoản, đường dẫn đúng dạng, {@code line.} chỉ khi lặp, đối
     * tượng đủ cặp, số hiệu cố định có trong danh mục hoặc là tài khoản chi tiết của tenant. Tài khoản hạch toán được hay không kiểm
     * lúc hạch toán, theo ngày chứng từ.
     */
    private void validate(List<PostingRuleLineSpec> lines) {
        List<FieldViolation> violations = new ArrayList<>();
        if (lines.size() > MAX_LINES) {
            violations.add(new FieldViolation("lines", "Tối đa " + MAX_LINES + " dòng."));
        }
        if (lines.stream().noneMatch(l -> l.side() == PostingSide.DEBIT)
                || lines.stream().noneMatch(l -> l.side() == PostingSide.CREDIT)) {
            violations.add(new FieldViolation("lines", "Quy tắc phải có ít nhất một dòng Nợ và một dòng Có."));
        }
        for (int i = 0; i < lines.size(); i++) {
            PostingRuleLineSpec line = lines.get(i);
            String prefix = "lines[" + i + "].";
            boolean loops = line.foreachField() != null;
            String code = line.accountCode();
            if ((code == null) == (line.accountField() == null)) {
                violations.add(new FieldViolation(
                        prefix + "accountCode", "Chọn đúng một trong số hiệu cố định và đường dẫn trường số hiệu."));
            } else if (code != null && !accountExists(code)) {
                violations.add(new FieldViolation(
                        prefix + "accountCode",
                        "Số hiệu " + code + " không có trong danh mục hay tài khoản chi tiết."));
            }
            path(violations, prefix + "accountField", line.accountField(), loops);
            path(violations, prefix + "amountField", line.amountField(), loops);
            String foreach = line.foreachField();
            if (foreach != null && (!FieldPaths.isValid(foreach) || FieldPaths.readsLine(foreach))) {
                violations.add(new FieldViolation(prefix + "foreachField", "Đường dẫn danh sách sai dạng."));
            }
            if ((line.partnerType() == null) != (line.partnerField() == null)) {
                violations.add(new FieldViolation(
                        prefix + "partnerField",
                        "Loại đối tượng và đường dẫn đối tượng phải cùng có hoặc cùng không."));
            }
            path(violations, prefix + "partnerField", line.partnerField(), loops);
            path(violations, prefix + "orgUnitField", line.orgUnitField(), loops);
            path(violations, prefix + "productionOrderField", line.productionOrderField(), loops);
            String settleType = line.settleDocType();
            if ((settleType == null) != (line.settleDocField() == null)) {
                violations.add(new FieldViolation(
                        prefix + "settleDocField",
                        "Loại chứng từ được đóng và đường dẫn id của nó phải cùng có hoặc cùng không."));
            } else if (settleType != null) {
                if (!SETTLE_DOC_TYPE.matcher(settleType).matches()) {
                    violations.add(new FieldViolation(
                            prefix + "settleDocType", "Loại chứng từ viết hoa, số và gạch dưới, tối đa 30 ký tự."));
                }
                String fixedAccount = line.accountCode();
                if (line.partnerType() == null) {
                    violations.add(new FieldViolation(
                            prefix + "settleDocField",
                            "Chỉ đích danh chứng từ được đóng chỉ dùng cho dòng có đối tượng."));
                } else if (fixedAccount != null && !fixedAccount.startsWith("131") && !fixedAccount.startsWith("331")) {
                    // ADR 0034: chỉ dòng 131/331 sinh khoản mở; chỉ đích danh ở tài khoản khác không có tác dụng.
                    violations.add(new FieldViolation(
                            prefix + "settleDocType",
                            "Chỉ đích danh chứng từ được đóng chỉ dùng cho dòng 131 hoặc 331."));
                }
            }
            path(violations, prefix + "settleDocField", line.settleDocField(), loops);
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    AccountingErrorCode.POSTING_RULE_INVALID, "Quy tắc hạch toán không hợp lệ.", violations);
        }
    }

    private static void path(List<FieldViolation> violations, String field, @Nullable String path, boolean loops) {
        if (path == null) {
            return;
        }
        if (!FieldPaths.isValid(path)) {
            violations.add(
                    new FieldViolation(field, "Đường dẫn trường sai dạng (tên ghép bằng dấu chấm, tối đa bốn cấp)."));
        } else if (FieldPaths.readsLine(path) && !loops) {
            violations.add(new FieldViolation(field, "Đường dẫn line. chỉ dùng khi dòng quy tắc lặp theo danh sách."));
        }
    }

    private boolean accountExists(String code) {
        return Objects.equals(
                Boolean.TRUE,
                jdbc.sql("""
                                select exists (select 1 from acc.account where lower(code) = lower(:code))
                                    or exists (select 1 from acc.system_account where code = :code)
                                """).param("code", code.strip()).query(Boolean.class).single());
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy quy tắc hạch toán " + id);
    }
}
