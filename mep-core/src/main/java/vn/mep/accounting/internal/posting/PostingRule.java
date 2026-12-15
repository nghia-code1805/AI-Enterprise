package vn.mep.accounting.internal.posting;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Quy tắc hạch toán, ánh xạ {@code acc.posting_rule} (ADR 0033): ánh xạ một mã sự kiện sang các dòng Nợ/Có từ
 * {@code effectiveFrom}. Mã sự kiện và ngày hiệu lực không đổi sau khi tạo (đổi tài khoản từ một ngày là thêm quy tắc mới); diễn
 * giải và bộ dòng sửa được, áp cho lần hạch toán sau. Ngừng dùng bằng {@link #deactivate}, không xóa.
 */
@Entity
@Table(schema = "acc", name = "posting_rule")
@AuditTrail
public class PostingRule extends TenantEntity {

    @Column(name = "event_code", nullable = false, updatable = false, length = 20)
    private String eventCode;

    @Column(name = "effective_from", nullable = false, updatable = false)
    private LocalDate effectiveFrom;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private PostingRuleStatus status;

    @Column(name = "description", nullable = false, length = 500)
    private String description;

    @OneToMany(mappedBy = "postingRule", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<PostingRuleLine> lines = new ArrayList<>();

    /** Dành cho JPA. */
    protected PostingRule() {
        this.eventCode = "";
        this.effectiveFrom = LocalDate.MIN;
        this.status = PostingRuleStatus.ACTIVE;
        this.description = "";
    }

    PostingRule(String eventCode, LocalDate effectiveFrom, String description, List<PostingRuleLineSpec> lines) {
        this.eventCode = Objects.requireNonNull(eventCode, "eventCode");
        this.effectiveFrom = Objects.requireNonNull(effectiveFrom, "effectiveFrom");
        this.status = PostingRuleStatus.ACTIVE;
        this.description = Objects.requireNonNull(description, "description");
        replaceLines(lines);
    }

    /** Đổi diễn giải và thay cả bộ dòng (người gọi đã kiểm quy tắc). */
    void change(String newDescription, List<PostingRuleLineSpec> newLines) {
        this.description = Objects.requireNonNull(newDescription, "description");
        replaceLines(newLines);
    }

    void deactivate() {
        this.status = PostingRuleStatus.INACTIVE;
    }

    void reactivate() {
        this.status = PostingRuleStatus.ACTIVE;
    }

    /**
     * Dòng số {@code i} đã có thì sửa tại chỗ, thiếu thì thêm, thừa thì xóa: số dòng không bao giờ vừa xóa vừa thêm trong một lần
     * nên không đụng chỉ mục duy nhất {@code (quy tắc, số dòng)} (Hibernate ghi {@code insert} trước {@code delete}).
     */
    private void replaceLines(List<PostingRuleLineSpec> newLines) {
        List<PostingRuleLine> current = new ArrayList<>(sortedLines());
        for (int i = 0; i < newLines.size(); i++) {
            if (i < current.size()) {
                current.get(i).change(newLines.get(i));
            } else {
                lines.add(new PostingRuleLine(this, i + 1, newLines.get(i)));
            }
        }
        for (int i = newLines.size(); i < current.size(); i++) {
            lines.remove(current.get(i));
        }
    }

    /** Dòng theo số dòng tăng dần. */
    public List<PostingRuleLine> sortedLines() {
        return lines.stream()
                .sorted(Comparator.comparingInt(PostingRuleLine::getLineNo))
                .toList();
    }

    public List<PostingRuleLineSpec> lineSpecs() {
        return sortedLines().stream().map(PostingRuleLine::toSpec).toList();
    }

    public String getEventCode() {
        return eventCode;
    }

    public LocalDate getEffectiveFrom() {
        return effectiveFrom;
    }

    public PostingRuleStatus getStatus() {
        return status;
    }

    public String getDescription() {
        return description;
    }
}
