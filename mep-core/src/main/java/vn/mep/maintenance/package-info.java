/**
 * <b>Bảo trì thiết bị</b> – schema PostgreSQL {@code mnt}, làm ở GĐ 5 (ADR 0063).
 * <p>
 * Thiết bị, chỉ số giờ máy, kế hoạch bảo trì định kỳ và phiếu bảo trì. Phiếu bảo trì là phiếu làm việc: không duyệt,
 * không bút toán; tiền trên phiếu chép lại của phiếu xuất kho và hóa đơn dịch vụ đã ghi sổ.<br>
 * Bảng dữ liệu cốt lõi: {@code equipment, meter_reading, maintenance_plan, maintenance_plan_part, maintenance_order, order_part,
 * order_part_issue, order_service}.<br>
 * Gói con (trong {@code internal}): equipment, plan, part, order.
 * <p>
 * Không module nào khai module này: ai cần dữ liệu bảo trì thì khai cổng để module này cài, như {@code MachineAvailability} và
 * {@code MachineStops} của {@code manufacturing} (ADR 0065, 0066).
 * <p>
 * Đặc tả: docs/spec/05-phan-he.md và docs/spec/09-kien-truc.md.
 */
@ApplicationModule(
        displayName = "Bảo trì thiết bị",
        allowedDependencies = {
            "platform",
            "platform :: kernel",
            "masterdata",
            "inventory",
            "purchasing",
            "manufacturing",
            "accounting"
        })
@NullMarked
package vn.mep.maintenance;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
