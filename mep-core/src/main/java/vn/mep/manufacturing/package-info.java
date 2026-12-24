/**
 * <b>Kế hoạch &amp; Sản xuất</b> – schema PostgreSQL {@code mfg}, làm ở GĐ 3.
 * <p>
 * BOM, routing, kế hoạch tổng (MPS), MRP, lệnh sản xuất, cấp phát NVL, báo cáo công đoạn, tiến độ, hiệu suất thiết bị (OEE) cơ bản.
 * <p>
 * Chứng từ chính: lệnh sản xuất, phiếu báo công đoạn.<br>
 * Bảng dữ liệu cốt lõi: {@code work_center, bom, bom_line, routing, routing_op, item_planning, planned_cost, production_setting, production_order, production_order_material, production_order_operation, order_stock_line, operation_report, operation_report_line, mrp_run}.<br>
 * Gói con (trong {@code internal}): workcenter, bom, routing, planning (thông số hoạch định, giá kế hoạch), setting, order (lệnh và bốn loại phiếu kho của lệnh, ADR 0051), shopfloor (phiếu báo công đoạn, ADR 0054); mrp làm ở lát sau.
 * <p>
 * Phụ thuộc {@code hr} để tra nhân viên (ADR 0054, {@code hr} không bao giờ gọi ngược); thêm {@code sales}, {@code purchasing} khi các lát sau dùng tới (thiết kế GĐ 3 mục 1); không bao giờ gọi {@code accounting}.
 * <p>
 * Đặc tả: docs/spec/05-phan-he.md và docs/spec/09-kien-truc.md.
 */
@ApplicationModule(
        displayName = "Kế hoạch & Sản xuất",
        allowedDependencies = {"platform", "platform :: kernel", "masterdata", "inventory", "inventory :: events", "hr"
        })
@NullMarked
package vn.mep.manufacturing;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
