-- Giờ kế hoạch cho OEE (GĐ 5 lát 6a, thiết kế lát 6 mục 7).

create view bi.capacity_day with (security_invoker = true) as
select d.tenant_id, d.work_center_id, c.code as work_center_code, c.name as work_center_name, c.org_unit_id, d.work_date,
    d.planned_hours
from mfg.capacity_day d
    join mfg.work_center c on c.tenant_id = d.tenant_id and c.id = d.work_center_id;
comment on view bi.capacity_day is 'Giờ kế hoạch đã chốt của từng trung tâm mỗi ngày, kể cả ngày nghỉ (0 giờ)';

create or replace view bi.equipment_downtime with (security_invoker = true) as
select d.tenant_id, d.equipment_id, d.org_unit_id, d.work_center_id, c.code as work_center_code, c.name as work_center_name,
    d.reason, d.reason in ('MAINTENANCE', 'NO_ORDER') as planned, d.started_at, d.ended_at, d.lost_hours
from mnt.downtime d
    left join mfg.work_center c on c.tenant_id = d.tenant_id and c.id = d.work_center_id
where d.cancelled_at is null;
