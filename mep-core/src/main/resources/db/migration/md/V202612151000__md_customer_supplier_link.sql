-- Liên kết bù trừ khách hàng – nhà cung cấp (mục 3, ADR 0008, ADR 0028 mục "Cập nhật 2026-12-15") — module masterdata, schema md.
-- Quy ước: docs/db/quy-uoc.md. Luôn ghi rõ schema; khóa ngoại chỉ trong schema md.
--
-- Một khách hàng nối với một nhà cung cấp là cùng một công ty (cùng mã số thuế gốc 10 chữ số), để kế toán bù trừ 131/331 (ACC-NET).
-- Đề nghị ở PENDING, người khác người đề nghị duyệt thì ACTIVE; ngừng là INACTIVE (cuối đường, nối lại thì lập liên kết mới và duyệt
-- lại); đề nghị lập sai hoặc không được duyệt thì CANCELLED. Mỗi khách hàng, mỗi nhà cung cấp chỉ có tối đa một liên kết đang chờ
-- duyệt hoặc đang hiệu lực (hai chỉ mục duy nhất một phần). Không xóa cứng (mục 12): mep_app bị thu quyền delete.

create table md.customer_supplier_link (
    id              uuid          primary key,       -- UUID v7 do ứng dụng sinh, không default (ADR 0010)
    tenant_id       uuid          not null,
    customer_id     uuid          not null,
    supplier_id     uuid          not null,
    tax_code        varchar(10)   not null,          -- mã số thuế gốc (10 chữ số đầu) chung của hai bên
    effective_from  date          not null,          -- ngày bắt đầu được bù trừ: chứng từ bù trừ có ngày từ đây trở đi
    note            varchar(500),                    -- ghi chú của người đề nghị
    status          text          not null,          -- PENDING | ACTIVE | INACTIVE | CANCELLED
    approved_by     uuid,                            -- người duyệt; null khi chưa từng hiệu lực
    approved_at     timestamptz,
    version         bigint        not null,
    created_at      timestamptz   not null,
    created_by      uuid          not null,
    updated_at      timestamptz   not null,
    updated_by      uuid          not null,
    constraint customer_supplier_link_status_ck check (status in ('PENDING', 'ACTIVE', 'INACTIVE', 'CANCELLED')),
    constraint customer_supplier_link_tax_code_ck check (tax_code ~ '^[0-9]{10}$'),
    constraint customer_supplier_link_approval_ck check (
        (approved_by is null) = (status in ('PENDING', 'CANCELLED')) and (approved_by is null) = (approved_at is null)),
    constraint customer_supplier_link_approver_ck check (approved_by is null or approved_by <> created_by),
    constraint customer_supplier_link_customer_fk foreign key (tenant_id, customer_id) references md.customer (tenant_id, id),
    constraint customer_supplier_link_supplier_fk foreign key (tenant_id, supplier_id) references md.supplier (tenant_id, id),
    constraint customer_supplier_link_tenant_id_uq unique (tenant_id, id)
);

create index customer_supplier_link_customer_idx on md.customer_supplier_link (tenant_id, customer_id);
create index customer_supplier_link_supplier_idx on md.customer_supplier_link (tenant_id, supplier_id);
create unique index customer_supplier_link_open_customer_uq on md.customer_supplier_link (tenant_id, customer_id)
    where status in ('PENDING', 'ACTIVE');
create unique index customer_supplier_link_open_supplier_uq on md.customer_supplier_link (tenant_id, supplier_id)
    where status in ('PENDING', 'ACTIVE');

comment on table md.customer_supplier_link is 'Liên kết bù trừ: một khách hàng và một nhà cung cấp là cùng một công ty (cùng mã số thuế gốc), để bù trừ 131/331 (mục 3, ADR 0008, ADR 0028)';
comment on column md.customer_supplier_link.tax_code is 'Mã số thuế gốc (10 chữ số đầu) chung của khách hàng và nhà cung cấp lúc đề nghị';
comment on column md.customer_supplier_link.effective_from is 'Ngày bắt đầu được bù trừ; chứng từ bù trừ có ngày trước ngày này bị từ chối';
comment on column md.customer_supplier_link.status is 'PENDING: chờ duyệt; ACTIVE: bù trừ được; INACTIVE: đã ngừng (cuối đường); CANCELLED: đề nghị đã hủy';
comment on column md.customer_supplier_link.approved_by is 'Người duyệt (khác người đề nghị); null khi chưa từng hiệu lực';

alter table md.customer_supplier_link enable row level security;
alter table md.customer_supplier_link force row level security;
create policy customer_supplier_link_tenant_isolation on md.customer_supplier_link
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke delete on md.customer_supplier_link from mep_app;
