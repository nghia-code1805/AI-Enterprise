package vn.mep.masterdata.internal.partner;

/** Trạng thái của {@link PartnerIdentityChange}; ba trạng thái sau {@code PENDING} là cuối. */
public enum IdentityChangeStatus {
    PENDING,
    APPROVED,
    REJECTED,
    CANCELLED
}
