/**
 * <b>Kế hoạch &amp; Sản xuất</b> – schema PostgreSQL {@code mfg}, làm ở GĐ 3.
 * <p>
 * BOM, routing, kế hoạch tổng (MPS), MRP, lệnh sản xuất, cấp phát NVL, báo cáo công đoạn, tiến độ, hiệu suất thiết bị (OEE) cơ bản.
 * <p>
 * Chứng từ chính: lệnh sản xuất, phiếu báo công đoạn.<br>
 * Bảng dữ liệu cốt lõi: {@code work_center, work_center_capacity, work_center_day, capacity_day, bom, bom_line, routing, routing_op, item_planning, planned_cost, production_setting, production_order, production_order_material, production_order_operation, order_stock_line, operation_report, operation_report_line, demand_forecast, plan_line, mrp_run, mrp_issue, mrp_suggestion, schedule_priority, schedule_pin, schedule_run, schedule_operation, schedule_order, schedule_load, schedule_issue, station, station_session, station_entry}.<br>
 * Gói con (trong {@code internal}): workcenter (kèm năng lực, ngày riêng và giờ kế hoạch đã chốt, ADR 0065), bom, routing, planning (thông số hoạch định, giá kế hoạch, dự báo, kế hoạch tổng), setting, order (lệnh và bốn loại phiếu kho của lệnh, ADR 0051), shopfloor (phiếu báo công đoạn, ADR 0054), mrp (tính nhu cầu vật tư ở core-worker, ADR 0053), schedule (xếp lịch xưởng ở core-worker, ADR 0065), station (trạm xưởng, ADR 0066).<br>
 * Cổng {@link vn.mep.manufacturing.MachineAvailability} do {@code maintenance} cài: máy, phiếu bảo trì và máy đang dừng cho việc xếp lịch;
 * {@link vn.mep.manufacturing.MachineStops} cũng vậy: trạm xưởng báo máy dừng, chạy lại (ADR 0066).
 * <p>
 * Phụ thuộc {@code hr} để tra nhân viên, ca, ngày nghỉ và nhận diện công nhân ở trạm (ADR 0054, 0065, 0066; {@code hr} không bao giờ gọi ngược), gói gốc {@code sales} và {@code purchasing} để đọc đơn bán chưa giao, hàng đang về và lập đề nghị mua nháp (ADR 0053; hai module đó không biết {@code manufacturing}); không bao giờ gọi {@code accounting}.
 * <p>
 * Đặc tả: docs/spec/05-phan-he.md và docs/spec/09-kien-truc.md.
 */
@ApplicationModule(
        displayName = "Kế hoạch & Sản xuất",
        allowedDependencies = {
            "platform",
            "platform :: kernel",
            "masterdata",
            "inventory",
            "inventory :: events",
            "sales",
            "purchasing",
            "hr"
        })
@NullMarked
package vn.mep.manufacturing;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
