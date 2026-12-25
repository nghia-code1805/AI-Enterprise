package vn.mep.testsupport.schemalint;

import static vn.mep.testsupport.schemalint.LintRule.CROSS_SCHEMA_FOREIGN_KEY;
import static vn.mep.testsupport.schemalint.LintRule.DOCUMENT_LINE_WITHOUT_GUARD_TRIGGER;
import static vn.mep.testsupport.schemalint.LintRule.DOCUMENT_TABLE_WITHOUT_GUARD_TRIGGER;
import static vn.mep.testsupport.schemalint.LintRule.ENUM_TYPE;
import static vn.mep.testsupport.schemalint.LintRule.FLOATING_POINT_OR_MONEY_COLUMN;
import static vn.mep.testsupport.schemalint.LintRule.FOREIGN_KEY_WITHOUT_INDEX;
import static vn.mep.testsupport.schemalint.LintRule.GLOBAL_TABLE_WITHOUT_MARKER;
import static vn.mep.testsupport.schemalint.LintRule.MATERIALIZED_VIEW;
import static vn.mep.testsupport.schemalint.LintRule.NUMERIC_WITHOUT_PRECISION;
import static vn.mep.testsupport.schemalint.LintRule.PRIMARY_KEY_NOT_ID_UUID;
import static vn.mep.testsupport.schemalint.LintRule.RLS_NOT_ENABLED;
import static vn.mep.testsupport.schemalint.LintRule.RLS_NOT_FORCED;
import static vn.mep.testsupport.schemalint.LintRule.SECURITY_DEFINER_EXECUTABLE_BY_PUBLIC;
import static vn.mep.testsupport.schemalint.LintRule.SECURITY_DEFINER_WITHOUT_SEARCH_PATH;
import static vn.mep.testsupport.schemalint.LintRule.SECURITY_DEFINER_WRONG_OWNER;
import static vn.mep.testsupport.schemalint.LintRule.TABLE_COMMENT_MISSING;
import static vn.mep.testsupport.schemalint.LintRule.TENANT_FOREIGN_KEY_NOT_COMPOSITE;
import static vn.mep.testsupport.schemalint.LintRule.TENANT_ID_NOT_UUID_NOT_NULL;
import static vn.mep.testsupport.schemalint.LintRule.TENANT_POLICY_MISSING;
import static vn.mep.testsupport.schemalint.LintRule.TENANT_POLICY_WEAKENED;
import static vn.mep.testsupport.schemalint.LintRule.TIMESTAMP_WITHOUT_TIME_ZONE;
import static vn.mep.testsupport.schemalint.LintRule.VIEW_GRANTED_TO_APP;
import static vn.mep.testsupport.schemalint.LintRule.VIEW_OUTSIDE_BI;
import static vn.mep.testsupport.schemalint.LintRule.VIEW_WITHOUT_SECURITY_INVOKER;
import static vn.mep.testsupport.schemalint.LintRule.VIEW_WITHOUT_TENANT_ID;

import java.sql.Array;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementSetter;

/**
 * Kiểm quy ước bảng bằng catalog PostgreSQL ({@code pg_class}, {@code pg_attribute}, {@code pg_constraint},
 * {@code pg_index}, {@code pg_policy}, {@code pg_type}, {@code pg_proc}), không qua {@code information_schema} vì nó che mất phần
 * RLS và quyền. Mỗi luật ({@link LintRule}) một phương thức, mỗi phương thức một truy vấn.
 * <p>
 * "Bảng" là {@code pg_class.relkind in ('r', 'p')} nằm trong các schema được kiểm và không có trong danh sách miễn.
 * Partition con ({@code relispartition}) chỉ bị bốn luật RLS xét ({@link #RLS_SCOPE}): PostgreSQL không áp policy của
 * bảng cha khi truy cập thẳng partition con mà default privileges vẫn cấp DML cho {@code mep_app} trên đó, nên mỗi
 * partition con phải tự đủ bộ RLS. Các luật còn lại (comment, khóa chính, kiểu cột, khóa ngoại…) chỉ xét bảng không
 * phải partition con ({@link #TABLE_SCOPE}). Kết quả xếp theo thứ tự khai báo của luật, trong mỗi luật theo tên đối tượng.
 * Chỉ thấy được những gì kết nối của {@code jdbc} nhìn thấy, nên fixture chưa commit phải lint trên đúng kết nối đó.
 */
