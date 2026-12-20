-- Khấu trừ thuế GTGT cuối tháng ACC-VAT (ADR 0040).
--   vat_deduction_run        chứng từ khấu trừ thuế GTGT của một tháng: duyệt đủ cấp thì ghi Nợ 33311 / Có 133
--   vat_deduction_run_line   dòng của chứng từ: mỗi dòng một cặp (tài khoản đầu ra, tài khoản đầu vào) và số tiền
-- Không có thẻ hay số lũy kế riêng: số khấu trừ tính từ số dư sổ cái lúc lập và kiểm lại lúc trình, duyệt.

create table acc.vat_deduction_run (
    id              uuid          primary key,
    tenant_id       uuid          not null,
    org_unit_id     uuid          not null,          -- pháp nhân/chi nhánh lập chứng từ; id của md.org_unit, không khóa ngoại
    doc_date        date          not null,          -- ngày hạch toán: ngày cuối tháng của kỳ (phiếu đảo: ngày đảo)
    doc_no          varchar(30),                     -- KTVAT-<năm>-<6 chữ số>, cấp KHI DUYỆT (ADR 0025); null khi còn nháp
    status          text          not null default 'DRAFT'
                    check (status in ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'POSTED')),
    reversal_of_id  uuid,                            -- chứng từ khấu trừ bị đảo, nếu đây là phiếu đảo
    retention_class varchar(4)    not null default 'R10' check (retention_class in ('R5', 'R10', 'PERM')),
    retention_until date,
    content_hash    char(64),
    period_year     integer       not null,
    period_month    integer       not null,
    total_amount    numeric(19,0) not null,          -- tổng số khấu trừ của các dòng
    description     text          not null,
    version         bigint        not null,
    created_at      timestamptz   not null,
    created_by      uuid          not null,
    updated_at      timestamptz   not null,
    updated_by      uuid          not null,
    constraint vat_deduction_run_month_ck check (period_month between 1 and 12 and period_year between 2000 and 2999),
    constraint vat_deduction_run_total_ck check (total_amount >= 0),
    constraint vat_deduction_run_date_ck check (
        reversal_of_id is not null
        or doc_date = ((make_date(period_year, period_month, 1) + interval '1 month')::date - 1)),
    constraint vat_deduction_run_not_own_reversal_ck check (reversal_of_id is null or reversal_of_id <> id),
    constraint vat_deduction_run_tenant_id_uq unique (tenant_id, id),
    constraint vat_deduction_run_reversal_fk foreign key (tenant_id, reversal_of_id) references acc.vat_deduction_run (tenant_id, id)
);

create unique index vat_deduction_run_doc_no_uq on acc.vat_deduction_run (tenant_id, doc_no) where doc_no is not null;
-- Không phải index một phần: vừa phục vụ khóa ngoại, vừa chặn hai phiếu đảo cho một chứng từ (null không trùng nhau).
create unique index vat_deduction_run_reversal_uq on acc.vat_deduction_run (tenant_id, reversal_of_id);
create index vat_deduction_run_period_idx on acc.vat_deduction_run (tenant_id, period_year, period_month);
create index vat_deduction_run_date_idx on acc.vat_deduction_run (tenant_id, doc_date);

alter table acc.vat_deduction_run enable row level security;
alter table acc.vat_deduction_run force row level security;
create policy vat_deduction_run_tenant_isolation on acc.vat_deduction_run
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create trigger vat_deduction_run_forbid_delete before delete on acc.vat_deduction_run
    for each row execute function plt.forbid_delete_unless_draft();
create trigger vat_deduction_run_forbid_change_when_posted before update on acc.vat_deduction_run
    for each row execute function plt.forbid_change_when_posted();
create trigger vat_deduction_run_forbid_status_regression before update on acc.vat_deduction_run
    for each row execute function plt.forbid_status_regression();

comment on table acc.vat_deduction_run is 'Chứng từ khấu trừ thuế GTGT ACC-VAT của một tháng: dòng do hệ thống tính từ số dư sổ cái; duyệt đủ cấp thì ghi Nợ 33311 / Có 133 (ADR 0040)';
comment on column acc.vat_deduction_run.reversal_of_id is 'Chứng từ khấu trừ bị đảo; duy nhất nên mỗi chứng từ có tối đa một phiếu đảo (kể cả phiếu đảo còn nháp)';

create table acc.vat_deduction_run_line (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    vat_deduction_run_id uuid          not null,
    line_no              integer       not null,
    output_account       varchar(20)   not null,          -- tài khoản thuế GTGT đầu ra (33311…) ghi Nợ
    input_account        varchar(20)   not null,          -- tài khoản thuế GTGT được khấu trừ (133…) ghi Có
    amount               numeric(19,0) not null,          -- số khấu trừ của cặp tài khoản
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint vat_deduction_run_line_amount_ck check (amount > 0),
    constraint vat_deduction_run_line_line_no_ck check (line_no > 0),
    constraint vat_deduction_run_line_run_fk
        foreign key (tenant_id, vat_deduction_run_id) references acc.vat_deduction_run (tenant_id, id)
);

create unique index vat_deduction_run_line_run_no_uq on acc.vat_deduction_run_line (tenant_id, vat_deduction_run_id, line_no);

alter table acc.vat_deduction_run_line enable row level security;
alter table acc.vat_deduction_run_line force row level security;
create policy vat_deduction_run_line_tenant_isolation on acc.vat_deduction_run_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- Đầu đã ghi sổ thì dòng không thêm, không sửa, không xóa (MEP02).
create trigger vat_deduction_run_line_forbid_change_when_header_posted
    before insert or update or delete on acc.vat_deduction_run_line
    for each row execute function plt.forbid_line_change_when_header_posted('acc.vat_deduction_run', 'vat_deduction_run_id');

comment on table acc.vat_deduction_run_line is 'Dòng của chứng từ khấu trừ thuế GTGT: một cặp tài khoản (Nợ 33311…, Có 133…) và số khấu trừ (ADR 0040)';
