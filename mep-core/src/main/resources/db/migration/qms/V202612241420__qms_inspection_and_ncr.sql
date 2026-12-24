-- Chất lượng (GĐ 3 lát 5, ADR 0055, thiết kế GĐ 3 mục 8) — module quality, schema qms.
-- qms.inspection_plan, qms.inspection_plan_criterion: tiêu chuẩn kiểm tra theo mặt hàng và khâu, mỗi cặp một bản đang dùng.
-- qms.inspection, qms.inspection_result: phiếu kiểm tra (không phải chứng từ): nháp rồi kết luận, kết luận xong thì khóa.
-- qms.ncr: chứng từ xử lý hàng không phù hợp NCR; duyệt là quyết định, không sinh phiếu kho hay bút toán.

create table qms.inspection_plan (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    item_id              uuid          not null,           -- id của md.item
    stage                text          not null check (stage in ('IQC', 'IPQC', 'FQC')),
    version_no           integer       not null check (version_no > 0),
    sample_size          numeric(19,4) not null check (sample_size > 0), -- số mẫu tối thiểu, đơn vị cơ sở; lô nhỏ hơn thì kiểm cả lô
    status               text          not null check (status in ('DRAFT', 'ACTIVE', 'INACTIVE')),
    note                 varchar(500),
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint inspection_plan_tenant_id_uq unique (tenant_id, id),
    constraint inspection_plan_version_uq unique (tenant_id, item_id, stage, version_no)
);

create unique index inspection_plan_active_uq on qms.inspection_plan (tenant_id, item_id, stage) where status = 'ACTIVE';

alter table qms.inspection_plan enable row level security;
alter table qms.inspection_plan force row level security;
create policy inspection_plan_tenant_isolation on qms.inspection_plan
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

comment on table qms.inspection_plan is 'Tiêu chuẩn kiểm tra theo mặt hàng và khâu (IQC, IPQC, FQC); có bản đang dùng ở khâu IQC, FQC thì phiếu nhập phải có phiếu kiểm tra đã kết luận (ADR 0055)';

create table qms.inspection_plan_criterion (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    inspection_plan_id   uuid          not null,
    line_no              integer       not null check (line_no > 0),
    name                 varchar(200)  not null,
    kind                 text          not null check (kind in ('MEASURE', 'PASS_FAIL')),
    lower_limit          numeric(19,4),
    upper_limit          numeric(19,4),
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint inspection_plan_criterion_limits_ck check (
        case when kind = 'MEASURE' then (lower_limit is not null or upper_limit is not null)
                and (lower_limit is null or upper_limit is null or lower_limit <= upper_limit)
            else lower_limit is null and upper_limit is null end),
    constraint inspection_plan_criterion_tenant_id_uq unique (tenant_id, id),
    constraint inspection_plan_criterion_line_uq unique (tenant_id, inspection_plan_id, line_no),
    constraint inspection_plan_criterion_plan_fk foreign key (tenant_id, inspection_plan_id)
        references qms.inspection_plan (tenant_id, id)
);

alter table qms.inspection_plan_criterion enable row level security;
alter table qms.inspection_plan_criterion force row level security;
create policy inspection_plan_criterion_tenant_isolation on qms.inspection_plan_criterion
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

comment on table qms.inspection_plan_criterion is 'Chỉ tiêu của tiêu chuẩn kiểm tra: đo có ngưỡng dưới, trên hoặc đạt/không đạt';

create table qms.inspection (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    stage                text          not null check (stage in ('IQC', 'IPQC', 'FQC')),
    inspection_plan_id   uuid          not null,
    item_id              uuid          not null,           -- id của md.item
    uom_id               uuid          not null,           -- đơn vị của số đạt, không đạt: đơn vị của dòng phiếu nhập, IPQC là đơn vị cơ sở
    stock_move_id        uuid,                             -- id của inv.stock_move (IQC, FQC)
    stock_move_line_id   uuid,                             -- id của inv.stock_move_line
    production_order_id  uuid,                             -- id của mfg.production_order (IPQC)
    operation_id         uuid,                             -- id của mfg.production_order_operation
    inspected_on         date          not null,
    sample_size          numeric(19,4) not null check (sample_size > 0), -- chép từ tiêu chuẩn
    sampled_quantity     numeric(19,4) not null check (sampled_quantity >= 0), -- số mẫu đã kiểm, đơn vị cơ sở
    accepted_quantity    numeric(19,4) not null check (accepted_quantity >= 0),
    rejected_quantity    numeric(19,4) not null check (rejected_quantity >= 0),
    note                 varchar(500),
    status               text          not null check (status in ('DRAFT', 'CONCLUDED')),
    concluded_at         timestamptz,
    concluded_by         uuid,
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint inspection_source_ck check (
        case when stage = 'IPQC'
            then production_order_id is not null and operation_id is not null and stock_move_id is null and stock_move_line_id is null
            else production_order_id is null and operation_id is null and stock_move_id is not null and stock_move_line_id is not null
        end),
    constraint inspection_concluded_ck check (
        (status = 'CONCLUDED') = (concluded_at is not null) and (status = 'CONCLUDED') = (concluded_by is not null)
        and (status = 'DRAFT' or accepted_quantity + rejected_quantity > 0)),
    constraint inspection_tenant_id_uq unique (tenant_id, id),
    constraint inspection_plan_fk foreign key (tenant_id, inspection_plan_id) references qms.inspection_plan (tenant_id, id)
);

