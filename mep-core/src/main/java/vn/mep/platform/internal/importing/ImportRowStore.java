package vn.mep.platform.internal.importing;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.Ids;
import vn.mep.platform.kernel.ImportIssue;
import vn.mep.platform.kernel.ImportRecord;
import vn.mep.platform.kernel.TenantContext;

/**
 * Vùng tạm {@code plt.import_row} (ADR 0030). Ghi bằng JDBC chứ không qua JPA: mỗi dòng là một bản ghi {@code jsonb},
 * không có hành vi nào để thực thể mang, và một lô vài nghìn dòng không cần nạp thành đối tượng. Mọi hàm đòi transaction đang mở
 * ({@code MANDATORY}) để biến phiên {@code app.tenant_id} đã đặt và RLS hoạt động.
 */
@Component
class ImportRowStore {

    private static final TypeReference<Map<String, String>> CELLS = new TypeReference<>() {};
    private static final TypeReference<List<Map<String, String>>> ERRORS = new TypeReference<>() {};

    /** Một dòng đã lưu: bản ghi và các lỗi của nó (rỗng khi hợp lệ). */
    record StoredRow(ImportRecord record, List<ImportIssue> issues) {}

    /** Một lỗi kèm giá trị của ô trong tệp; {@code column} rỗng và {@code value} trống khi lỗi của cả dòng. */
    record CellIssue(int rowNo, String column, @Nullable String value, String message) {}

    /** Số dòng mỗi lần gửi database: tệp lượt quẹt thẻ có tới 20.000 dòng. */
    private static final int INSERT_BATCH = 500;

    private final JdbcClient jdbc;
    private final JdbcTemplate template;
    private final JsonMapper json;
    private final Clock clock;

    ImportRowStore(JdbcClient jdbc, JdbcTemplate template, JsonMapper json, Clock clock) {
        this.jdbc = jdbc;
        this.template = template;
        this.json = json;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    void insertAll(UUID batchId, List<ImportRecord> records, List<ImportIssue> issues) {
        Map<Integer, List<Map<String, String>>> errorsByRow = new LinkedHashMap<>();
        for (ImportIssue issue : issues) {
            errorsByRow
                    .computeIfAbsent(issue.rowNo(), k -> new ArrayList<>())
                    .add(Map.of("column", issue.column(), "message", issue.message()));
        }
        UUID tenant = TenantContext.requireTenantId();
        UUID user = CurrentUser.require().userId();
        Instant now = clock.instant();
        Timestamp at = Timestamp.from(now);
        template.batchUpdate(
                "insert into plt.import_row (id, tenant_id, import_batch_id, row_no, cells, errors, version,"
                        + " created_at, created_by, updated_at, updated_by)"
                        + " values (?, ?, ?, ?, cast(? as jsonb), cast(? as jsonb), 0, ?, ?, ?, ?)",
                records,
                INSERT_BATCH,
                (statement, record) -> {
                    List<Map<String, String>> errors = errorsByRow.get(record.rowNo());
                    statement.setObject(1, Ids.newId());
                    statement.setObject(2, tenant);
                    statement.setObject(3, batchId);
                    statement.setInt(4, record.rowNo());
                    statement.setString(5, json.writeValueAsString(record.cells()));
                    statement.setString(6, errors == null ? null : json.writeValueAsString(errors));
                    statement.setTimestamp(7, at);
                    statement.setObject(8, user);
                    statement.setTimestamp(9, at);
                    statement.setObject(10, user);
                });
    }

    @Transactional(propagation = Propagation.MANDATORY)
    List<StoredRow> load(UUID batchId) {
        return jdbc.sql("select row_no, cells::text as cells, errors::text as errors from plt.import_row"
                        + " where import_batch_id = :batch order by row_no")
                .param("batch", batchId)
                .query((rs, n) -> {
                    int rowNo = rs.getInt("row_no");
                    ImportRecord record = new ImportRecord(rowNo, json.readValue(rs.getString("cells"), CELLS));
                    String errors = rs.getString("errors");
                    List<ImportIssue> issues = new ArrayList<>();
                    if (errors != null) {
                        for (Map<String, String> e : json.readValue(errors, ERRORS)) {
                            issues.add(new ImportIssue(
                                    rowNo, e.getOrDefault("column", ""), e.getOrDefault("message", "")));
                        }
                    }
                    return new StoredRow(record, issues);
                })
                .list();
    }

    /** Một trang lỗi của lô, theo số dòng rồi thứ tự lỗi trong dòng, như tệp lỗi. */
    @Transactional(propagation = Propagation.MANDATORY)
    Page<CellIssue> issues(UUID batchId, Pageable page) {
        String from = " from plt.import_row r, jsonb_array_elements(r.errors) with ordinality as e(issue, no)"
                + " where r.import_batch_id = :batch and r.errors is not null";
        List<CellIssue> items = jdbc.sql("select r.row_no, e.issue ->> 'column' as name,"
                        + " r.cells ->> (e.issue ->> 'column') as value, e.issue ->> 'message' as message" + from
                        + " order by r.row_no, e.no limit :size offset :offset")
                .param("batch", batchId)
                .param("size", page.getPageSize())
                .param("offset", page.getOffset())
                .query((rs, n) -> new CellIssue(
                        rs.getInt("row_no"), rs.getString("name"), rs.getString("value"), rs.getString("message")))
                .list();
        long total = jdbc.sql("select count(*)" + from)
                .param("batch", batchId)
                .query(Long.class)
                .single();
        return new PageImpl<>(items, page, total);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    void deleteAll(UUID batchId) {
        jdbc.sql("delete from plt.import_row where import_batch_id = :batch")
                .param("batch", batchId)
                .update();
    }
}
