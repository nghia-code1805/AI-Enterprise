package vn.mep.sales.internal.pricelist;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Bảng giá bán, ánh xạ {@code sal.price_list}: mã (không đổi sau khi tạo), tên, khách hàng (trống là bảng chung), hiệu lực
 * {@code [validFrom, validTo]}, trạng thái; dòng ở {@link PriceListLine}. Không phải chứng từ: sửa thẳng, chỉ ghi nhật ký thay đổi.
 */
@Entity
@Table(schema = "sal", name = "price_list")
@AuditTrail
public class PriceList extends TenantEntity {

    @Column(name = "code", nullable = false, updatable = false, length = 30)
    private String code;

    @Column(name = "name", nullable = false, length = 200)
    private String name;

    @Column(name = "customer_id")
    private @Nullable UUID customerId;

    @Column(name = "valid_from", nullable = false)
    private LocalDate validFrom;

    @Column(name = "valid_to")
    private @Nullable LocalDate validTo;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private PriceListStatus status;

    @OneToMany(mappedBy = "priceList", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<PriceListLine> lines = new ArrayList<>();

    /** Phần đầu của bảng giá khi lập hoặc sửa (mã chỉ dùng lúc lập). */
    record Header(
            String name,
            @Nullable UUID customerId,
            LocalDate validFrom,
            @Nullable LocalDate validTo) {

        Header {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(validFrom, "validFrom");
        }
    }

    protected PriceList() {
        this.code = "";
        this.name = "";
        this.validFrom = LocalDate.EPOCH;
        this.status = PriceListStatus.ACTIVE;
    }

    PriceList(String code, Header header, List<PriceListLine.Content> lines) {
        this();
        this.code = Objects.requireNonNull(code, "code");
        change(header);
        replaceLines(lines);
    }

    public String getCode() {
        return code;
    }

    public String getName() {
        return name;
    }

    public @Nullable UUID getCustomerId() {
        return customerId;
    }

    public LocalDate getValidFrom() {
        return validFrom;
    }

    public @Nullable LocalDate getValidTo() {
        return validTo;
    }

    public PriceListStatus getStatus() {
        return status;
    }

    public List<PriceListLine> sortedLines() {
        List<PriceListLine> sorted = new ArrayList<>(lines);
        sorted.sort(Comparator.comparingInt(PriceListLine::getLineNo));
        return Collections.unmodifiableList(sorted);
    }

    void change(Header header) {
        this.name = header.name();
        this.customerId = header.customerId();
        this.validFrom = header.validFrom();
        this.validTo = header.validTo();
    }

    void changeStatus(PriceListStatus status) {
        this.status = Objects.requireNonNull(status, "status");
    }

    /** Thay cả bộ dòng theo vị trí: dòng thứ i giữ số dòng i + 1, phần thừa bị xóa. */
    void replaceLines(List<PriceListLine.Content> newLines) {
        List<PriceListLine> current = new ArrayList<>(sortedLines());
        for (int i = 0; i < newLines.size(); i++) {
            if (i < current.size()) {
                current.get(i).change(newLines.get(i));
            } else {
                lines.add(new PriceListLine(this, i + 1, newLines.get(i)));
            }
        }
        for (int i = newLines.size(); i < current.size(); i++) {
            lines.remove(current.get(i));
        }
    }
}
