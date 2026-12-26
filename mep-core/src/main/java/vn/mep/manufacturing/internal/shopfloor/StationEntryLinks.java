package vn.mep.manufacturing.internal.shopfloor;

import java.time.LocalDate;
import java.util.Collection;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.manufacturing.internal.ManufacturingLocks;
import vn.mep.platform.kernel.DocumentStatus;

/**
 * Mối nối giữa phiếu báo công đoạn và các dòng việc ở trạm đã gom vào nó ({@code mfg.station_entry.operation_report_id}, ADR 0066). Ghi bằng JDBC:
 * nối hay gỡ không phải là sửa dòng việc. Không kiểm quyền: người gọi đã kiểm.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
public class StationEntryLinks {

    private final JdbcClient jdbc;
    private final ManufacturingLocks locks;

    StationEntryLinks(JdbcClient jdbc, ManufacturingLocks locks) {
        this.jdbc = jdbc;
        this.locks = locks;
    }

    /** Phiếu còn hiệu lực của một ca. @param gathered phiếu do lần gom trước lập */
    public record EffectiveReport(
            UUID id,
            @Nullable String docNo,
            DocumentStatus status,
            @Nullable String note,
            boolean gathered) {}

    /** Khóa chung của việc lập phiếu, gom, xóa và ghi sổ phiếu đảo; lấy trước mọi khóa dòng. */
    public void lock() {
        locks.lock(OperationReportService.TOPIC);
    }

    /** Phiếu thường chưa có phiếu đảo đã ghi sổ của phân xưởng, ngày, ca; đọc bằng SQL để chưa nạp phiếu vào phiên JPA. */
    public Optional<EffectiveReport> effective(UUID orgUnitId, LocalDate docDate, String shift) {
        return jdbc.sql("""
                        select r.id, r.doc_no, r.status, r.note,
                            exists (select 1 from mfg.station_entry e where e.operation_report_id = r.id) as gathered
                        from mfg.operation_report r
                        where r.org_unit_id = :org and r.doc_date = :date and lower(r.shift) = lower(:shift) and r.reversal_of_id is null
                            and not exists (select 1 from mfg.operation_report v where v.reversal_of_id = r.id and v.status = 'POSTED')
                        order by r.created_at limit 1
                        """)
                .param("org", orgUnitId)
                .param("date", docDate)
                .param("shift", shift)
                .query((rs, row) -> new EffectiveReport(
                        rs.getObject("id", UUID.class),
                        rs.getString("doc_no"),
                        DocumentStatus.valueOf(rs.getString("status")),
                        rs.getString("note"),
                        rs.getBoolean("gathered")))
                .optional();
    }

    /** Trạng thái của phiếu, giữ khóa chia sẻ: phiếu không được trình trong lúc dòng việc của nó đang sửa. */
    public DocumentStatus statusForShare(UUID reportId) {
        return DocumentStatus.valueOf(jdbc.sql("select status from mfg.operation_report where id = :id for share")
                .param("id", reportId)
                .query(String.class)
                .single());
    }

    /** Phiếu mang đúng các dòng {@code entryIds}; dòng của lần gom trước mà nay không còn thì gỡ. */
    public void attach(UUID reportId, Collection<UUID> entryIds) {
        release(reportId);
        jdbc.sql("update mfg.station_entry set operation_report_id = :report where id in (:ids)")
                .param("report", reportId)
                .param("ids", entryIds)
                .update();
    }

    /** Phiếu đang mang dòng việc của trạm. */
    boolean gathered(UUID reportId) {
        return jdbc.sql("select exists (select 1 from mfg.station_entry where operation_report_id = :report)")
                .param("report", reportId)
                .query(Boolean.class)
                .single();
    }

    /** Các dòng của phiếu trở lại trạng thái chưa gom: phiếu bị xóa hoặc đã đảo xong. */
    void release(UUID reportId) {
        jdbc.sql("update mfg.station_entry set operation_report_id = null where operation_report_id = :report")
                .param("report", reportId)
                .update();
    }

    /** Gỡ một dòng khỏi phiếu nháp: giờ đã sửa đưa nó sang ca khác. */
    public void detach(UUID entryId) {
        jdbc.sql("update mfg.station_entry set operation_report_id = null where id = :id")
                .param("id", entryId)
                .update();
    }

    /** {@code userId} đã sửa, bổ sung hoặc loại dòng việc của ca này, kể cả dòng đã loại nên không nằm trên phiếu. */
    boolean editedBy(UUID userId, OperationReport report) {
        return jdbc.sql("""
                        select exists (select 1 from mfg.station_entry e join mfg.work_center c on c.id = e.work_center_id
                            where c.org_unit_id = :org and e.work_date = :date and lower(e.shift_code) = lower(:shift)
                                and (e.operation_report_id is null or e.operation_report_id = :report) and :user = any (e.editors))
                        """)
                .param("org", report.getOrgUnitId())
                .param("date", report.getDocDate())
                .param("shift", report.getShift())
                .param("report", report.requireId())
                .param("user", userId)
                .query(Boolean.class)
                .single();
    }
}
