-- Tài sản cố định và khấu hao (ADR 0038, lát 1 của việc "Thuế GTGT, TSCĐ và khấu hao…" của GĐ 1) — module accounting, schema acc.
-- Quy ước: docs/adr/0005-schema-va-flyway-theo-module.md và docs/db/quy-uoc.md. Luôn ghi rõ schema; không khóa ngoại chéo schema.
--
-- Bốn bảng:
--   fixed_asset            thẻ TSCĐ (khấu hao đường thẳng theo tháng); sinh ra khi duyệt chứng từ ghi tăng (hoặc nhập số dư đầu kỳ, làm sau)
--   asset_acquisition      chứng từ ghi tăng TSCĐ FA-ACQ: duyệt đủ cấp thì ghi Nợ 211 (và 133) / Có 331 và tạo thẻ
--   depreciation_run       chứng từ chạy khấu hao ACC-DEP của một kỳ: duyệt đủ cấp thì ghi Nợ chi phí / Có 214 và cộng hao mòn lũy kế vào thẻ
--   depreciation_run_line  dòng của chứng từ chạy khấu hao: mỗi thẻ một dòng, kèm hao mòn lũy kế trước lần chạy để chống chạy trùng

create table acc.fixed_asset (
    id                       uuid          primary key,       -- UUID v7 do ứng dụng sinh, không default (ADR 0010)
    tenant_id                uuid          not null,
    code                     varchar(30)   not null,          -- mã thẻ, không đổi sau khi tạo; duy nhất trong tenant, không phân biệt hoa thường
    name                     varchar(200)  not null,
    org_unit_id              uuid          not null,          -- bộ phận sử dụng; id của md.org_unit, không khóa ngoại
    asset_account            varchar(20)   not null,          -- tài khoản nguyên giá (211…, 213…), chép lúc tạo
    accumulated_account      varchar(20)   not null,          -- tài khoản hao mòn lũy kế (214…)
    expense_account          varchar(20)   not null,          -- tài khoản chi phí khấu hao (627…, 641…, 642…)
    original_cost            numeric(19,0) not null,          -- nguyên giá (VND)
    accumulated_depreciation numeric(19,0) not null,          -- hao mòn lũy kế đã ghi sổ (VND); chỉ DepreciationRun và số dư đầu kỳ đổi nó
    useful_life_months       integer       not null,          -- số tháng sử dụng
    in_service_date          date          not null,          -- ngày đưa vào sử dụng
    depreciation_start       date          not null,          -- ngày đầu tháng bắt đầu khấu hao (tháng sau tháng đưa vào sử dụng)
    acquisition_id           uuid,                            -- chứng từ ghi tăng sinh ra thẻ; null với thẻ nhập số dư đầu kỳ
    version                  bigint        not null,          -- khóa lạc quan (@Version)
    created_at               timestamptz   not null,
    created_by               uuid          not null,
    updated_at               timestamptz   not null,
    updated_by               uuid          not null,
    constraint fixed_asset_cost_ck check (original_cost > 0),
    constraint fixed_asset_accumulated_ck check (accumulated_depreciation >= 0 and accumulated_depreciation <= original_cost),
    constraint fixed_asset_life_ck check (useful_life_months between 1 and 1200),
    constraint fixed_asset_start_ck check (depreciation_start = date_trunc('month', depreciation_start)::date),
    constraint fixed_asset_tenant_id_uq unique (tenant_id, id)
);

create unique index fixed_asset_code_uq on acc.fixed_asset (tenant_id, lower(code));
-- Không phải index một phần: phục vụ khóa ngoại và chặn hai thẻ cho một chứng từ ghi tăng (null không trùng nhau).
create unique index fixed_asset_acquisition_uq on acc.fixed_asset (tenant_id, acquisition_id);
create index fixed_asset_org_unit_idx on acc.fixed_asset (tenant_id, org_unit_id);

alter table acc.fixed_asset enable row level security;
alter table acc.fixed_asset force row level security;
create policy fixed_asset_tenant_isolation on acc.fixed_asset
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- Không xóa cứng dữ liệu kế toán (mục 12).
revoke delete on acc.fixed_asset from mep_app;

comment on table acc.fixed_asset is 'Thẻ tài sản cố định: nguyên giá, hao mòn lũy kế đã ghi sổ, số tháng sử dụng và ba tài khoản sổ cái; khấu hao đường thẳng theo tháng (ADR 0038)';
comment on column acc.fixed_asset.accumulated_depreciation is 'Hao mòn lũy kế đã ghi sổ; DepreciationRun cộng khi duyệt và trừ khi duyệt phiếu đảo; không vượt nguyên giá';
comment on column acc.fixed_asset.depreciation_start is 'Ngày đầu tháng bắt đầu khấu hao: tháng sau tháng đưa vào sử dụng';