public final class SchemaLinter {

    /** Tên đầy đủ của bảng, cũng là khóa của danh sách bảng miễn. */
    private static final String TABLE_NAME = "n.nspname || '.' || c.relname";

    private static final String FROM_TABLES = " from pg_class c join pg_namespace n on n.oid = c.relnamespace";

    private static final String FROM_COLUMNS =
            FROM_TABLES + " join pg_attribute a on a.attrelid = c.oid and a.attnum > 0 and not a.attisdropped";

    /** Hai tham số: mảng schema được kiểm, mảng bảng được miễn (khóa {@code schema.bảng}). */
    private static final String IN_SCOPE_FILTER =
            " c.relkind in ('r', 'p') and n.nspname = any(?) and (" + TABLE_NAME + ") <> all(?)";

    /** Phạm vi của các luật thường: bảng và bảng cha phân vùng, không gồm partition con. */
    private static final String TABLE_SCOPE = " where" + IN_SCOPE_FILTER + " and not c.relispartition";

    /** Phạm vi của bốn luật RLS: như {@link #TABLE_SCOPE} nhưng gồm cả partition con. */
    private static final String RLS_SCOPE = " where" + IN_SCOPE_FILTER;

    /** Role làm chủ hàm {@code SECURITY DEFINER} đa tenant (ADR 0016); duy nhất có {@code BYPASSRLS} ngoài superuser. */
    private static final String CROSS_TENANT_ROLE = "mep_cross_tenant";

    /** Tên đầy đủ của hàm (không kèm kiểu tham số, nằm ở phần chi tiết vì hàm có thể nạp chồng). */
    private static final String FUNCTION_NAME = "n.nspname || '.' || p.proname";

    /** Một tham số: mảng schema được kiểm. Chỉ hàm {@code SECURITY DEFINER}; hàm {@code SECURITY INVOKER} không bị các luật này xét. */
    private static final String FROM_DEFINER_FUNCTIONS = " from pg_proc p join pg_namespace n on n.oid = p.pronamespace"
            + " where p.prosecdef and n.nspname = any(?)";

    private static final String HAS_TENANT_ID = hasTenantId("c");

    private static final String TABLE_COMMENT = "coalesce(obj_description(c.oid, 'pg_class'), '')";

    /**
     * Biểu thức policy chuẩn của bảng tenant (ADR 0004), đúng dạng PostgreSQL 17 lưu và in lại
     * ({@code pg_get_expr}) cho {@code tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid}, sau khi
     * chuẩn hóa (viết thường, gộp khoảng trắng). Đổi phiên bản PostgreSQL mà cách in đổi thì sửa hằng này (test fixture
     * tốt sẽ đỏ ngay).
     */
    private static final String CANONICAL_TENANT_POLICY =
            "(tenant_id = (nullif(current_setting('app.tenant_id'::text, true), ''::text))::uuid)";

    /** {@link #CANONICAL_TENANT_POLICY} viết thành literal SQL. */
    private static final String CANONICAL_TENANT_POLICY_LITERAL =
            "'" + CANONICAL_TENANT_POLICY.replace("'", "''") + "'";

    /**
     * Policy chuẩn (điều kiện trên bí danh {@code p} của {@code pg_policy}): permissive, áp cho mọi lệnh và mọi role
     * ({@code polroles = '{0}'} là PUBLIC), {@code using} đúng bằng biểu thức chuẩn, {@code with check} hoặc để trống
     * (PostgreSQL khi đó dùng {@code using} cho dòng mới) hoặc đúng bằng biểu thức chuẩn. So sánh bằng, không so chuỗi
     * con, để {@code ... or true}, so sánh cột khác hay {@code with check (true)} không lọt. Luôn trả true/false, không
     * trả null, nên dùng được với {@code not}.
     */
    private static final String IS_CANONICAL_TENANT_POLICY = "(p.polpermissive and p.polcmd = '*'"
            + " and p.polroles = '{0}'::oid[]"
            + " and coalesce(" + normalizedPolicyExpr("p.polqual") + " = " + CANONICAL_TENANT_POLICY_LITERAL
            + ", false)"
            + " and (p.polwithcheck is null or coalesce("
            + normalizedPolicyExpr("p.polwithcheck") + " = " + CANONICAL_TENANT_POLICY_LITERAL + ", false)))";

