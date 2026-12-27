-- Chứng từ thuế thu nhập doanh nghiệp (ADR 0071, đợt bổ sung lát 5b): thuế tính lũy kế từ đầu năm, bút toán ghi phần chênh so với các chứng từ đã ghi
-- sổ trong năm. Một năm có nhiều chứng từ đã ghi sổ, nhưng chỉ một chứng từ chưa ghi sổ.

create table acc.income_tax_run (
    id                    uuid          primary key,
    tenant_id             uuid          not null,
    org_unit_id           uuid          not null,          -- id của md.org_unit, không khóa ngoại
    doc_date              date          not null,          -- ngày hạch toán: ngày cuối quý, hoặc 31/12 với chứng từ năm (phiếu đảo cùng ngày)
    doc_no                varchar(30),                     -- TNDN-<năm>-<6 chữ số>, cấp KHI DUYỆT (ADR 0025); null khi còn nháp
    status                text          not null default 'DRAFT'
                          check (status in ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'POSTED')),
    reversal_of_id        uuid,                            -- chứng từ bị đảo, nếu đây là phiếu đảo
    retention_class       varchar(4)    not null default 'R10' check (retention_class in ('R5', 'R10', 'PERM')),
    retention_until       date,
    content_hash          char(64),
    fiscal_year           integer       not null,
    quarter               integer,                         -- 1–4; null là chứng từ năm
    expense_account       varchar(20)   not null,          -- 82111 hoặc tài khoản chi tiết của nó
    payable_account       varchar(20)   not null,          -- 3334 hoặc tài khoản chi tiết của nó
    ledger_profit         numeric(19,0) not null,          -- lợi nhuận trước thuế trên sổ cái từ 01/01 (chỉ tiêu 50 của B02)
    prior_profit          numeric(19,0) not null,          -- lợi nhuận trước ngày chuyển đổi, kế toán nhập khi bắt đầu dùng giữa năm
    prior_profit_reason   varchar(500),
    income_before_loss    numeric(19,0) not null,          -- thu nhập trước khi trừ lỗ các năm trước; âm là lỗ tính thuế
    loss_used             numeric(19,0) not null check (loss_used >= 0),
    taxable_income        numeric(19,0) not null check (taxable_income >= 0),
    previous_revenue      numeric(19,0),                   -- doanh thu năm trước trên sổ; null khi sổ không đủ năm
    suggested_rate        numeric(5,2),                    -- thuế suất gợi ý; null khi không gợi ý được
    tax_rate              numeric(5,2)  not null check (tax_rate > 0 and tax_rate <= 100),
    rate_reason           varchar(500),
    reduction_percent     numeric(5,2)  not null check (reduction_percent between 0 and 100),
    reduction_reason      varchar(500),
    cumulative_tax        numeric(19,0) not null check (cumulative_tax >= 0), -- thuế của cả đoạn từ 01/01 tới ngày chứng từ
    booked_tax            numeric(19,0) not null,          -- số các chứng từ thuế trong năm đã ghi sổ
    booked_outside        numeric(19,0) not null,          -- thuế năm nay đã ghi 82111 bằng phiếu kế toán, kế toán nhập
    booked_outside_reason varchar(500),
    outside_expense       numeric(19,0) not null,          -- phát sinh 82111 trong năm không thuộc chứng từ thuế nào (Nợ trừ Có), để tra cứu
    amount                numeric(19,0) not null,          -- số ghi kỳ này: dương là Nợ 82111 / Có 3334, âm là ngược lại, 0 thì không có bút toán
    description           text          not null,
    version               bigint        not null,
    created_at            timestamptz   not null,
    created_by            uuid          not null,
    updated_at            timestamptz   not null,
    updated_by            uuid          not null,
    constraint income_tax_run_year_ck check (fiscal_year between 2000 and 2999),
    constraint income_tax_run_quarter_ck check (quarter between 1 and 4),
    constraint income_tax_run_date_ck check (
        doc_date = (make_date(fiscal_year, coalesce(quarter, 4) * 3, 1) + interval '1 month - 1 day')::date),
    constraint income_tax_run_expense_ck check (expense_account like '82111%'),
    constraint income_tax_run_payable_ck check (payable_account like '3334%'),
    constraint income_tax_run_taxable_ck check (taxable_income = greatest(income_before_loss, 0) - loss_used),
    constraint income_tax_run_amount_ck check (amount = cumulative_tax - booked_tax - booked_outside),
    constraint income_tax_run_not_own_reversal_ck check (reversal_of_id is null or reversal_of_id <> id),
    constraint income_tax_run_tenant_id_uq unique (tenant_id, id),
    constraint income_tax_run_reversal_fk
        foreign key (tenant_id, reversal_of_id) references acc.income_tax_run (tenant_id, id)
);
create unique index income_tax_run_doc_no_uq on acc.income_tax_run (tenant_id, doc_no) where doc_no is not null;
-- Vừa phục vụ khóa ngoại, vừa chặn hai phiếu đảo cho một chứng từ (null không trùng nhau).
create unique index income_tax_run_reversal_uq on acc.income_tax_run (tenant_id, reversal_of_id);
create index income_tax_run_date_idx on acc.income_tax_run (tenant_id, doc_date);

alter table acc.income_tax_run enable row level security;
alter table acc.income_tax_run force row level security;
create policy income_tax_run_tenant_isolation on acc.income_tax_run
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
create trigger income_tax_run_forbid_delete before delete on acc.income_tax_run
    for each row execute function plt.forbid_delete_unless_draft();
create trigger income_tax_run_forbid_change_when_posted before update on acc.income_tax_run
    for each row execute function plt.forbid_change_when_posted();
create trigger income_tax_run_forbid_status_regression before update on acc.income_tax_run
    for each row execute function plt.forbid_status_regression();
comment on table acc.income_tax_run is 'Chứng từ thuế thu nhập doanh nghiệp theo quý hoặc năm, tính lũy kế từ đầu năm và ghi phần chênh (ADR 0071)';

create table acc.income_tax_run_item (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    income_tax_run_id    uuid          not null,
    line_no              integer       not null,
    kind                 text          not null check (kind in ('INCREASE', 'DECREASE', 'EXEMPT', 'LOSS')),
    loss_year            integer,                          -- năm phát sinh lỗ, chỉ với LOSS
    description          varchar(500),                     -- bắt buộc trừ dòng LOSS
    amount               numeric(19,0) not null check (amount > 0), -- lũy kế từ đầu năm
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint income_tax_run_item_no_ck check (line_no > 0),
    constraint income_tax_run_item_loss_ck check ((kind = 'LOSS') = (loss_year is not null)),
    constraint income_tax_run_item_text_ck check (kind = 'LOSS' or description is not null),
    constraint income_tax_run_item_header_fk
        foreign key (tenant_id, income_tax_run_id) references acc.income_tax_run (tenant_id, id)
);
create unique index income_tax_run_item_no_uq on acc.income_tax_run_item (tenant_id, income_tax_run_id, line_no);

alter table acc.income_tax_run_item enable row level security;
alter table acc.income_tax_run_item force row level security;
create policy income_tax_run_item_tenant_isolation on acc.income_tax_run_item
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
create trigger income_tax_run_item_forbid_change_when_header_posted
    before insert or update or delete on acc.income_tax_run_item
    for each row execute function plt.forbid_line_change_when_header_posted('acc.income_tax_run', 'income_tax_run_id');
comment on table acc.income_tax_run_item is 'Dòng kế toán nhập của chứng từ thuế: điều chỉnh tăng, giảm, thu nhập miễn thuế, lỗ được chuyển của một năm';