create table acc.asset_acquisition (
    id                  uuid          primary key,
    tenant_id           uuid          not null,
    org_unit_id         uuid          not null,          -- pháp nhân/chi nhánh lập chứng từ; id của md.org_unit, không khóa ngoại
    doc_date            date          not null,          -- ngày chứng từ = ngày hạch toán: quyết định kỳ kế toán
    doc_no              varchar(30),                     -- TSCD-<năm>-<6 chữ số>, cấp KHI DUYỆT (ADR 0025); null khi còn nháp
    status              text          not null default 'DRAFT'
                        check (status in ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'POSTED')),
    reversal_of_id      uuid,                            -- không dùng ở lát này (chưa có phiếu đảo ghi tăng); giữ cột theo khung chứng từ
    retention_class     varchar(4)    not null default 'R10' check (retention_class in ('R5', 'R10', 'PERM')),
    retention_until     date,
    content_hash        char(64),
    supplier_id         uuid          not null,          -- id của md.supplier, không khóa ngoại
    invoice_no          varchar(50),
    invoice_date        date,
    asset_code          varchar(30)   not null,          -- mã thẻ sẽ tạo khi ghi sổ
    asset_name          varchar(200)  not null,
    asset_org_unit_id   uuid          not null,          -- bộ phận sử dụng tài sản
    asset_account       varchar(20)   not null,
    accumulated_account varchar(20)   not null,
    expense_account     varchar(20)   not null,
    vat_account         varchar(20),                     -- tài khoản thuế GTGT được khấu trừ; bắt buộc khi vat_amount > 0
    cost                numeric(19,0) not null,          -- nguyên giá chưa thuế
    vat_amount          numeric(19,0) not null default 0,
    useful_life_months  integer       not null,
    in_service_date     date          not null,
    description         text          not null,
    version             bigint        not null,
    created_at          timestamptz   not null,
    created_by          uuid          not null,
    updated_at          timestamptz   not null,
    updated_by          uuid          not null,
    constraint asset_acquisition_cost_ck check (cost > 0),
    constraint asset_acquisition_vat_ck check (vat_amount >= 0 and (vat_amount = 0 or vat_account is not null)),
    constraint asset_acquisition_life_ck check (useful_life_months between 1 and 1200),
    constraint asset_acquisition_invoice_ck check (invoice_date is null or invoice_no is not null),
    constraint asset_acquisition_no_reversal_ck check (reversal_of_id is null),
    constraint asset_acquisition_tenant_id_uq unique (tenant_id, id)
);

create unique index asset_acquisition_doc_no_uq on acc.asset_acquisition (tenant_id, doc_no) where doc_no is not null;
create index asset_acquisition_date_idx on acc.asset_acquisition (tenant_id, doc_date);
create index asset_acquisition_supplier_idx on acc.asset_acquisition (tenant_id, supplier_id);

alter table acc.asset_acquisition enable row level security;
alter table acc.asset_acquisition force row level security;
create policy asset_acquisition_tenant_isolation on acc.asset_acquisition
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create trigger asset_acquisition_forbid_delete before delete on acc.asset_acquisition
    for each row execute function plt.forbid_delete_unless_draft();
create trigger asset_acquisition_forbid_change_when_posted before update on acc.asset_acquisition
    for each row execute function plt.forbid_change_when_posted();
create trigger asset_acquisition_forbid_status_regression before update on acc.asset_acquisition
    for each row execute function plt.forbid_status_regression();

comment on table acc.asset_acquisition is 'Chứng từ ghi tăng TSCĐ FA-ACQ (một chứng từ một thẻ): duyệt đủ cấp thì ghi Nợ nguyên giá (và thuế GTGT) / Có 331 và tạo thẻ TSCĐ (ADR 0038)';
comment on column acc.asset_acquisition.vat_account is 'Tài khoản thuế GTGT được khấu trừ (ví dụ 1332 của TSCĐ); bắt buộc khi vat_amount > 0';
comment on column acc.asset_acquisition.reversal_of_id is 'Chưa dùng: lát này chưa có phiếu đảo ghi tăng (thanh lý, FA-DISP, làm sau)';

alter table acc.fixed_asset add constraint fixed_asset_acquisition_fk
    foreign key (tenant_id, acquisition_id) references acc.asset_acquisition (tenant_id, id);

create table acc.depreciation_run (
    id              uuid          primary key,
    tenant_id       uuid          not null,
    org_unit_id     uuid          not null,          -- pháp nhân/chi nhánh lập chứng từ; id của md.org_unit, không khóa ngoại
    doc_date        date          not null,          -- ngày hạch toán: ngày cuối tháng của kỳ (phiếu đảo: ngày đảo)
    doc_no          varchar(30),                     -- KH-<năm>-<6 chữ số>, cấp KHI DUYỆT (ADR 0025); null khi còn nháp
    status          text          not null default 'DRAFT'
                    check (status in ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'POSTED')),
    reversal_of_id  uuid,                            -- chứng từ khấu hao bị đảo, nếu đây là phiếu đảo
    retention_class varchar(4)    not null default 'R10' check (retention_class in ('R5', 'R10', 'PERM')),
    retention_until date,
    content_hash    char(64),
    period_year     integer       not null,
    period_month    integer       not null,
    total_amount    numeric(19,0) not null,          -- tổng khấu hao của các dòng
    description     text          not null,
    version         bigint        not null,
    created_at      timestamptz   not null,
    created_by      uuid          not null,
    updated_at      timestamptz   not null,
    updated_by      uuid          not null,
    constraint depreciation_run_month_ck check (period_month between 1 and 12 and period_year between 2000 and 2999),
    constraint depreciation_run_total_ck check (total_amount >= 0),
    constraint depreciation_run_date_ck check (
        reversal_of_id is not null
        or doc_date = ((make_date(period_year, period_month, 1) + interval '1 month')::date - 1)),
    constraint depreciation_run_not_own_reversal_ck check (reversal_of_id is null or reversal_of_id <> id),
    constraint depreciation_run_tenant_id_uq unique (tenant_id, id),
    constraint depreciation_run_reversal_fk foreign key (tenant_id, reversal_of_id) references acc.depreciation_run (tenant_id, id)
);