    private final JdbcTemplate jdbc;

    public SchemaLinter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Kiểm mọi bảng trong {@code schemas}.
     *
     * @param schemas các schema cần kiểm
     * @param exemptTables bảng được miễn, khóa {@code schema.bảng}, giá trị là lý do miễn
     * @return các vi phạm, rỗng nếu mọi bảng đúng quy ước
     */
    public List<SchemaViolation> lint(Collection<String> schemas, Map<String, String> exemptTables) {
        Scope scope = new Scope(List.copyOf(schemas), List.copyOf(exemptTables.keySet()));
        List<SchemaViolation> violations = new ArrayList<>();
        violations.addAll(tablesWithoutUuidPrimaryKey(scope));
        violations.addAll(tablesWithoutComment(scope));
        violations.addAll(globalTablesWithoutMarker(scope));
        violations.addAll(badTenantIdColumns(scope));
        violations.addAll(tenantTablesWithoutRls(scope));
        violations.addAll(tenantTablesWithoutForcedRls(scope));
        violations.addAll(tenantTablesWithoutTenantPolicy(scope));
        violations.addAll(tenantTablesWithWeakenedPolicy(scope));
        violations.addAll(floatingPointOrMoneyColumns(scope));
        violations.addAll(numericColumnsWithoutPrecision(scope));
        violations.addAll(timestampColumnsWithoutTimeZone(scope));
        violations.addAll(crossSchemaForeignKeys(scope));
        violations.addAll(foreignKeysWithoutIndex(scope));
        violations.addAll(tenantForeignKeysNotComposite(scope));
        violations.addAll(enumTypes(scope));
        violations.addAll(definerFunctionsWithoutSafeSearchPath(scope));
        violations.addAll(definerFunctionsExecutableByPublic(scope));
        violations.addAll(definerFunctionsWithWrongOwner(scope));
        violations.addAll(documentTablesWithoutGuardTriggers(scope));
        violations.addAll(documentLinesWithoutGuardTrigger(scope));
        violations.addAll(viewsOutsideBi(scope));
        violations.addAll(viewsWithoutSecurityInvoker(scope));
        violations.addAll(viewsWithoutTenantId(scope));
        violations.addAll(viewsGrantedToApp(scope));
        violations.addAll(materializedViews(scope));
        return violations;
    }

    private List<SchemaViolation> tablesWithoutUuidPrimaryKey(Scope scope) {
        return query(
                PRIMARY_KEY_NOT_ID_UUID,
                "khóa chính phải là đúng một cột id kiểu uuid",
                "select " + TABLE_NAME + " as obj, coalesce((select pg_get_constraintdef(k.oid) from pg_constraint k"
                        + " where k.conrelid = c.oid and k.contype = 'p'), 'không có khóa chính') as extra"
                        + FROM_TABLES + TABLE_SCOPE
                        + " and not exists (select 1 from pg_constraint k"
                        + " join pg_attribute a on a.attrelid = k.conrelid and a.attnum = k.conkey[1]"
                        + " where k.conrelid = c.oid and k.contype = 'p' and cardinality(k.conkey) = 1"
                        + " and a.attname = 'id' and a.atttypid = 'uuid'::regtype)"
                        + " order by obj",
                scope::bindTables);
    }

    private List<SchemaViolation> tablesWithoutComment(Scope scope) {
        return query(
                TABLE_COMMENT_MISSING,
                "bảng phải có comment tiếng Việt mô tả mục đích",
                "select " + TABLE_NAME + " as obj, ''::text as extra" + FROM_TABLES + TABLE_SCOPE + " and btrim("
                        + TABLE_COMMENT + ") = '' order by obj",
                scope::bindTables);
    }

    private List<SchemaViolation> globalTablesWithoutMarker(Scope scope) {
        return query(
                GLOBAL_TABLE_WITHOUT_MARKER,
                "bảng không có tenant_id là bảng dùng chung, comment phải bắt đầu bằng \"global:\"",
                "select " + TABLE_NAME + " as obj, ''::text as extra" + FROM_TABLES + TABLE_SCOPE
                        + " and not " + HAS_TENANT_ID
                        + " and not starts_with(" + TABLE_COMMENT + ", 'global:') order by obj",
                scope::bindTables);
    }

