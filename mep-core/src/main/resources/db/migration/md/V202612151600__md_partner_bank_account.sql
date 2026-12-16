-- Tài khoản ngân hàng của khách hàng và nhà cung cấp (ADR 0036) — module masterdata, schema md.
-- Quy ước: docs/adr/0005-schema-va-flyway-theo-module.md và docs/db/quy-uoc.md.
--
-- Tài khoản của nhà cung cấp là dữ liệu nhạy cảm (quyền masterdata.supplier-bank-account:read|update): nơi tiền trả đi, nên đổi
-- tài khoản là dấu hiệu gian lận quen thuộc. Cột details_changed_at ghi lúc thêm tài khoản hoặc đổi ngân hàng, số tài khoản,
-- chủ tài khoản (không đổi theo ngừng dùng/dùng lại): phiếu chi trả vào tài khoản mới đổi trong 7 ngày cần thêm một cấp duyệt (mục 10.3).

create table md.supplier_bank_account (
    id                 uuid         primary key,
    tenant_id          uuid         not null,
    supplier_id        uuid         not null,           -- id của md.supplier
    bank_name          varchar(200) not null,
    account_no         varchar(50)  not null,
    account_holder     varchar(200) not null,
    status             text         not null check (status in ('ACTIVE', 'INACTIVE')),
    details_changed_at timestamptz  not null,           -- lúc thêm hoặc đổi ngân hàng/số tài khoản/chủ tài khoản (ứng dụng đặt theo Clock)
    version            bigint       not null,
    created_at         timestamptz  not null,
    created_by         uuid         not null,
    updated_at         timestamptz  not null,
    updated_by         uuid         not null,
    constraint supplier_bank_account_tenant_id_uq unique (tenant_id, id),
    constraint supplier_bank_account_supplier_fk foreign key (tenant_id, supplier_id) references md.supplier (tenant_id, id)
);

create unique index supplier_bank_account_no_uq on md.supplier_bank_account (tenant_id, supplier_id, lower(account_no))
    where status = 'ACTIVE';
create index supplier_bank_account_supplier_ix on md.supplier_bank_account (tenant_id, supplier_id);

alter table md.supplier_bank_account enable row level security;
alter table md.supplier_bank_account force row level security;
create policy supplier_bank_account_tenant_isolation on md.supplier_bank_account
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke delete on md.supplier_bank_account from mep_app;

comment on table md.supplier_bank_account is 'Tài khoản ngân hàng của nhà cung cấp (nhạy cảm, ADR 0036); không xóa, ngừng dùng bằng status';
comment on column md.supplier_bank_account.details_changed_at is 'Lúc thêm hoặc đổi ngân hàng/số tài khoản/chủ tài khoản; phiếu chi trả vào tài khoản đổi trong 7 ngày cần thêm một cấp duyệt (mục 10.3)';

create table md.customer_bank_account (
    id             uuid         primary key,
    tenant_id      uuid         not null,
    customer_id    uuid         not null,               -- id của md.customer
    bank_name      varchar(200) not null,
    account_no     varchar(50)  not null,
    account_holder varchar(200) not null,
    status         text         not null check (status in ('ACTIVE', 'INACTIVE')),
    version        bigint       not null,
    created_at     timestamptz  not null,
    created_by     uuid         not null,
    updated_at     timestamptz  not null,
    updated_by     uuid         not null,
    constraint customer_bank_account_tenant_id_uq unique (tenant_id, id),
    constraint customer_bank_account_customer_fk foreign key (tenant_id, customer_id) references md.customer (tenant_id, id)
);

create unique index customer_bank_account_no_uq on md.customer_bank_account (tenant_id, customer_id, lower(account_no))
    where status = 'ACTIVE';
create index customer_bank_account_customer_ix on md.customer_bank_account (tenant_id, customer_id);

alter table md.customer_bank_account enable row level security;
alter table md.customer_bank_account force row level security;
create policy customer_bank_account_tenant_isolation on md.customer_bank_account
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke delete on md.customer_bank_account from mep_app;

comment on table md.customer_bank_account is 'Tài khoản ngân hàng của khách hàng (ADR 0036); không xóa, ngừng dùng bằng status';
