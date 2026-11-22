package vn.mep.testsupport.schemalint;

/** Các luật quy ước bảng mà {@link SchemaLinter} kiểm bằng catalog PostgreSQL (xem {@code docs/db/quy-uoc.md}). */
public enum LintRule {

    /** Bảng không có khóa chính đúng một cột tên {@code id} kiểu {@code uuid}. */
    PRIMARY_KEY_NOT_ID_UUID,

    /** Bảng không có comment hoặc comment rỗng. */
    TABLE_COMMENT_MISSING,

    /** Bảng không có cột {@code tenant_id} nhưng comment không bắt đầu bằng {@code global:}. */
    GLOBAL_TABLE_WITHOUT_MARKER,

    /** Cột {@code tenant_id} không phải {@code uuid not null}. */
    TENANT_ID_NOT_UUID_NOT_NULL,

    /** Bảng có {@code tenant_id} nhưng chưa bật Row-Level Security. */
    RLS_NOT_ENABLED,

    /** Bảng có {@code tenant_id} nhưng chưa {@code force row level security} (chủ bảng vẫn thấy mọi dòng). */
    RLS_NOT_FORCED,

    /** Bảng có {@code tenant_id} nhưng không có policy áp cho mọi lệnh theo biến phiên {@code app.tenant_id}. */
    TENANT_POLICY_MISSING,

    /** Cột {@code real}, {@code double precision} hoặc {@code money}: tiền và số lượng dùng {@code numeric}. */
    FLOATING_POINT_OR_MONEY_COLUMN,

    /** Cột {@code numeric} không khai báo độ chính xác. */
    NUMERIC_WITHOUT_PRECISION,

    /** Cột {@code timestamp without time zone}: thời điểm dùng {@code timestamptz}. */
    TIMESTAMP_WITHOUT_TIME_ZONE,

    /** Khóa ngoại trỏ sang bảng ở schema khác: module khác chỉ tham chiếu bằng id, không khóa ngoại. */
    CROSS_SCHEMA_FOREIGN_KEY,

    /** Khóa ngoại không có index nào bắt đầu bằng đúng các cột của nó. */
    FOREIGN_KEY_WITHOUT_INDEX,

    /** Kiểu {@code enum} của PostgreSQL: trạng thái dùng {@code text} kèm {@code check}. */
    ENUM_TYPE
}
