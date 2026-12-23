package vn.mep.manufacturing.internal;

/** Trạng thái một phiên bản BOM hoặc quy trình công đoạn: nháp sửa được, đang dùng đã khóa nội dung, đã ngừng dùng là cuối đường. */
public enum VersionStatus {
    DRAFT,
    ACTIVE,
    INACTIVE
}
