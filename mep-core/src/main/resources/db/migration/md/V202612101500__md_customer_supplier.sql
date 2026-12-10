-- Dữ liệu chủ lát 2 (ADR 0028): khách hàng và nhà cung cấp, hai bảng riêng (mục 3, ADR 0008) — module masterdata, schema md.
-- Quy ước: docs/adr/0005-schema-va-flyway-theo-module.md và docs/db/quy-uoc.md. Luôn ghi rõ schema; không khóa ngoại chéo schema.
--
-- Khác lát 1: tạo mới ở DRAFT, người khác người tạo duyệt thì thành ACTIVE (approved_by, approved_at); ngừng dùng là INACTIVE
-- (không xóa cứng, mục 12, nên mep_app bị thu quyền delete). Mã (code) không đổi sau khi tạo. Quy tắc "người duyệt khác người
-- tạo và khác người sửa cuối" kiểm ở service; ở đây giữ phần database tự bảo đảm được (trạng thái khớp dấu vết duyệt, người duyệt
-- khác người tạo, mã và mã số thuế duy nhất trong tenant). Bảng giá của khách hàng thêm cùng bảng giá (GĐ 2); tài khoản ngân hàng
-- và liên kết bù trừ ở lát sau. Quyền masterdata.customer:* và masterdata.supplier:* thêm ở migration của plt cùng đợt.

-- ---------------------------------------------------------------- md.customer

create table md.customer (
    id                 uuid          primary key,       -- UUID v7 do ứng dụng sinh, không default (ADR 0010)
    tenant_id          uuid          not null,
    code               varchar(50)   not null,
    name               varchar(200)  not null,
    tax_code           varchar(20),                     -- mã số thuế đã bỏ khoảng trắng: 10 chữ số hoặc 10 chữ số-3 chữ số
    address            varchar(500),
    credit_limit       numeric(19,0) not null,          -- hạn mức công nợ phải thu (VND, scale 0); 0 là không cho nợ
    payment_term_days  integer       not null,          -- điều khoản thu tiền: số ngày từ ngày hóa đơn
    status             text          not null,          -- DRAFT | ACTIVE | INACTIVE
    approved_by        uuid,                            -- người duyệt; null khi còn DRAFT
    approved_at        timestamptz,
    draft_editors      uuid[]        not null,          -- người đã tạo hoặc sửa khi còn DRAFT: không ai trong số họ được duyệt
    version            bigint        not null,
    created_at         timestamptz   not null,
    created_by         uuid          not null,
    updated_at         timestamptz   not null,
    updated_by         uuid          not null,
    constraint customer_status_ck check (status in ('DRAFT', 'ACTIVE', 'INACTIVE')),
    constraint customer_code_ck check (code ~ '^[A-Za-z0-9][A-Za-z0-9._-]*$'),
    constraint customer_tax_code_ck check (tax_code is null or tax_code ~ '^[0-9]{10}(-[0-9]{3})?$'),
    constraint customer_credit_limit_ck check (credit_limit >= 0),
    constraint customer_payment_term_ck check (payment_term_days between 0 and 365),
    constraint customer_approval_ck check ((status = 'DRAFT') = (approved_by is null) and (approved_by is null) = (approved_at is null)),
    constraint customer_approver_not_creator_ck check (approved_by is null or approved_by <> created_by),
    constraint customer_approver_not_editor_ck check (approved_by is null or not (approved_by = any (draft_editors))),
    constraint customer_tenant_id_uq unique (tenant_id, id)
);

create unique index customer_code_uq on md.customer (tenant_id, lower(code));
create unique index customer_tax_code_uq on md.customer (tenant_id, tax_code) where tax_code is not null;
create index customer_status_idx on md.customer (tenant_id, status);

comment on table md.customer is 'Khách hàng của tenant (hai bảng riêng với nhà cung cấp, ADR 0008); tạo ở DRAFT, người khác người tạo duyệt thì ACTIVE (ADR 0028)';
comment on column md.customer.code is 'Mã khách hàng, duy nhất trong tenant không phân biệt hoa thường, không đổi sau khi tạo';
comment on column md.customer.tax_code is 'Mã số thuế đã chuẩn hóa (bỏ khoảng trắng), duy nhất trong tenant khi có; cơ sở gợi ý liên kết bù trừ với nhà cung cấp';
comment on column md.customer.credit_limit is 'Hạn mức công nợ phải thu, VND scale 0; sales đọc để kiểm hạn mức (GĐ 2)';
comment on column md.customer.payment_term_days is 'Điều khoản thu tiền: số ngày kể từ ngày hóa đơn đến hạn thu';
comment on column md.customer.status is 'DRAFT: chờ duyệt, chưa dùng được ở chứng từ; ACTIVE: dùng được; INACTIVE: ngừng dùng, vẫn đọc được';
comment on column md.customer.approved_by is 'Người duyệt khách hàng (khác người tạo); null khi còn DRAFT';

