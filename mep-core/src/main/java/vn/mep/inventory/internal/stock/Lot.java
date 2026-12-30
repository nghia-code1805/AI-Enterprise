package vn.mep.inventory.internal.stock;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.masterdata.ItemTracking;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Lô hoặc serial của mặt hàng (ADR 0046): tạo khi lưu dòng phiếu nhập mang số lô mới; số lô không phân biệt hoa thường trong
 * một mặt hàng và không đổi; không xóa. Hạn dùng và ngày sản xuất chỉ sửa được khi lô chưa vào kho ({@link Lots#correctDates}). Serial là lô có tồn 0 hoặc 1.
 */
@Entity
@Table(schema = "inv", name = "lot")
@AuditTrail
public class Lot extends TenantEntity {

    @Column(name = "item_id", nullable = false, updatable = false)
    private UUID itemId;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, updatable = false)
    private ItemTracking kind;

    @Column(name = "lot_no", nullable = false, updatable = false, length = 100)
    private String lotNo;

    @Column(name = "expiry_date")
    private @Nullable LocalDate expiryDate;

    @Column(name = "manufactured_on")
    private @Nullable LocalDate manufacturedOn;

    protected Lot() {
        this.itemId = new UUID(0, 0);
        this.kind = ItemTracking.LOT;
        this.lotNo = "";
    }

    Lot(
            UUID itemId,
            ItemTracking kind,
            String lotNo,
            @Nullable LocalDate expiryDate,
            @Nullable LocalDate manufacturedOn) {
        if (kind == ItemTracking.NONE) {
            throw new IllegalArgumentException("Mặt hàng không theo dõi lô.");
        }
        this.itemId = Objects.requireNonNull(itemId, "itemId");
        this.kind = kind;
        this.lotNo = Objects.requireNonNull(lotNo, "lotNo");
        this.expiryDate = expiryDate;
        this.manufacturedOn = manufacturedOn;
    }

    public UUID getItemId() {
        return itemId;
    }

    public ItemTracking getKind() {
        return kind;
    }

    public String getLotNo() {
        return lotNo;
    }

    public @Nullable LocalDate getExpiryDate() {
        return expiryDate;
    }

    public @Nullable LocalDate getManufacturedOn() {
        return manufacturedOn;
    }

    void changeDates(@Nullable LocalDate expiryDate, @Nullable LocalDate manufacturedOn) {
        this.expiryDate = expiryDate;
        this.manufacturedOn = manufacturedOn;
    }

    public boolean isSerial() {
        return kind == ItemTracking.SERIAL;
    }
}
