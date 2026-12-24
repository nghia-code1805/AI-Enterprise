package vn.mep.hr.internal.personnel;

/** Quan hệ của người phụ thuộc với nhân viên. */
public enum DependentRelationship {
    /** Con. */
    CHILD,
    /** Vợ hoặc chồng. */
    SPOUSE,
    /** Cha, mẹ (kể cả của vợ hoặc chồng). */
    PARENT,
    /** Người khác mà nhân viên trực tiếp nuôi dưỡng. */
    OTHER
}
