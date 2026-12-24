-- Phiếu báo công đoạn (GĐ 3 lát 2, ADR 0054, thiết kế GĐ 3 mục 6) — module manufacturing, schema mfg.
-- mfg.operation_report/_line: mỗi phân xưởng, ngày, ca một phiếu; mỗi dòng một công đoạn của một lệnh và một nhân viên. Duyệt đủ cấp thì
-- cộng số đạt, số hỏng vào mfg.production_order_operation rồi POSTED; sai thì lập phiếu đảo.

create table mfg.operation_report (
    id               uuid          primary key,
    tenant_id        uuid          not null,
    org_unit_id      uuid          not null,          -- phân xưởng (md.org_unit loại WORKSHOP)
    doc_date         date          not null,          -- ngày làm: quyết định tháng của giờ công, sản lượng và tiền khoán
    doc_no           varchar(30),                     -- PBCD-<năm>-<6 chữ số>, cấp khi duyệt (ADR 0025)
    status           text          not null default 'DRAFT'
                     check (status in ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'POSTED')),
    reversal_of_id   uuid,                            -- phiếu báo bị đảo, nếu đây là phiếu đảo
    retention_class  varchar(4)    not null default 'R10' check (retention_class in ('R5', 'R10', 'PERM')),
    retention_until  date,
    content_hash     char(64),
    shift            varchar(20)   not null check (shift <> ''), -- ca làm việc, ví dụ 1, 2, HC
    note             text,
    version          bigint        not null,
    created_at       timestamptz   not null,
    created_by       uuid          not null,
    updated_at       timestamptz   not null,
    updated_by       uuid          not null,
    constraint operation_report_not_own_reversal_ck check (reversal_of_id is null or reversal_of_id <> id),
    constraint operation_report_tenant_id_uq unique (tenant_id, id),
    constraint operation_report_reversal_fk foreign key (tenant_id, reversal_of_id) references mfg.operation_report (tenant_id, id)
);

create unique index operation_report_doc_no_uq on mfg.operation_report (tenant_id, doc_no) where doc_no is not null;
-- Không phải index một phần: vừa phục vụ khóa ngoại, vừa chặn hai phiếu đảo cho một phiếu (null không trùng nhau).
create unique index operation_report_reversal_uq on mfg.operation_report (tenant_id, reversal_of_id);
create index operation_report_date_idx on mfg.operation_report (tenant_id, doc_date);

alter table mfg.operation_report enable row level security;
alter table mfg.operation_report force row level security;
create policy operation_report_tenant_isolation on mfg.operation_report
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create trigger operation_report_forbid_delete before delete on mfg.operation_report
    for each row execute function plt.forbid_delete_unless_draft();
create trigger operation_report_forbid_change_when_posted before update on mfg.operation_report
    for each row execute function plt.forbid_change_when_posted();
create trigger operation_report_forbid_status_regression before update on mfg.operation_report
    for each row execute function plt.forbid_status_regression();

comment on table mfg.operation_report is 'Phiếu báo công đoạn OPERATION_REPORT (PBCD) của một phân xưởng, ngày, ca: giờ máy, giờ công, số đạt, số hỏng theo công đoạn và nhân viên; nguồn chung của giá thành và lương khoán (ADR 0054)';

create table mfg.operation_report_line (
    id                            uuid          primary key,
    tenant_id                     uuid          not null,
    operation_report_id           uuid          not null,
    line_no                       integer       not null check (line_no > 0),
    production_order_id           uuid          not null,
    production_order_operation_id uuid          not null,
    employee_id                   uuid          not null,  -- id của hr.employee: người làm
    machine_hours                 numeric(19,4) not null check (machine_hours >= 0),
    labor_hours                   numeric(19,4) not null check (labor_hours >= 0),
    good_quantity                 numeric(19,4) not null check (good_quantity >= 0),     -- số đạt, đơn vị cơ sở
    rejected_quantity             numeric(19,4) not null check (rejected_quantity >= 0), -- số hỏng, đơn vị cơ sở
    piece_rate                    numeric(19,4) not null check (piece_rate >= 0),        -- đơn giá khoán chép từ công đoạn lúc lập
    piece_amount                  numeric(19,0) not null check (piece_amount >= 0),      -- tiền khoán = số đạt × đơn giá, làm tròn VND
    version                       bigint        not null,
    created_at                    timestamptz   not null,
    created_by                    uuid          not null,
    updated_at                    timestamptz   not null,
    updated_by                    uuid          not null,
    constraint operation_report_line_not_empty_ck check (machine_hours + labor_hours + good_quantity + rejected_quantity > 0),
    constraint operation_report_line_report_fk foreign key (tenant_id, operation_report_id)
        references mfg.operation_report (tenant_id, id),
    -- Khóa ngoại ghép giữ lệnh và công đoạn khớp nhau.
    constraint operation_report_line_operation_fk foreign key (tenant_id, production_order_id, production_order_operation_id)
        references mfg.production_order_operation (tenant_id, production_order_id, id)
);

create unique index operation_report_line_no_uq on mfg.operation_report_line (tenant_id, operation_report_id, line_no);
create index operation_report_line_operation_idx on mfg.operation_report_line (tenant_id, production_order_id, production_order_operation_id);
create index operation_report_line_employee_idx on mfg.operation_report_line (tenant_id, employee_id);

alter table mfg.operation_report_line enable row level security;
alter table mfg.operation_report_line force row level security;
create policy operation_report_line_tenant_isolation on mfg.operation_report_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create trigger operation_report_line_forbid_change_when_header_posted
    before insert or update or delete on mfg.operation_report_line
    for each row execute function plt.forbid_line_change_when_header_posted('mfg.operation_report', 'operation_report_id');

comment on table mfg.operation_report_line is 'Dòng phiếu báo công đoạn: một công đoạn của một lệnh, một nhân viên; dòng của phiếu đảo mang đúng số của phiếu gốc và được trừ lại';