    private List<SchemaViolation> badTenantIdColumns(Scope scope) {
        return query(
                TENANT_ID_NOT_UUID_NOT_NULL,
                "tenant_id phải là uuid not null",
                "select " + TABLE_NAME
                        + " || '.' || a.attname as obj, 'hiện là ' || format_type(a.atttypid, a.atttypmod)"
                        + " || case when a.attnotnull then ' not null' else ' cho phép null' end as extra"
                        + FROM_COLUMNS + TABLE_SCOPE
                        + " and a.attname = 'tenant_id' and (a.atttypid <> 'uuid'::regtype or not a.attnotnull)"
                        + " order by obj",
                scope::bindTables);
    }

    private List<SchemaViolation> tenantTablesWithoutRls(Scope scope) {
        return query(
                RLS_NOT_ENABLED,
                "bảng có tenant_id phải bật row level security",
                "select " + TABLE_NAME + " as obj, ''::text as extra" + FROM_TABLES + RLS_SCOPE + " and "
                        + HAS_TENANT_ID + " and not c.relrowsecurity order by obj",
                scope::bindTables);
    }

    private List<SchemaViolation> tenantTablesWithoutForcedRls(Scope scope) {
        return query(
                RLS_NOT_FORCED,
                "bảng có tenant_id phải force row level security để chủ bảng cũng chịu policy",
                "select " + TABLE_NAME + " as obj, ''::text as extra" + FROM_TABLES + RLS_SCOPE + " and "
                        + HAS_TENANT_ID + " and not c.relforcerowsecurity order by obj",
                scope::bindTables);
    }

    private List<SchemaViolation> tenantTablesWithoutTenantPolicy(Scope scope) {
        return query(
                TENANT_POLICY_MISSING,
                "bảng có tenant_id phải có policy permissive áp cho mọi lệnh và mọi role, với using (và with check nếu có)"
                        + " đúng bằng tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid",
                "select " + TABLE_NAME + " as obj, ''::text as extra" + FROM_TABLES + RLS_SCOPE
                        + " and " + HAS_TENANT_ID
                        + " and not exists (select 1 from pg_policy p where p.polrelid = c.oid and "
                        + IS_CANONICAL_TENANT_POLICY + ")"
                        + " order by obj",
                scope::bindTables);
    }

    private List<SchemaViolation> tenantTablesWithWeakenedPolicy(Scope scope) {
        return query(
                TENANT_POLICY_WEAKENED,
                "policy permissive trên bảng có tenant_id phải đúng chuẩn (mọi lệnh, mọi role, using và with check đúng"
                        + " biểu thức tenant_id); policy permissive được OR với nhau nên một policy lỏng làm hở cách ly",
                "select " + TABLE_NAME + " as obj, 'policy ' || p.polname as extra" + FROM_TABLES
                        + " join pg_policy p on p.polrelid = c.oid" + RLS_SCOPE
                        + " and " + HAS_TENANT_ID
                        + " and p.polpermissive and not " + IS_CANONICAL_TENANT_POLICY
                        + " order by obj, p.polname",
                scope::bindTables);
    }

    private List<SchemaViolation> floatingPointOrMoneyColumns(Scope scope) {
        return query(
                FLOATING_POINT_OR_MONEY_COLUMN,
                "cấm real, double precision, money: tiền và số lượng dùng numeric",
                "select " + TABLE_NAME
                        + " || '.' || a.attname as obj, 'hiện là ' || format_type(a.atttypid, a.atttypmod)"
                        + " as extra" + FROM_COLUMNS + TABLE_SCOPE
                        + " and a.atttypid in ('float4'::regtype, 'float8'::regtype, 'money'::regtype)"
                        + " order by obj",
                scope::bindTables);
    }

    private List<SchemaViolation> numericColumnsWithoutPrecision(Scope scope) {
        return query(
                NUMERIC_WITHOUT_PRECISION,
                "numeric phải khai báo độ chính xác, ví dụ numeric(19,0) hoặc numeric(19,4)",
                "select " + TABLE_NAME + " || '.' || a.attname as obj, ''::text as extra" + FROM_COLUMNS + TABLE_SCOPE
                        + " and a.atttypid = 'numeric'::regtype and a.atttypmod = -1 order by obj",
                scope::bindTables);
    }

