-- Đề nghị sửa tên, mã số thuế của khách hàng, nhà cung cấp đã duyệt (đợt bổ sung lát 3, TK-153) và lúc đổi tài khoản nhận tiền của khách hàng.
-- Module masterdata, schema md. Quy ước: docs/db/quy-uoc.md.
--
-- Cùng khuôn với md.customer_credit_limit_change (ADR 0050): người khác người đề nghị duyệt hoặc từ chối, mỗi đối tác tối đa một đề nghị PENDING,
-- không phải chứng từ, không xóa cứng. Tên và mã số thuế cũ giữ lại ở đây để biết hóa đơn đã phát hành trước đó ghi gì.

create table md.partner_identity_change (
    id                uuid         primary key,       -- UUID v7 do ứng dụng sinh, không default (ADR 0010)
    tenant_id         uuid         not null,
    customer_id       uuid,                           -- đúng một trong hai cột có giá trị
    supplier_id       uuid,
    previous_name     varchar(200) not null,          -- thông tin lúc đề nghị; duyệt khi đã khác thì xung đột
    previous_tax_code varchar(20),
    requested_name    varchar(200) not null,
    requested_tax_code varchar(20),
    reason            varchar(500) not null,
    status            text         not null,          -- PENDING | APPROVED | REJECTED | CANCELLED
    decided_by        uuid,
    decided_at        timestamptz,
    decision_note     varchar(500),
    version           bigint       not null,
    created_at        timestamptz  not null,
    created_by        uuid         not null,          -- người đề nghị
    updated_at        timestamptz  not null,
    updated_by        uuid         not null,
    constraint partner_identity_change_partner_ck check (num_nonnulls(customer_id, supplier_id) = 1),
    constraint partner_identity_change_status_ck check (status in ('PENDING', 'APPROVED', 'REJECTED', 'CANCELLED')),
    constraint partner_identity_change_differs_ck check (
        requested_name <> previous_name or requested_tax_code is distinct from previous_tax_code),
    constraint partner_identity_change_decision_ck check (
        (decided_by is null) = (status = 'PENDING') and (decided_by is null) = (decided_at is null)),
    constraint partner_identity_change_decider_ck check (status = 'CANCELLED' or decided_by is null or decided_by <> created_by),
    constraint partner_identity_change_reject_note_ck check (status <> 'REJECTED' or decision_note is not null),
    constraint partner_identity_change_customer_fk foreign key (tenant_id, customer_id) references md.customer (tenant_id, id),
    constraint partner_identity_change_supplier_fk foreign key (tenant_id, supplier_id) references md.supplier (tenant_id, id),
    constraint partner_identity_change_tenant_id_uq unique (tenant_id, id)
);

create index partner_identity_change_customer_idx on md.partner_identity_change (tenant_id, customer_id);
create index partner_identity_change_supplier_idx on md.partner_identity_change (tenant_id, supplier_id);
create unique index partner_identity_change_customer_pending_uq on md.partner_identity_change (tenant_id, customer_id)
    where status = 'PENDING' and customer_id is not null;
create unique index partner_identity_change_supplier_pending_uq on md.partner_identity_change (tenant_id, supplier_id)
    where status = 'PENDING' and supplier_id is not null;

comment on table md.partner_identity_change is 'Đề nghị sửa tên, mã số thuế của khách hàng hoặc nhà cung cấp đã duyệt, chờ người khác duyệt';
comment on column md.partner_identity_change.previous_name is 'Tên lúc đề nghị; lúc duyệt phải còn đúng tên này';
comment on column md.partner_identity_change.status is 'PENDING: chờ duyệt; APPROVED: đã đổi; REJECTED: bị từ chối; CANCELLED: người đề nghị hủy';

alter table md.partner_identity_change enable row level security;
alter table md.partner_identity_change force row level security;
create policy partner_identity_change_tenant_isolation on md.partner_identity_change
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke delete on md.partner_identity_change from mep_app;

-- Phiếu chi trả tiền khách dùng quy tắc 7 ngày của tài khoản mới đổi (mục 10.3) nên cần biết lúc đổi, như tài khoản nhà cung cấp.
alter table md.customer_bank_account add column details_changed_at timestamptz; -- trống: tài khoản có từ trước, hiểu là updated_at
comment on column md.customer_bank_account.details_changed_at is 'Lúc thêm hoặc đổi ngân hàng, số tài khoản, chủ tài khoản; trống thì lấy updated_at';
comment on table md.customer_bank_account is 'Tài khoản ngân hàng của khách hàng, nơi nhận tiền doanh nghiệp trả lại (ADR 0036, 0069); không xóa, ngừng dùng bằng status';
