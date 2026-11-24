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

    /**
     * Khóa ngoại giữa hai bảng cùng có {@code tenant_id} và cùng schema mà không ghép cặp {@code tenant_id} của bảng
     * nguồn với {@code tenant_id} của bảng đích. Kiểm tra toàn vẹn tham chiếu của PostgreSQL bỏ qua RLS nên khóa ngoại
     * một cột để dòng của tenant này trỏ vào dòng của tenant khác (ADR 0011).
     */
    TENANT_FOREIGN_KEY_NOT_COMPOSITE,

    /** Kiểu {@code enum} của PostgreSQL: trạng thái dùng {@code text} kèm {@code check}. */
    ENUM_TYPE,

    /**
     * Hàm {@code SECURITY DEFINER} không đặt đúng {@code set search_path = pg_catalog, pg_temp}. Hàm chạy với quyền của chủ
     * hàm ({@code mep_cross_tenant} bỏ qua RLS) nên nếu {@code search_path} theo phiên của người gọi thì người gọi dựng một
     * schema, kiểu hay toán tử trùng tên để chạy mã của mình với quyền đó (ADR 0016).
     */
    SECURITY_DEFINER_WITHOUT_SEARCH_PATH,

    /**
     * Hàm {@code SECURITY DEFINER} mà PUBLIC còn quyền {@code EXECUTE}: {@code proacl} null (PostgreSQL mặc định cho PUBLIC
     * chạy hàm mới) hoặc có mục cấp cho PUBLIC. Mọi role, kể cả {@code mep_readonly}, gọi được hàm đọc chéo tenant (ADR 0016).
     */
    SECURITY_DEFINER_EXECUTABLE_BY_PUBLIC,

    /**
     * Hàm {@code SECURITY DEFINER} có chủ khác {@code mep_cross_tenant}. Chủ hàm quyết định quyền khi chạy: chủ là
     * {@code mep_owner} thì hàm vẫn chịu RLS (thấy 0 dòng của tenant khác), chủ là role khác thì quyền rộng hơn dự định
     * (ADR 0016).
     */
    SECURITY_DEFINER_WRONG_OWNER
}
