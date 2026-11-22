/**
 * <b>Kế hoạch &amp; Sản xuất</b> – schema PostgreSQL {@code mfg}, làm ở GĐ 3.
 * <p>
 * BOM, routing, kế hoạch tổng (MPS), MRP, lệnh sản xuất, cấp phát NVL, báo cáo công đoạn, tiến độ, hiệu suất thiết bị (OEE) cơ bản.
 * <p>
 * Chứng từ chính: lệnh sản xuất, phiếu báo công đoạn.<br>
 * Bảng dữ liệu cốt lõi: {@code bom, bom_line, routing, routing_op, work_center, mrp_run, production_order, operation_report}.<br>
 * Gói con (trong {@code internal}): bom, routing, mrp, order, shopfloor.
 * <p>
 * Đặc tả: docs/spec/05-phan-he.md và docs/spec/09-kien-truc.md.
 */
@ApplicationModule(displayName = "Kế hoạch & Sản xuất")
@NullMarked
package vn.mep.manufacturing;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