    private List<SchemaViolation> timestampColumnsWithoutTimeZone(Scope scope) {
        return query(
                TIMESTAMP_WITHOUT_TIME_ZONE,
                "thời điểm dùng timestamptz, không dùng timestamp without time zone",
                "select " + TABLE_NAME + " || '.' || a.attname as obj, ''::text as extra" + FROM_COLUMNS + TABLE_SCOPE
                        + " and a.atttypid = 'timestamp'::regtype order by obj",
                scope::bindTables);
    }

    private List<SchemaViolation> crossSchemaForeignKeys(Scope scope) {
        return query(
                CROSS_SCHEMA_FOREIGN_KEY,
                "không khóa ngoại sang schema khác, chỉ lưu id và đọc qua API của module kia",
                "select " + TABLE_NAME + " as obj, 'ràng buộc ' || k.conname || ' trỏ sang ' || rn.nspname || '.'"
                        + " || rc.relname as extra" + FROM_TABLES
                        + " join pg_constraint k on k.conrelid = c.oid and k.contype = 'f'"
                        + " join pg_class rc on rc.oid = k.confrelid"
                        + " join pg_namespace rn on rn.oid = rc.relnamespace"
                        + TABLE_SCOPE + " and rn.oid <> n.oid order by obj, k.conname",
                scope::bindTables);
    }

    private List<SchemaViolation> foreignKeysWithoutIndex(Scope scope) {
        // Index "bao" khóa ngoại khi các cột đầu của nó (đúng số cột của khóa ngoại) trùng tập cột khóa ngoại. Index
        // một phần (có where) hoặc chưa hợp lệ không tính vì không phục vụ được mọi truy vấn theo khóa ngoại.
        return query(
                FOREIGN_KEY_WITHOUT_INDEX,
                "khóa ngoại cần index bắt đầu bằng đúng các cột của nó",
                "select " + TABLE_NAME + " as obj, 'ràng buộc ' || k.conname || ', cột ('"
                        + " || (select string_agg(fa.attname, ', ' order by u.ord)"
                        + " from unnest(k.conkey) with ordinality u(attnum, ord)"
                        + " join pg_attribute fa on fa.attrelid = k.conrelid and fa.attnum = u.attnum) || ')' as extra"
                        + FROM_TABLES + " join pg_constraint k on k.conrelid = c.oid and k.contype = 'f'"
                        + TABLE_SCOPE
                        + " and not exists (select 1 from pg_index i"
                        + " cross join lateral (select array_agg(i.indkey[g]) as lead_cols"
                        + " from generate_series(0, cardinality(k.conkey) - 1) g) l"
                        + " where i.indrelid = k.conrelid and i.indisvalid and i.indpred is null"
                        + " and i.indnkeyatts >= cardinality(k.conkey)"
                        + " and l.lead_cols @> k.conkey and l.lead_cols <@ k.conkey)"
                        + " order by obj, k.conname",
                scope::bindTables);
    }

    private List<SchemaViolation> tenantForeignKeysNotComposite(Scope scope) {
        // Hai bảng cùng có tenant_id, cùng schema (khóa ngoại chéo schema đã có luật riêng). Khóa ngoại đạt khi có một
        // vị trí
        // mà cột nguồn là tenant_id và cột đích cùng vị trí cũng là tenant_id (conkey và confkey song song theo vị
        // trí), nên
        // khóa ghép chéo như (tenant_id, x) trỏ (id, tenant_id) vẫn bị báo. Khóa ngoại sang bảng dùng chung (đích không
        // có
        // tenant_id) không bị báo.
        return query(
                TENANT_FOREIGN_KEY_NOT_COMPOSITE,
                "khóa ngoại giữa hai bảng có tenant_id trong cùng schema phải ghép (tenant_id, <cột>) trỏ (tenant_id, id);"
                        + " kiểm tra tham chiếu của PostgreSQL bỏ qua RLS nên khóa ngoại một cột để dòng của tenant này trỏ vào dòng"
                        + " của tenant khác",
                "select " + TABLE_NAME + " as obj, 'ràng buộc ' || k.conname || ' trỏ sang ' || rn.nspname || '.'"
                        + " || rc.relname as extra" + FROM_TABLES
                        + " join pg_constraint k on k.conrelid = c.oid and k.contype = 'f'"
                        + " join pg_class rc on rc.oid = k.confrelid"
                        + " join pg_namespace rn on rn.oid = rc.relnamespace"
                        + TABLE_SCOPE + " and rn.oid = n.oid and " + HAS_TENANT_ID + " and " + hasTenantId("rc")
                        + " and not exists (select 1 from unnest(k.conkey, k.confkey) as u(src, dst)"
                        + " join pg_attribute sa on sa.attrelid = k.conrelid and sa.attnum = u.src"
                        + " join pg_attribute da on da.attrelid = k.confrelid and da.attnum = u.dst"
                        + " where sa.attname = 'tenant_id' and da.attname = 'tenant_id')"
                        + " order by obj, k.conname",
                scope::bindTables);
    }

