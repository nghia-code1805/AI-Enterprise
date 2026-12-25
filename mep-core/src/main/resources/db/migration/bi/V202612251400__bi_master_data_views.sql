-- View đầu tiên của báo cáo (GĐ 5 lát 0a, ADR 0060): tên của mặt hàng, khách hàng, đơn vị, kho để hiển thị trên báo cáo.
-- Mọi view của bi: security_invoker (RLS và quyền của bảng gốc áp theo người gọi), có tenant_id, chỉ mep_readonly đọc được.
-- View giữ chặt cột nó dùng: migration đổi kiểu hoặc xóa cột của bảng gốc phải drop rồi tạo lại view trong cùng migration.

-- V202611221311 cấp sẵn cả ghi cho mep_app ở schema bi. View đơn giản ghi xuyên được xuống bảng gốc nên thu lại: mep_app không dùng bi.
alter default privileges for role mep_owner in schema bi revoke select, insert, update, delete on tables from mep_app;
alter default privileges for role mep_owner in schema bi revoke usage, select on sequences from mep_app;
revoke usage on schema bi from mep_app;

create view bi.item with (security_invoker = true) as
select i.tenant_id, i.id, i.code, i.name, i.item_type, i.accounting_group, u.code as uom_code, i.status
from md.item i
    join md.uom u on u.tenant_id = i.tenant_id and u.id = i.base_uom_id;
comment on view bi.item is 'Mặt hàng: mã, tên, loại, nhóm hạch toán, đơn vị tính cơ sở';

create view bi.customer with (security_invoker = true) as
select c.tenant_id, c.id, c.code, c.name, c.status
from md.customer c;
comment on view bi.customer is 'Khách hàng: mã, tên; không có mã số thuế, địa chỉ hay hạn mức';

create view bi.org_unit with (security_invoker = true) as
select o.tenant_id, o.id, o.code, o.name, o.unit_type, o.parent_id, o.status
from md.org_unit o;
comment on view bi.org_unit is 'Cây tổ chức: mã, tên, loại, đơn vị cha';

create view bi.warehouse with (security_invoker = true) as
select w.tenant_id, w.id, w.code, w.name, w.warehouse_type, w.org_unit_id, w.status
from md.warehouse w;
comment on view bi.warehouse is 'Kho: mã, tên, loại, đơn vị sở hữu';
