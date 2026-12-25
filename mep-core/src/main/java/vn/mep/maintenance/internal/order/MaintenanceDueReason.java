package vn.mep.maintenance.internal.order;

/** Vì sao phiếu định kỳ được lập: tới ngày, đủ giờ máy, hay người dùng lập sớm. */
public enum MaintenanceDueReason {
    DATE,
    HOURS,
    EARLY
}