    private List<SchemaViolation> viewsOutsideBi(Scope scope) {
        return views(
                scope,
                VIEW_OUTSIDE_BI,
                "chỉ schema bi có view (báo cáo); module khác đọc qua API",
                "''::text",
                "n.nspname <> 'bi'");
    }

    private List<SchemaViolation> viewsWithoutSecurityInvoker(Scope scope) {
        return views(
                scope,
                VIEW_WITHOUT_SECURITY_INVOKER,
                "view phải khai with (security_invoker = true) để RLS và quyền của bảng gốc áp theo người gọi",
                "''::text",
                "not coalesce((select o.option_value::boolean from pg_options_to_table(c.reloptions) o"
                        + " where o.option_name = 'security_invoker'), false)");
    }

    private List<SchemaViolation> viewsWithoutTenantId(Scope scope) {
        return views(
                scope,
                VIEW_WITHOUT_TENANT_ID,
                "view phải có cột tenant_id kiểu uuid",
                "''::text",
                "not exists (select 1 from pg_attribute a where a.attrelid = c.oid and a.attname = 'tenant_id'"
                        + " and a.atttypid = 'uuid'::regtype and a.attnum > 0 and not a.attisdropped)");
    }

    private List<SchemaViolation> viewsGrantedToApp(Scope scope) {
        return views(
                scope,
                VIEW_GRANTED_TO_APP,
                "mep_app không được có quyền nào trên view; chỉ mep_readonly đọc",
                "'quyền hiện tại ' || coalesce(c.relacl::text, '(mặc định)')",
                "has_table_privilege('mep_app', c.oid, 'select, insert, update, delete')");
    }

    private List<SchemaViolation> materializedViews(Scope scope) {
        return query(
                MATERIALIZED_VIEW,
                "không dùng materialized view: PostgreSQL không bật được row level security trên nó",
                "select " + TABLE_NAME + " as obj, ''::text as extra" + FROM_TABLES
                        + " where c.relkind = 'm' and n.nspname = any(?) order by obj",
                scope::bindSchemas);
    }

    /** View thường (không phải materialized view) thỏa {@code condition}. */
    private List<SchemaViolation> views(Scope scope, LintRule rule, String message, String extra, String condition) {
        return query(
                rule,
                message,
                "select " + TABLE_NAME + " as obj, " + extra + " as extra" + FROM_TABLES
                        + " where c.relkind = 'v' and n.nspname = any(?) and " + condition + " order by obj",
                scope::bindSchemas);
    }

    private List<SchemaViolation> enumTypes(Scope scope) {
        return query(
                ENUM_TYPE,
                "không dùng enum của PostgreSQL, trạng thái dùng text kèm check",
                "select n.nspname || '.' || t.typname as obj, ''::text as extra"
                        + " from pg_type t join pg_namespace n on n.oid = t.typnamespace"
                        + " where t.typtype = 'e' and n.nspname = any(?) order by obj",
                scope::bindSchemas);
    }

    private List<SchemaViolation> definerFunctionsWithoutSafeSearchPath(Scope scope) {
        // proconfig giữ mọi "set <tham số> = …" của hàm dưới dạng "tên=giá trị"; search_path in lại đúng "pg_catalog,
        // pg_temp"
        // (có dấu phẩy và một khoảng trắng). Chỉ nhận đúng giá trị này: search_path khác (public, thiếu pg_temp ở
        // cuối...)
        // vẫn để người gọi chiếm chỗ tên đối tượng.
        return query(
                SECURITY_DEFINER_WITHOUT_SEARCH_PATH,
                "hàm SECURITY DEFINER phải đặt đúng set search_path = pg_catalog, pg_temp (pg_temp đứng cuối), mọi đối tượng"
                        + " ghi rõ schema",
                "select " + FUNCTION_NAME + " as obj, "
                        + "coalesce((select 'hiện là ' || c from unnest(p.proconfig) c where c like 'search_path=%'),"
                        + " 'chưa đặt search_path') || ', hàm (' || pg_get_function_identity_arguments(p.oid) || ')'"
                        + " as extra" + FROM_DEFINER_FUNCTIONS
                        + " and not ('search_path=pg_catalog, pg_temp' = any(coalesce(p.proconfig, '{}'::text[])))"
                        + " order by obj, extra",
                scope::bindSchemas);
    }

