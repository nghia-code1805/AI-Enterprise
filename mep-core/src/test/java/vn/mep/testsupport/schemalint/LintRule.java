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

    /**
     * Bảng có {@code tenant_id} nhưng không có policy chuẩn: permissive, áp cho mọi lệnh và mọi role (PUBLIC), cả
     * {@code using} lẫn {@code with check} (nếu có) đúng bằng {@code tenant_id = nullif(current_setting('app.tenant_id',
     * true), '')::uuid} (ADR 0004).
     */
    TENANT_POLICY_MISSING,

    /**
     * Bảng có {@code tenant_id} và có policy permissive không đạt chuẩn trên (lệnh hẹp hơn, role hẹp hơn, biểu thức
     * khác, {@code with check} lỏng…). Policy permissive được OR với nhau nên một policy lỏng làm hở cách ly tenant dù
     * đã có policy chuẩn. Policy restrictive không bị luật này báo.
     */
    TENANT_POLICY_WEAKENED,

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
