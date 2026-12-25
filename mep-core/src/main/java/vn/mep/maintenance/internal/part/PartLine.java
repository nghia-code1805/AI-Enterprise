package vn.mep.maintenance.internal.part;

import jakarta.persistence.Column;
import jakarta.persistence.MappedSuperclass;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Dòng phụ tùng của kế hoạch hoặc của phiếu: mỗi mặt hàng một dòng. Dòng bị bỏ khỏi danh sách ở lại với số lượng 0, vì dòng đã xuất kho
 * còn trỏ tới nó; thêm lại mặt hàng thì dùng lại dòng cũ.
 */
@MappedSuperclass
public abstract class PartLine extends TenantEntity {

    @Column(name = "line_no", nullable = false)
    private int lineNo;

    @Column(name = "item_id", nullable = false, updatable = false)
    private UUID itemId;

    @Column(name = "quantity", nullable = false, precision = 19, scale = 4)
    private BigDecimal quantity;

    @Column(name = "expense_account", length = 20)
    private @Nullable String expenseAccount;

    /** Dành cho JPA. */
    protected PartLine() {
        this(new PartInput(new UUID(0, 0), BigDecimal.ZERO, null));
    }

    protected PartLine(PartInput input) {
        this.lineNo = 1;
        this.itemId = input.itemId();
        this.quantity = input.quantity();
        this.expenseAccount = input.expenseAccount();
    }

    /** Mọi dòng phải lưu khi danh sách thành {@code wanted}, kể cả dòng bị bỏ (số lượng 0). */
    public static <P extends PartLine> List<P> merge(
            List<P> current, List<PartInput> wanted, Function<PartInput, P> create) {
        Map<UUID, P> byItem = new HashMap<>();
        current.forEach(line -> byItem.put(line.getItemId(), line));
        List<P> merged = new ArrayList<>();
        for (PartInput input : wanted) {
            P line = byItem.remove(input.itemId());
            if (line == null) {
                line = create.apply(input);
            }
            line.set(merged.size() + 1, input.quantity(), input.expenseAccount());
            merged.add(line);
        }
        for (P dropped : byItem.values()) {
            dropped.set(dropped.getLineNo(), BigDecimal.ZERO, dropped.getExpenseAccount());
            merged.add(dropped);
        }
        return merged;
    }

    final void set(int number, BigDecimal newQuantity, @Nullable String account) {
        this.lineNo = number;
        this.quantity = newQuantity;
        this.expenseAccount = account;
    }

    public int getLineNo() {
        return lineNo;
    }

    public UUID getItemId() {
        return itemId;
    }

    public BigDecimal getQuantity() {
        return quantity;
    }

    public @Nullable String getExpenseAccount() {
        return expenseAccount;
    }

    public PartInput toInput() {
        return new PartInput(itemId, quantity, expenseAccount);
    }
}
