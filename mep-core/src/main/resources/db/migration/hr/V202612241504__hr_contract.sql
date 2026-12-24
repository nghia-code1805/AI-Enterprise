-- Hợp đồng lao động và phụ lục (GĐ 4 lát 0, thiết kế GĐ 4 mục 3, ADR 0056): chứng từ dừng ở APPROVED, không sinh bút toán.

create table hr.contract (
    id                     uuid          primary key,
    tenant_id              uuid          not null,
    org_unit_id            uuid          not null,           -- pháp nhân ký hợp đồng
    doc_date               date          not null,           -- ngày ký
    doc_no                 varchar(30),                      -- HDLD-<năm>-<6 chữ số>, cấp khi duyệt (ADR 0025)
    status                 text          not null default 'DRAFT'
                           check (status in ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'POSTED')),
    reversal_of_id         uuid,                             -- không dùng: sai thì lập phụ lục
    retention_class        varchar(4)    not null default 'R10' check (retention_class in ('R5', 'R10', 'PERM')),
    retention_until        date,
    content_hash           char(64),
    employee_id            uuid          not null,
    kind                   text          not null check (kind in ('NEW', 'AMENDMENT')),
    base_contract_id       uuid,                             -- hợp đồng gốc của phụ lục
    contract_type          text          not null check (contract_type in ('INDEFINITE', 'FIXED_TERM', 'PROBATION', 'SERVICE')),
    effective_from         date          not null,
    end_date               date,                             -- ngày cuối còn hiệu lực; trống: không xác định thời hạn
    wage_type              text          not null check (wage_type in ('TIME', 'PIECEWORK', 'MIXED')),
    wage                   numeric(19,0) not null check (wage > 0),  -- lương tháng theo hợp đồng
    tax_method             text          not null check (tax_method in ('PROGRESSIVE', 'FLAT', 'FLAT_COMMITTED', 'NON_RESIDENT')),
    social_insurance       boolean       not null,           -- đóng BHXH, TNLĐ-BNN
    health_insurance       boolean       not null,           -- đóng BHYT
    unemployment_insurance boolean       not null,           -- đóng BHTN
    version                bigint        not null,
    created_at             timestamptz   not null,
    created_by             uuid          not null,
    updated_at             timestamptz   not null,
    updated_by             uuid          not null,
    constraint contract_no_reversal_ck check (reversal_of_id is null),
    constraint contract_base_ck check ((kind = 'AMENDMENT') = (base_contract_id is not null)),
    constraint contract_period_ck check (end_date is null or end_date >= effective_from),
    constraint contract_tenant_id_uq unique (tenant_id, id),
    constraint contract_employee_fk foreign key (tenant_id, employee_id) references hr.employee (tenant_id, id),
    constraint contract_base_fk foreign key (tenant_id, base_contract_id) references hr.contract (tenant_id, id)
);

create unique index contract_doc_no_uq on hr.contract (tenant_id, doc_no) where doc_no is not null;
-- Điều khoản ở một ngày là bản đã duyệt có effective_from lớn nhất không sau ngày đó, nên hai bản đã duyệt không được trùng ngày.
create unique index contract_effective_uq on hr.contract (tenant_id, employee_id, effective_from) where status = 'APPROVED';
create index contract_employee_idx on hr.contract (tenant_id, employee_id, effective_from);
create index contract_base_idx on hr.contract (tenant_id, base_contract_id);
create index contract_date_idx on hr.contract (tenant_id, doc_date);

alter table hr.contract enable row level security;
alter table hr.contract force row level security;
create policy contract_tenant_isolation on hr.contract
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create trigger contract_forbid_delete before delete on hr.contract
    for each row execute function plt.forbid_delete_unless_draft();
create trigger contract_forbid_change_when_posted before update on hr.contract
    for each row execute function plt.forbid_change_when_posted();
create trigger contract_forbid_status_regression before update on hr.contract
    for each row execute function plt.forbid_status_regression();

revoke select on hr.contract from mep_readonly;

comment on table hr.contract is 'Hợp đồng lao động và phụ lục; phụ lục mang đủ mọi điều khoản; điều khoản ở một ngày là bản đã duyệt có effective_from lớn nhất không sau ngày đó (ADR 0056)';
