package vn.mep.platform.kernel;

import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Nơi một quyền của người dùng có hiệu lực (ADR 0074).
 *
 * @param units các đơn vị, đã gồm mọi cấp dưới; {@code null} là cả doanh nghiệp, rỗng là không ở đâu
 */
public record DataScope(@Nullable Set<UUID> units) {

    /** Cả doanh nghiệp. */
    public static final DataScope ALL = new DataScope(null);

    public DataScope {
        units = units == null ? null : Set.copyOf(units);
    }

    public boolean isAll() {
        return units == null;
    }

    public boolean contains(UUID orgUnitId) {
        return units == null || units.contains(orgUnitId);
    }
}
