package vn.mep.manufacturing.internal.bom;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import vn.mep.manufacturing.internal.DefinitionVersion;
import vn.mep.platform.kernel.AuditTrail;

/** Phiên bản định mức vật tư của một mặt hàng, ánh xạ {@code mfg.bom}; dòng ở {@link BomLine}. */
@Entity
@Table(schema = "mfg", name = "bom")
@AuditTrail
public class Bom extends DefinitionVersion {

    @Column(name = "output_quantity", nullable = false, precision = 19, scale = 4)
    private BigDecimal outputQuantity;

    @OneToMany(mappedBy = "bom", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<BomLine> lines = new ArrayList<>();

    /** Dành cho JPA. */
    protected Bom() {
        this.outputQuantity = BigDecimal.ONE;
    }

    Bom(UUID itemId, int versionNo, LocalDate effectiveFrom, BigDecimal outputQuantity, List<BomLine.Content> lines) {
        super(itemId, versionNo, effectiveFrom);
        this.outputQuantity = Objects.requireNonNull(outputQuantity, "outputQuantity");
        replaceLines(lines);
    }

    /** Số sản phẩm (đơn vị cơ sở) mà bộ dòng làm ra. */
    public BigDecimal getOutputQuantity() {
        return outputQuantity;
    }

    public List<BomLine> sortedLines() {
        List<BomLine> sorted = new ArrayList<>(lines);
        sorted.sort(Comparator.comparingInt(BomLine::getLineNo));
        return Collections.unmodifiableList(sorted);
    }

    void change(LocalDate effectiveFrom, BigDecimal outputQuantity, List<BomLine.Content> newLines) {
        requireDraft();
        changeEffectiveFrom(effectiveFrom);
        this.outputQuantity = Objects.requireNonNull(outputQuantity, "outputQuantity");
        replaceLines(newLines);
    }

    /** Thay cả bộ dòng theo vị trí: dòng thứ i giữ số dòng i + 1, phần thừa bị xóa. */
    void replaceLines(List<BomLine.Content> newLines) {
        List<BomLine> current = new ArrayList<>(sortedLines());
        for (int i = 0; i < newLines.size(); i++) {
            if (i < current.size()) {
                current.get(i).change(newLines.get(i));
            } else {
                lines.add(new BomLine(this, i + 1, newLines.get(i)));
            }
        }
        for (int i = newLines.size(); i < current.size(); i++) {
            lines.remove(current.get(i));
        }
    }
}