    private List<SchemaViolation> definerFunctionsExecutableByPublic(Scope scope) {
        // proacl null là quyền mặc định: PostgreSQL cho PUBLIC chạy hàm mới. Có mục thì kiểm grantee 0 (PUBLIC).
        return query(
                SECURITY_DEFINER_EXECUTABLE_BY_PUBLIC,
                "hàm SECURITY DEFINER phải thu execute của PUBLIC (revoke all on function … from public) rồi chỉ cấp cho"
                        + " role cần gọi",
                "select " + FUNCTION_NAME + " as obj, 'hàm (' || pg_get_function_identity_arguments(p.oid) || ')'"
                        + " as extra" + FROM_DEFINER_FUNCTIONS
                        + " and (p.proacl is null or exists (select 1 from aclexplode(p.proacl) a"
                        + " where a.grantee = 0 and a.privilege_type = 'EXECUTE'))"
                        + " order by obj, extra",
                scope::bindSchemas);
    }

    private List<SchemaViolation> definerFunctionsWithWrongOwner(Scope scope) {
        return query(
                SECURITY_DEFINER_WRONG_OWNER,
                "hàm SECURITY DEFINER phải do mep_cross_tenant làm chủ (tạo trong khối set role mep_cross_tenant)",
                "select " + FUNCTION_NAME + " as obj, 'chủ hiện tại là ' || pg_get_userbyid(p.proowner)"
                        + " || ', hàm (' || pg_get_function_identity_arguments(p.oid) || ')' as extra"
                        + FROM_DEFINER_FUNCTIONS
                        + " and pg_get_userbyid(p.proowner) <> '" + CROSS_TENANT_ROLE + "'"
                        + " order by obj, extra",
                scope::bindSchemas);
    }

    private List<SchemaViolation> documentTablesWithoutGuardTriggers(Scope scope) {
        // Mỗi hàm thiếu một vi phạm. tgtype: bit 1 = for each row, 2 = before, 8 = delete, 16 = update.
        return query(
                DOCUMENT_TABLE_WITHOUT_GUARD_TRIGGER,
                "bảng chứng từ phải gắn ba trigger dùng chung của plt (before … for each row, đang bật): chặn xóa khi không còn"
                        + " là nháp, chặn sửa khi đã ghi sổ, chặn lùi trạng thái (mục 12.2, docs/db/quy-uoc.md)",
                "select " + TABLE_NAME + " as obj, 'thiếu ' || g.fn || ' ở ' || g.event as extra" + FROM_TABLES
                        + " cross join (values ('plt.forbid_delete_unless_draft()', 'delete', 8),"
                        + " ('plt.forbid_change_when_posted()', 'update', 16),"
                        + " ('plt.forbid_status_regression()', 'update', 16)) as g(fn, event, bit)"
                        + TABLE_SCOPE + " and " + isDocument("c")
                        + " and not exists (select 1 from pg_trigger t where t.tgrelid = c.oid and not t.tgisinternal"
                        + " and t.tgenabled <> 'D' and t.tgfoid = to_regprocedure(g.fn)"
                        + " and (t.tgtype & 3) = 3 and (t.tgtype & g.bit) = g.bit)"
                        + " order by obj, extra",
                scope::bindTables);
    }

