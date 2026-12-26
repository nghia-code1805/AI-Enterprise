package vn.mep.hr;

/**
 * Công nhân vừa nhận diện bằng thẻ và PIN ở trạm xưởng (ADR 0066).
 *
 * @param pinChangeRequired còn dùng PIN được cấp, phải đổi trước khi ghi việc
 */
public record WorkerIdentity(EmployeeInfo employee, boolean pinChangeRequired) {}
