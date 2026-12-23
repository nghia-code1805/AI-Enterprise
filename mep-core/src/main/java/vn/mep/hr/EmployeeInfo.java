package vn.mep.hr;

import java.util.UUID;

/**
 * Nhân viên như module khác cần biết (ADR 0054).
 *
 * @param id        id nhân viên
 * @param code      mã nhân viên
 * @param fullName  họ tên
 * @param orgUnitId đơn vị nhân viên thuộc về
 * @param active    đang làm việc ({@code ACTIVE})
 */
public record EmployeeInfo(UUID id, String code, String fullName, UUID orgUnitId, boolean active) {}
