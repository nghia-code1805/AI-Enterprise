package vn.mep.masterdata.internal.item;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.masterdata.AccountingGroup;
import vn.mep.masterdata.ItemTracking;
import vn.mep.masterdata.VatCategory;
import vn.mep.masterdata.internal.MasterStatus;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Mặt hàng, ánh xạ {@code md.item} (ADR 0028). Mã, loại, đơn vị tính cơ sở, cách theo dõi tồn kho và có hạn dùng hay không
 * <b>không đổi</b> sau khi tạo (sai thì ngừng dùng và lập mặt hàng mới); tên, nhóm hạch toán, số ngày hạn dùng và trạng thái
 * sửa được.
 */
@Entity
@Table(schema = "md", name = "item")
@AuditTrail
public class Item extends TenantEntity {

    @Column(name = "code", nullable = false, updatable = false, length = 50)
    private String code;

    @Column(name = "name", nullable = false, length = 200)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "item_type", nullable = false, updatable = false)
    private ItemType itemType;

    @Enumerated(EnumType.STRING)
    @Column(name = "accounting_group", nullable = false)
    private AccountingGroup accountingGroup;

    @Column(name = "base_uom_id", nullable = false, updatable = false)
    private UUID baseUomId;

    @Enumerated(EnumType.STRING)
    @Column(name = "tracking", nullable = false, updatable = false)
    private ItemTracking tracking;

    @Enumerated(EnumType.STRING)
    @Column(name = "vat_category", nullable = false)
    private VatCategory vatCategory;

    @Column(name = "has_expiry", nullable = false, updatable = false)
    private boolean hasExpiry;

    @Column(name = "shelf_life_days")
    private @Nullable Integer shelfLifeDays;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private MasterStatus status;

    /** Chữ để tìm (mã, tên đã bỏ dấu), do database sinh; chỉ dùng trong điều kiện truy vấn (ADR 0072). */
    @Column(name = "search_text", insertable = false, updatable = false)
    private @Nullable String searchText;

    /** Dành cho JPA. */
    protected Item() {
        this.code = "";
        this.name = "";
        this.itemType = ItemType.MERCHANDISE;
        this.accountingGroup = AccountingGroup.MERCHANDISE;
        this.baseUomId = new UUID(0L, 0L);
        this.tracking = ItemTracking.NONE;
        this.vatCategory = VatCategory.STANDARD;
        this.status = MasterStatus.ACTIVE;
    }

    public Item(
            String code,
            String name,
            ItemType itemType,
            AccountingGroup accountingGroup,
            UUID baseUomId,
            ItemTracking tracking,
            boolean hasExpiry,
            @Nullable Integer shelfLifeDays,
            VatCategory vatCategory) {
        this.code = Objects.requireNonNull(code, "code");
        this.name = Objects.requireNonNull(name, "name");
        this.itemType = Objects.requireNonNull(itemType, "itemType");
        this.accountingGroup = Objects.requireNonNull(accountingGroup, "accountingGroup");
        this.baseUomId = Objects.requireNonNull(baseUomId, "baseUomId");
        this.tracking = Objects.requireNonNull(tracking, "tracking");
        this.hasExpiry = hasExpiry;
        this.shelfLifeDays = shelfLifeDays;
        this.vatCategory = Objects.requireNonNull(vatCategory, "vatCategory");
        this.status = MasterStatus.ACTIVE;
    }

    public String getCode() {
        return code;
    }

    public String getName() {
        return name;
    }

    public ItemType getItemType() {
        return itemType;
    }

    public AccountingGroup getAccountingGroup() {
        return accountingGroup;
    }

    public UUID getBaseUomId() {
        return baseUomId;
    }

    public ItemTracking getTracking() {
        return tracking;
    }

    public boolean isHasExpiry() {
        return hasExpiry;
    }

    public @Nullable Integer getShelfLifeDays() {
        return shelfLifeDays;
    }

    public VatCategory getVatCategory() {
        return vatCategory;
    }

    public MasterStatus getStatus() {
        return status;
    }

    public void update(
            String newName,
            AccountingGroup newGroup,
            @Nullable Integer newShelfLifeDays,
            MasterStatus newStatus,
            VatCategory newVatCategory) {
        this.name = Objects.requireNonNull(newName, "newName");
        this.vatCategory = Objects.requireNonNull(newVatCategory, "newVatCategory");
        this.accountingGroup = Objects.requireNonNull(newGroup, "newGroup");
        this.shelfLifeDays = newShelfLifeDays;
        this.status = Objects.requireNonNull(newStatus, "newStatus");
    }
}
