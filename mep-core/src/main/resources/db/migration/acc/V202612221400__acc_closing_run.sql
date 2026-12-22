-- Kết chuyển xác định kết quả kinh doanh ACC-CLOSE (ADR 0042).
--   closing_run        chứng từ kết chuyển của một tháng: duyệt đủ cấp thì ghi 521 → 511, doanh thu và chi phí → 911, 911 → 4212
--   closing_run_line   dòng của chứng từ: mỗi số hiệu tài khoản được kết chuyển, số dư sổ cái lúc tính, số chuyển và tài khoản nhận
-- Không có thẻ hay số lũy kế riêng: số dư đọc từ sổ cái lúc lập, kiểm lại lúc trình và duyệt. Một tháng có thể có nhiều chứng từ
-- (chứng từ bổ sung kết chuyển phần phát sinh thêm sau lần trước), nhưng chỉ một chứng từ chưa ghi sổ.

create table acc.closing_run (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    org_unit_id          uuid          not null,          -- pháp nhân/chi nhánh lập chứng từ; id của md.org_unit, không khóa ngoại
    doc_date             date          not null,          -- ngày hạch toán: ngày cuối tháng của kỳ (phiếu đảo: cùng ngày chứng từ gốc)
    doc_no               varchar(30),                     -- KC-<năm>-<6 chữ số>, cấp KHI DUYỆT (ADR 0025); null khi còn nháp
    status               text          not null default 'DRAFT'
                         check (status in ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'POSTED')),
    reversal_of_id       uuid,                            -- chứng từ kết chuyển bị đảo, nếu đây là phiếu đảo
    retention_class      varchar(4)    not null default 'R10' check (retention_class in ('R5', 'R10', 'PERM')),
    retention_until      date,
    content_hash         char(64),
    period_year          integer       not null,
    period_month         integer       not null,
    revenue_account      varchar(20)   not null,          -- tài khoản doanh thu nhận số giảm trừ 521 (511…)
    result_account       varchar(20)   not null,          -- tài khoản xác định kết quả (911…)
    retained_account     varchar(20)   not null,          -- tài khoản lợi nhuận chưa phân phối năm nay (4212…)
    net_result           numeric(19,0) not null,          -- lãi (dương) hoặc lỗ (âm) chuyển sang retained_account
    description          text          not null,
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint closing_run_month_ck check (period_month between 1 and 12 and period_year between 2000 and 2999),
    constraint closing_run_accounts_ck check (
        revenue_account like '511%' and result_account like '911%' and retained_account like '4212%'),
    constraint closing_run_date_ck check (
        doc_date = ((make_date(period_year, period_month, 1) + interval '1 month')::date - 1)),
    constraint closing_run_not_own_reversal_ck check (reversal_of_id is null or reversal_of_id <> id),
    constraint closing_run_tenant_id_uq unique (tenant_id, id),
    constraint closing_run_reversal_fk foreign key (tenant_id, reversal_of_id) references acc.closing_run (tenant_id, id)
);

create unique index closing_run_doc_no_uq on acc.closing_run (tenant_id, doc_no) where doc_no is not null;
-- Không phải index một phần: vừa phục vụ khóa ngoại, vừa chặn hai phiếu đảo cho một chứng từ (null không trùng nhau).
create unique index closing_run_reversal_uq on acc.closing_run (tenant_id, reversal_of_id);
create index closing_run_period_idx on acc.closing_run (tenant_id, period_year, period_month);
create index closing_run_date_idx on acc.closing_run (tenant_id, doc_date);

alter table acc.closing_run enable row level security;
alter table acc.closing_run force row level security;
create policy closing_run_tenant_isolation on acc.closing_run
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create trigger closing_run_forbid_delete before delete on acc.closing_run
    for each row execute function plt.forbid_delete_unless_draft();
create trigger closing_run_forbid_change_when_posted before update on acc.closing_run
    for each row execute function plt.forbid_change_when_posted();
create trigger closing_run_forbid_status_regression before update on acc.closing_run
    for each row execute function plt.forbid_status_regression();

comment on table acc.closing_run is 'Chứng từ kết chuyển xác định kết quả kinh doanh ACC-CLOSE của một tháng: dòng do hệ thống tính từ số dư sổ cái cuối tháng; duyệt đủ cấp thì kết chuyển 521 sang doanh thu, doanh thu và chi phí sang 911, 911 sang 4212 (ADR 0042)';
comment on column acc.closing_run.reversal_of_id is 'Chứng từ kết chuyển bị đảo; duy nhất nên mỗi chứng từ có tối đa một phiếu đảo (kể cả phiếu đảo còn nháp)';

create table acc.closing_run_line (
    id               uuid          primary key,
    tenant_id        uuid          not null,
    closing_run_id   uuid          not null,
    line_no          integer       not null,
    step             text          not null check (step in ('DEDUCTION', 'RESULT', 'SUMMARY')),
    account_code     varchar(20)   not null,          -- tài khoản được kết chuyển
    balance          numeric(19,0) not null,          -- số dư sổ cái (Nợ trừ Có) đến cuối tháng, trước chứng từ này
    amount           numeric(19,0) not null,          -- số kết chuyển (Nợ trừ Có): số dư cộng phần các bước trước chuyển vào; 0 thì không có dòng bút toán
    target_account   varchar(20)   not null,          -- tài khoản nhận
    version          bigint        not null,
    created_at       timestamptz   not null,
    created_by       uuid          not null,
    updated_at       timestamptz   not null,
    updated_by       uuid          not null,
    constraint closing_run_line_line_no_ck check (line_no > 0),
    constraint closing_run_line_target_ck check (target_account <> account_code),
    constraint closing_run_line_run_fk
        foreign key (tenant_id, closing_run_id) references acc.closing_run (tenant_id, id)
);

create unique index closing_run_line_run_no_uq on acc.closing_run_line (tenant_id, closing_run_id, line_no);

alter table acc.closing_run_line enable row level security;
alter table acc.closing_run_line force row level security;
create policy closing_run_line_tenant_isolation on acc.closing_run_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- Đầu đã ghi sổ thì dòng không thêm, không sửa, không xóa (MEP02).
create trigger closing_run_line_forbid_change_when_header_posted
    before insert or update or delete on acc.closing_run_line
    for each row execute function plt.forbid_line_change_when_header_posted('acc.closing_run', 'closing_run_id');

comment on table acc.closing_run_line is 'Dòng của chứng từ kết chuyển: một số hiệu tài khoản, bước (giảm trừ, kết quả, tổng hợp), số dư sổ cái lúc tính, số kết chuyển và tài khoản nhận (ADR 0042)';

-- Bút toán kết chuyển ghi nguồn CLOSING (báo cáo tách được bút toán kết chuyển khỏi phát sinh); mỗi chứng từ một bút toán như nguồn
-- MANUAL (GeneralLedger.entryOf tìm bút toán gốc khi đảo).
create unique index journal_entry_closing_source_uq on acc.journal_entry (tenant_id, source_doc_type, source_doc_id)
    where source_type = 'CLOSING';
