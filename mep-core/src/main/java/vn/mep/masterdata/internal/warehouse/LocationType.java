package vn.mep.masterdata.internal.warehouse;

import java.util.EnumSet;
import java.util.Set;

/** Loại vị trí trong kho: khu (gốc) → kệ → ô; ô có thể nằm thẳng dưới khu. Cha luôn thuộc loại "cao" hơn nên cây không khép vòng. */
public enum LocationType {
    ZONE,
    RACK,
    BIN;

    /** Loại cha được phép; rỗng với khu. */
    public Set<LocationType> allowedParents() {
        return switch (this) {
            case ZONE -> EnumSet.noneOf(LocationType.class);
            case RACK -> EnumSet.of(ZONE);
            case BIN -> EnumSet.of(ZONE, RACK);
        };
    }
}