create unique index inspection_open_line_uq on qms.inspection (tenant_id, stock_move_line_id) where status = 'DRAFT';
create index inspection_line_idx on qms.inspection (tenant_id, stock_move_line_id);
create index inspection_move_idx on qms.inspection (tenant_id, stock_move_id);
create index inspection_order_idx on qms.inspection (tenant_id, production_order_id);
create index inspection_plan_idx on qms.inspection (tenant_id, inspection_plan_id);

alter table qms.inspection enable row level security;
alter table qms.inspection force row level security;
create policy inspection_tenant_isolation on qms.inspection
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

comment on table qms.inspection is 'Phiếu kiểm tra của một dòng phiếu nhập (IQC, FQC) hoặc một công đoạn của lệnh (IPQC); lần kết luận sau cùng của dòng là lần có hiệu lực';

create table qms.inspection_result (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    inspection_id        uuid          not null,
    line_no              integer       not null check (line_no > 0),
    name                 varchar(200)  not null,           -- chép từ chỉ tiêu của tiêu chuẩn, cùng loại và ngưỡng
    kind                 text          not null check (kind in ('MEASURE', 'PASS_FAIL')),
    lower_limit          numeric(19,4),
    upper_limit          numeric(19,4),
    measured_value       numeric(19,4),
    passed               boolean,                          -- trống khi chưa kiểm
    note                 varchar(500),
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint inspection_result_tenant_id_uq unique (tenant_id, id),
    constraint inspection_result_line_uq unique (tenant_id, inspection_id, line_no),
    constraint inspection_result_inspection_fk foreign key (tenant_id, inspection_id) references qms.inspection (tenant_id, id)
);

alter table qms.inspection_result enable row level security;
alter table qms.inspection_result force row level security;
create policy inspection_result_tenant_isolation on qms.inspection_result
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

comment on table qms.inspection_result is 'Kết quả từng chỉ tiêu của phiếu kiểm tra; chỉ tiêu đo thì hệ thống tự xét đạt theo ngưỡng';

create table qms.ncr (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    org_unit_id          uuid          not null,           -- bộ phận lập phiếu
    doc_date             date          not null,
    doc_no               varchar(30),                      -- NCR-<năm>-<6 chữ số>, cấp khi duyệt (ADR 0025)
    status               text          not null default 'DRAFT'
                         check (status in ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'POSTED')),
    reversal_of_id       uuid,                             -- không dùng: NCR không có phiếu đảo
    retention_class      varchar(4)    not null default 'R5' check (retention_class in ('R5', 'R10', 'PERM')),
    retention_until      date,
    content_hash         char(64),
    inspection_id        uuid,                             -- phiếu kiểm tra đã kết luận; trống khi phát hiện ngoài lần kiểm tra
    item_id              uuid          not null,           -- id của md.item
    uom_id               uuid          not null,           -- id của md.uom
    quantity             numeric(19,4) not null check (quantity > 0),
    defect               varchar(1000) not null,
    cause                varchar(1000),                    -- bắt buộc lúc trình
    disposition          text          not null
                         check (disposition in ('RETURN_TO_SUPPLIER', 'REWORK', 'SCRAP', 'ACCEPT_AS_IS')),
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint ncr_no_reversal_ck check (reversal_of_id is null),
    constraint ncr_cause_ck check (status = 'DRAFT' or cause is not null),
    constraint ncr_tenant_id_uq unique (tenant_id, id),
    constraint ncr_inspection_fk foreign key (tenant_id, inspection_id) references qms.inspection (tenant_id, id)
);

create unique index ncr_doc_no_uq on qms.ncr (tenant_id, doc_no) where doc_no is not null;
create index ncr_date_idx on qms.ncr (tenant_id, doc_date);
create index ncr_inspection_idx on qms.ncr (tenant_id, inspection_id);

alter table qms.ncr enable row level security;
alter table qms.ncr force row level security;
create policy ncr_tenant_isolation on qms.ncr
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create trigger ncr_forbid_delete before delete on qms.ncr
    for each row execute function plt.forbid_delete_unless_draft();
create trigger ncr_forbid_change_when_posted before update on qms.ncr
    for each row execute function plt.forbid_change_when_posted();
create trigger ncr_forbid_status_regression before update on qms.ncr
    for each row execute function plt.forbid_status_regression();

comment on table qms.ncr is 'Phiếu xử lý hàng không phù hợp NCR: người lập đề xuất cách xử lý, duyệt là quyết định; không sinh phiếu kho hay bút toán (ADR 0055)';
