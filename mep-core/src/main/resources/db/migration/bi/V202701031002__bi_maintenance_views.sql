-- View của báo cáo bảo trì và phần khả dụng của hiệu suất thiết bị (GĐ 5 lát 4c, thiết kế lát 4 mục 7).

create view bi.equipment with (security_invoker = true) as
select e.tenant_id, e.id, e.code, e.name, e.org_unit_id, e.work_center_id, e.status
from mnt.equipment e;
comment on view bi.equipment is 'Thiết bị: mã, tên, đơn vị và trung tâm công việc hiện tại';

create view bi.equipment_downtime with (security_invoker = true) as
select d.tenant_id, d.equipment_id, d.org_unit_id, d.work_center_id, c.code as work_center_code, c.name as work_center_name,
    d.reason, d.reason = 'MAINTENANCE' as planned, d.started_at, d.ended_at, d.lost_hours
from mnt.downtime d
    left join mfg.work_center c on c.tenant_id = d.tenant_id and c.id = d.work_center_id
where d.cancelled_at is null;
comment on view bi.equipment_downtime is 'Lần dừng máy chưa hủy; đơn vị và trung tâm là lúc ghi; planned là bảo trì có kế hoạch, không trừ vào khả dụng';

create view bi.maintenance_order with (security_invoker = true) as
select o.tenant_id, o.id, o.equipment_id, o.kind, o.status, o.due_on, o.done_on
from mnt.maintenance_order o
where o.status <> 'CANCELLED';
comment on view bi.maintenance_order is 'Phiếu bảo trì chưa hủy; chỉ phiếu định kỳ có hạn';

create view bi.maintenance_cost with (security_invoker = true) as
select o.tenant_id, o.equipment_id, o.id as maintenance_order_id, i.issued_on as entry_date, 'PART' as kind, i.amount
from mnt.order_part_issue i
    join mnt.maintenance_order o on o.tenant_id = i.tenant_id and o.id = i.maintenance_order_id
union all
select o.tenant_id, o.equipment_id, o.id, s.invoice_doc_date, 'SERVICE', s.amount
from mnt.order_service s
    join mnt.maintenance_order o on o.tenant_id = s.tenant_id and o.id = s.maintenance_order_id
where s.removed_at is null;
comment on view bi.maintenance_cost is 'Phụ tùng đã xuất và dịch vụ của phiếu bảo trì theo ngày chứng từ, cùng ngày với bút toán; phiếu đảo mang dấu âm';