create unique index depreciation_run_doc_no_uq on acc.depreciation_run (tenant_id, doc_no) where doc_no is not null;
-- Không phải index một phần: vừa phục vụ khóa ngoại, vừa chặn hai phiếu đảo cho một chứng từ (null không trùng nhau).
create unique index depreciation_run_reversal_uq on acc.depreciation_run (tenant_id, reversal_of_id);
create index depreciation_run_period_idx on acc.depreciation_run (tenant_id, period_year, period_month);
create index depreciation_run_date_idx on acc.depreciation_run (tenant_id, doc_date);

alter table acc.depreciation_run enable row level security;
alter table acc.depreciation_run force row level security;
create policy depreciation_run_tenant_isolation on acc.depreciation_run
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create trigger depreciation_run_forbid_delete before delete on acc.depreciation_run
    for each row execute function plt.forbid_delete_unless_draft();
create trigger depreciation_run_forbid_change_when_posted before update on acc.depreciation_run
    for each row execute function plt.forbid_change_when_posted();
create trigger depreciation_run_forbid_status_regression before update on acc.depreciation_run
    for each row execute function plt.forbid_status_regression();

comment on table acc.depreciation_run is 'Chứng từ chạy khấu hao ACC-DEP của một tháng: dòng do hệ thống tính từ thẻ TSCĐ; duyệt đủ cấp thì ghi Nợ chi phí / Có 214 và cộng hao mòn lũy kế vào thẻ (ADR 0038)';
comment on column acc.depreciation_run.reversal_of_id is 'Chứng từ khấu hao bị đảo; duy nhất nên mỗi chứng từ có tối đa một phiếu đảo (kể cả phiếu đảo còn nháp)';

create table acc.depreciation_run_line (
    id                  uuid          primary key,
    tenant_id           uuid          not null,
    depreciation_run_id uuid          not null,
    line_no             integer       not null,
    fixed_asset_id      uuid          not null,
    amount              numeric(19,0) not null,          -- khấu hao của thẻ trong tháng
    accumulated_before  numeric(19,0) not null,          -- hao mòn lũy kế của thẻ lúc tính; duyệt chỉ qua khi thẻ vẫn đúng số này (chống chạy trùng, sai thứ tự)
    expense_account     varchar(20)   not null,          -- chép từ thẻ lúc tính
    accumulated_account varchar(20)   not null,
    org_unit_id         uuid          not null,          -- bộ phận sử dụng của thẻ lúc tính
    version             bigint        not null,
    created_at          timestamptz   not null,
    created_by          uuid          not null,
    updated_at          timestamptz   not null,
    updated_by          uuid          not null,
    constraint depreciation_run_line_amount_ck check (amount > 0),
    constraint depreciation_run_line_before_ck check (accumulated_before >= 0),
    constraint depreciation_run_line_line_no_ck check (line_no > 0),
    constraint depreciation_run_line_run_fk
        foreign key (tenant_id, depreciation_run_id) references acc.depreciation_run (tenant_id, id),
    constraint depreciation_run_line_asset_fk
        foreign key (tenant_id, fixed_asset_id) references acc.fixed_asset (tenant_id, id)
);

create unique index depreciation_run_line_run_no_uq on acc.depreciation_run_line (tenant_id, depreciation_run_id, line_no);
create index depreciation_run_line_asset_idx on acc.depreciation_run_line (tenant_id, fixed_asset_id);

alter table acc.depreciation_run_line enable row level security;
alter table acc.depreciation_run_line force row level security;
create policy depreciation_run_line_tenant_isolation on acc.depreciation_run_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- Đầu đã ghi sổ thì dòng không thêm, không sửa, không xóa (MEP02).
create trigger depreciation_run_line_forbid_change_when_header_posted
    before insert or update or delete on acc.depreciation_run_line
    for each row execute function plt.forbid_line_change_when_header_posted('acc.depreciation_run', 'depreciation_run_id');

comment on table acc.depreciation_run_line is 'Dòng của chứng từ chạy khấu hao: khấu hao của một thẻ TSCĐ trong tháng và hao mòn lũy kế của thẻ lúc tính (ADR 0038)';
