package vn.mep.masterdata.internal.org;

import java.util.EnumSet;
import java.util.Set;

/**
 * Loại đơn vị tổ chức (mục 3) và loại cha được phép của nó. Pháp nhân là gốc cây; các loại còn lại phải có cha thuộc tập
 * {@link #allowedParents()} (ADR 0028, mục 3).
 */
public enum OrgUnitType {
    LEGAL_ENTITY,
    BRANCH,
    FACTORY,
    WORKSHOP,
    DEPARTMENT,
    COST_CENTER;

    /** Có địa chỉ, điện thoại riêng để in trên sổ và chứng từ. */
    public boolean hasContact() {
        return this == LEGAL_ENTITY || this == BRANCH;
    }

    /** Loại cha được phép; rỗng với pháp nhân (không có cha). */
    public Set<OrgUnitType> allowedParents() {
        return switch (this) {
            case LEGAL_ENTITY -> EnumSet.noneOf(OrgUnitType.class);
            case BRANCH -> EnumSet.of(LEGAL_ENTITY);
            case FACTORY -> EnumSet.of(LEGAL_ENTITY, BRANCH);
            case WORKSHOP -> EnumSet.of(FACTORY);
            case DEPARTMENT, COST_CENTER -> EnumSet.of(LEGAL_ENTITY, BRANCH, FACTORY, WORKSHOP, DEPARTMENT);
        };
    }
}