    private List<SchemaViolation> documentLinesWithoutGuardTrigger(Scope scope) {
        // Dòng = khóa ngoại một – nhiều sang bảng chứng từ khác chính nó (khóa ngoại tự trỏ là phiếu đảo; khóa ngoại có
        // chỉ
        // mục duy nhất đúng các cột của nó là thẻ một – một). Trigger phải nhận đúng bảng chứng từ đó làm tham số đầu
        // (tgargs là các tham số nối bằng byte 0) và chạy before insert, update, delete (bit 4, 8, 16) cho từng dòng.
        return query(
                DOCUMENT_LINE_WITHOUT_GUARD_TRIGGER,
                "bảng dòng của chứng từ phải gắn plt.forbid_line_change_when_header_posted('<bảng chứng từ>', '<cột>')"
                        + " before insert or update or delete … for each row (mục 12.2, docs/db/quy-uoc.md)",
                "select " + TABLE_NAME + " as obj, 'ràng buộc ' || k.conname || ' trỏ sang ' || rn.nspname || '.'"
                        + " || rc.relname as extra" + FROM_TABLES
                        + " join pg_constraint k on k.conrelid = c.oid and k.contype = 'f'"
                        + " join pg_class rc on rc.oid = k.confrelid"
                        + " join pg_namespace rn on rn.oid = rc.relnamespace"
                        + TABLE_SCOPE + " and rc.oid <> c.oid and " + isDocument("rc")
                        + " and not exists (select 1 from pg_index i where i.indrelid = k.conrelid and i.indisunique"
                        + " and i.indpred is null and i.indnkeyatts = cardinality(k.conkey)"
                        + " and (i.indkey::int2[])[0:i.indnkeyatts - 1] @> k.conkey"
                        + " and (i.indkey::int2[])[0:i.indnkeyatts - 1] <@ k.conkey)"
                        + " and not exists (select 1 from pg_trigger t where t.tgrelid = c.oid and not t.tgisinternal"
                        + " and t.tgenabled <> 'D'"
                        + " and t.tgfoid = to_regprocedure('plt.forbid_line_change_when_header_posted()')"
                        + " and (t.tgtype & 31) = 31"
                        + " and position(convert_to(rn.nspname || '.' || rc.relname, 'UTF8') || '\\x00'::bytea"
                        + " in t.tgargs) = 1)"
                        + " order by obj, k.conname",
                scope::bindTables);
    }

    private List<SchemaViolation> query(LintRule rule, String message, String sql, PreparedStatementSetter binder) {
        return jdbc.query(
                sql,
                binder,
                (rs, rowNum) -> new SchemaViolation(rule, rs.getString("obj"), detail(message, rs.getString("extra"))));
    }

    /** Điều kiện "bảng có bí danh {@code alias} (của {@code pg_class}) có cột {@code tenant_id}". */
    private static String hasTenantId(String alias) {
        return "exists (select 1 from pg_attribute t where t.attrelid = " + alias + ".oid"
                + " and t.attname = 'tenant_id' and t.attnum > 0 and not t.attisdropped)";
    }

    /** Điều kiện "bảng có bí danh {@code alias} là bảng chứng từ": có đủ sáu cột của khung chứng từ ({@code DocumentEntity}). */
    private static String isDocument(String alias) {
        return "(select count(*) from pg_attribute d where d.attrelid = " + alias + ".oid and d.attnum > 0"
                + " and not d.attisdropped and d.attname in ('status', 'doc_no', 'doc_date', 'retention_class',"
                + " 'retention_until', 'content_hash')) = 6";
    }

    /** Biểu thức policy ({@code polqual} hoặc {@code polwithcheck}) đã deparse, chuẩn hóa: viết thường, gộp khoảng trắng. */
    private static String normalizedPolicyExpr(String column) {
        return "btrim(regexp_replace(lower(pg_get_expr(" + column + ", p.polrelid)), '\\s+', ' ', 'g'))";
    }

    private static String detail(String message, String extra) {
        return extra == null || extra.isEmpty() ? message : message + " (" + extra + ")";
    }

    /** Phạm vi kiểm: schema được kiểm và các bảng miễn, kèm cách gán hai tham số {@code ?} của truy vấn. */
    private record Scope(List<String> schemas, List<String> exemptTables) {

        /** Gán tham số 1 (schema). */
        void bindSchemas(PreparedStatement statement) throws SQLException {
            statement.setArray(1, textArray(statement, schemas));
        }

        /** Gán tham số 1 (schema) và 2 (bảng miễn). */
        void bindTables(PreparedStatement statement) throws SQLException {
            bindSchemas(statement);
            statement.setArray(2, textArray(statement, exemptTables));
        }

        private static Array textArray(PreparedStatement statement, List<String> values) throws SQLException {
            return statement.getConnection().createArrayOf("text", values.toArray());
        }
    }
}
