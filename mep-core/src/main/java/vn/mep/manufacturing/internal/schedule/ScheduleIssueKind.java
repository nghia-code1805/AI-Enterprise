package vn.mep.manufacturing.internal.schedule;

/** Loại vấn đề của một lần xếp lịch. */
public enum ScheduleIssueKind {
    /** Trung tâm chưa khai năng lực hoặc đã ngừng dùng: công đoạn ở đó không xếp được. */
    NO_CAPACITY,
    /** Ca của trung tâm đã ngừng hoặc thiếu giờ bắt đầu nghỉ. */
    SHIFT_INVALID,
    /** Nhiều thiết bị hơn số chỗ làm đã khai. */
    EXTRA_MACHINES,
    /** Phiếu bảo trì mở chưa có ngày, chưa có giờ hoặc đã quá ngày: không trừ vào giờ máy. */
    MAINTENANCE_NOT_PLANNED,
    /** Máy đang dừng, không rõ khi nào chạy lại. */
    MACHINE_DOWN,
    /** Lệnh không có quy trình. */
    NO_ROUTING,
    /** Công đoạn không có giờ chuẩn: coi là tức thì. */
    NO_STANDARD_TIME,
    /** Không xong trước ngày cuối. */
    BEYOND_HORIZON,
    /** Giờ ghim bị dời vì máy bận hoặc ngoài giờ làm. */
    PIN_MOVED,
    /** Công đoạn ghim bắt đầu khi công đoạn trước chưa xong. */
    PIN_BEFORE_PREVIOUS,
    /** Công đoạn ghim bắt đầu trước ngày bắt đầu của lệnh. */
    PIN_BEFORE_START,
    /** Hỏng nhiều nên lệnh sẽ thiếu số. */
    SHORTAGE
}
