-- Hủy bản nháp của khách hàng và nhà cung cấp (ADR 0028, "Cập nhật 2026-12-10 (lát 2b)"): bản nháp lập sai chuyển sang CANCELLED
-- (cuối đường, không dùng lại được). Bản đã hủy nhả mã và mã số thuế cho bản ghi khác, nên hai chỉ mục duy nhất bỏ qua nó. CANCELLED
-- giống DRAFT ở chỗ chưa từng có người duyệt: dấu duyệt chỉ có ở ACTIVE và INACTIVE.

alter table md.customer
    drop constraint customer_status_ck,
    drop constraint customer_approval_ck,
    add constraint customer_status_ck check (status in ('DRAFT', 'ACTIVE', 'INACTIVE', 'CANCELLED')),
    add constraint customer_approval_ck check ((status in ('ACTIVE', 'INACTIVE')) = (approved_by is not null) and (approved_by is null) = (approved_at is null));

drop index md.customer_code_uq;
drop index md.customer_tax_code_uq;
create unique index customer_code_uq on md.customer (tenant_id, lower(code)) where status <> 'CANCELLED';
create unique index customer_tax_code_uq on md.customer (tenant_id, tax_code) where tax_code is not null and status <> 'CANCELLED';

alter table md.supplier
    drop constraint supplier_status_ck,
    drop constraint supplier_approval_ck,
    add constraint supplier_status_ck check (status in ('DRAFT', 'ACTIVE', 'INACTIVE', 'CANCELLED')),
    add constraint supplier_approval_ck check ((status in ('ACTIVE', 'INACTIVE')) = (approved_by is not null) and (approved_by is null) = (approved_at is null));

drop index md.supplier_code_uq;
drop index md.supplier_tax_code_uq;
create unique index supplier_code_uq on md.supplier (tenant_id, lower(code)) where status <> 'CANCELLED';
create unique index supplier_tax_code_uq on md.supplier (tenant_id, tax_code) where tax_code is not null and status <> 'CANCELLED';

comment on column md.customer.status is 'DRAFT chờ duyệt | ACTIVE đang dùng | INACTIVE ngừng dùng | CANCELLED bản nháp đã hủy (cuối đường, nhả mã)';
comment on column md.supplier.status is 'DRAFT chờ duyệt | ACTIVE đang dùng | INACTIVE ngừng dùng | CANCELLED bản nháp đã hủy (cuối đường, nhả mã)';