alter table md.customer enable row level security;
alter table md.customer force row level security;
create policy customer_tenant_isolation on md.customer
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke delete on md.customer from mep_app;

-- ---------------------------------------------------------------- md.supplier

create table md.supplier (
    id                 uuid          primary key,
    tenant_id          uuid          not null,
    code               varchar(50)   not null,
    name               varchar(200)  not null,
    tax_code           varchar(20),
    address            varchar(500),
    payment_term_days  integer       not null,          -- điều khoản trả tiền: số ngày từ ngày hóa đơn mua vào
    rating             smallint,                        -- đánh giá nhà cung cấp 1 (kém) đến 5 (tốt); null khi chưa đánh giá
    status             text          not null,          -- DRAFT | ACTIVE | INACTIVE
    approved_by        uuid,
    approved_at        timestamptz,
    draft_editors      uuid[]        not null,          -- người đã tạo hoặc sửa khi còn DRAFT: không ai trong số họ được duyệt
    version            bigint        not null,
    created_at         timestamptz   not null,
    created_by         uuid          not null,
    updated_at         timestamptz   not null,
    updated_by         uuid          not null,
    constraint supplier_status_ck check (status in ('DRAFT', 'ACTIVE', 'INACTIVE')),
    constraint supplier_code_ck check (code ~ '^[A-Za-z0-9][A-Za-z0-9._-]*$'),
    constraint supplier_tax_code_ck check (tax_code is null or tax_code ~ '^[0-9]{10}(-[0-9]{3})?$'),
    constraint supplier_payment_term_ck check (payment_term_days between 0 and 365),
    constraint supplier_rating_ck check (rating is null or rating between 1 and 5),
    constraint supplier_approval_ck check ((status = 'DRAFT') = (approved_by is null) and (approved_by is null) = (approved_at is null)),
    constraint supplier_approver_not_creator_ck check (approved_by is null or approved_by <> created_by),
    constraint supplier_approver_not_editor_ck check (approved_by is null or not (approved_by = any (draft_editors))),
    constraint supplier_tenant_id_uq unique (tenant_id, id)
);

create unique index supplier_code_uq on md.supplier (tenant_id, lower(code));
create unique index supplier_tax_code_uq on md.supplier (tenant_id, tax_code) where tax_code is not null;
create index supplier_status_idx on md.supplier (tenant_id, status);

comment on table md.supplier is 'Nhà cung cấp của tenant (hai bảng riêng với khách hàng, ADR 0008); tạo ở DRAFT, người khác người tạo duyệt thì ACTIVE (ADR 0028)';
comment on column md.supplier.code is 'Mã nhà cung cấp, duy nhất trong tenant không phân biệt hoa thường, không đổi sau khi tạo';
comment on column md.supplier.tax_code is 'Mã số thuế đã chuẩn hóa (bỏ khoảng trắng), duy nhất trong tenant khi có; cơ sở gợi ý liên kết bù trừ với khách hàng';
comment on column md.supplier.payment_term_days is 'Điều khoản trả tiền: số ngày kể từ ngày hóa đơn đến hạn trả';
comment on column md.supplier.rating is 'Đánh giá nhà cung cấp từ 1 (kém) đến 5 (tốt); null khi chưa đánh giá';
comment on column md.supplier.status is 'DRAFT: chờ duyệt, chưa dùng được ở chứng từ; ACTIVE: dùng được; INACTIVE: ngừng dùng, vẫn đọc được';
comment on column md.supplier.approved_by is 'Người duyệt nhà cung cấp (khác người tạo); null khi còn DRAFT';

alter table md.supplier enable row level security;
alter table md.supplier force row level security;
create policy supplier_tenant_isolation on md.supplier
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke delete on md.supplier from mep_app;
