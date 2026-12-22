-- Đánh giá lại số dư ngoại tệ cuối tháng ACC-FX (ADR 0041, bước 4c).
--   fx_revaluation_run        chứng từ đánh giá lại của một tháng: duyệt đủ cấp thì ghi chênh lệch qua 413 rồi kết chuyển số ròng sang 515/635
--   fx_revaluation_run_line   dòng của chứng từ: mỗi cặp (tài khoản, ngoại tệ) đã xét, kèm dòng tỷ giá đã dùng; chênh lệch 0 vẫn có dòng
--                             (kiểm toán thấy cặp đã xét) nhưng không sinh dòng bút toán
-- Không có thẻ hay số lũy kế riêng: số dư ngoại tệ và VND đọc từ sổ cái lúc lập, kiểm lại lúc trình và duyệt.

create table acc.fx_revaluation_run (
    id                 uuid          primary key,
    tenant_id          uuid          not null,
    org_unit_id        uuid          not null,          -- pháp nhân/chi nhánh lập chứng từ; id của md.org_unit, không khóa ngoại
    doc_date           date          not null,          -- ngày hạch toán: ngày cuối tháng của kỳ (phiếu đảo: cùng ngày chứng từ gốc)
    doc_no             varchar(30),                     -- DGNT-<năm>-<6 chữ số>, cấp KHI DUYỆT (ADR 0025); null khi còn nháp
    status             text          not null default 'DRAFT'
                       check (status in ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'POSTED')),
    reversal_of_id     uuid,                            -- chứng từ đánh giá lại bị đảo, nếu đây là phiếu đảo
    retention_class    varchar(4)    not null default 'R10' check (retention_class in ('R5', 'R10', 'PERM')),
    retention_until    date,
    content_hash       char(64),
    period_year        integer       not null,
    period_month       integer       not null,
    difference_account varchar(20)   not null,          -- tài khoản chênh lệch tỷ giá (413…)
    gain_account       varchar(20)   not null,          -- tài khoản nhận lãi ròng (515…)
    loss_account       varchar(20)   not null,          -- tài khoản nhận lỗ ròng (635…)
    total_gain         numeric(19,0) not null,          -- tổng chênh lệch tăng (VND) của các dòng
    total_loss         numeric(19,0) not null,          -- tổng chênh lệch giảm (VND, số dương) của các dòng
    description        text          not null,
    version            bigint        not null,
    created_at         timestamptz   not null,
    created_by         uuid          not null,
    updated_at         timestamptz   not null,
    updated_by         uuid          not null,
    constraint fx_revaluation_run_month_ck check (period_month between 1 and 12 and period_year between 2000 and 2999),
    constraint fx_revaluation_run_total_ck check (total_gain >= 0 and total_loss >= 0),
    constraint fx_revaluation_run_accounts_ck check (
        difference_account like '413%' and gain_account like '515%' and loss_account like '635%'),
    constraint fx_revaluation_run_date_ck check (
        doc_date = ((make_date(period_year, period_month, 1) + interval '1 month')::date - 1)),
    constraint fx_revaluation_run_not_own_reversal_ck check (reversal_of_id is null or reversal_of_id <> id),
    constraint fx_revaluation_run_tenant_id_uq unique (tenant_id, id),
    constraint fx_revaluation_run_reversal_fk foreign key (tenant_id, reversal_of_id) references acc.fx_revaluation_run (tenant_id, id)
);

create unique index fx_revaluation_run_doc_no_uq on acc.fx_revaluation_run (tenant_id, doc_no) where doc_no is not null;
-- Không phải index một phần: vừa phục vụ khóa ngoại, vừa chặn hai phiếu đảo cho một chứng từ (null không trùng nhau).
create unique index fx_revaluation_run_reversal_uq on acc.fx_revaluation_run (tenant_id, reversal_of_id);
create index fx_revaluation_run_period_idx on acc.fx_revaluation_run (tenant_id, period_year, period_month);
create index fx_revaluation_run_date_idx on acc.fx_revaluation_run (tenant_id, doc_date);

alter table acc.fx_revaluation_run enable row level security;
alter table acc.fx_revaluation_run force row level security;
create policy fx_revaluation_run_tenant_isolation on acc.fx_revaluation_run
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create trigger fx_revaluation_run_forbid_delete before delete on acc.fx_revaluation_run
    for each row execute function plt.forbid_delete_unless_draft();
create trigger fx_revaluation_run_forbid_change_when_posted before update on acc.fx_revaluation_run
    for each row execute function plt.forbid_change_when_posted();
create trigger fx_revaluation_run_forbid_status_regression before update on acc.fx_revaluation_run
    for each row execute function plt.forbid_status_regression();

comment on table acc.fx_revaluation_run is 'Chứng từ đánh giá lại số dư ngoại tệ ACC-FX của một tháng: dòng do hệ thống tính từ sổ cái và tỷ giá cuối tháng; duyệt đủ cấp thì ghi chênh lệch qua 413 và kết chuyển số ròng sang 515/635 (ADR 0041)';
comment on column acc.fx_revaluation_run.reversal_of_id is 'Chứng từ đánh giá lại bị đảo; duy nhất nên mỗi chứng từ có tối đa một phiếu đảo (kể cả phiếu đảo còn nháp)';

create table acc.fx_revaluation_run_line (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    fx_revaluation_run_id uuid          not null,
    line_no              integer       not null,
    account_code         varchar(20)   not null,          -- tài khoản khoản mục tiền tệ được đánh giá lại
    currency             varchar(3)    not null,          -- ngoại tệ của cặp
    fx_balance           numeric(19,3) not null,          -- số dư ngoại tệ (Nợ trừ Có) đến cuối tháng; 0 khi chỉ còn VND lẻ (đưa về 0)
    book_amount          numeric(19,0) not null,          -- số dư VND sổ sách (Nợ trừ Có) của chính các dòng cùng cặp
    rate_seq             bigint        not null,          -- seq của dòng md.exchange_rate đã dùng (chép lại để so khi tính lại và kiểm toán)
    rate_date            date          not null,          -- ngày của dòng tỷ giá đã dùng (không sau ngày cuối tháng)
    buy_rate             numeric(19,4) not null,
    sell_rate            numeric(19,4) not null,
    applied_rate         numeric(19,4) not null,          -- giá mua với số dư Nợ, giá bán với số dư Có (theo dấu số dư ngoại tệ, bằng 0 thì theo VND)
    revalued_amount      numeric(19,0) not null,          -- VND đánh giá lại = làm tròn một lần (fx_balance × applied_rate)
    difference           numeric(19,0) not null,          -- revalued_amount − book_amount; 0 thì không có dòng bút toán
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint fx_revaluation_run_line_line_no_ck check (line_no > 0),
    constraint fx_revaluation_run_line_currency_ck check (currency ~ '^[A-Z]{3}$' and currency <> 'VND'),
    constraint fx_revaluation_run_line_rate_ck check (buy_rate > 0 and sell_rate > 0 and applied_rate in (buy_rate, sell_rate)),
    constraint fx_revaluation_run_line_difference_ck check (difference = revalued_amount - book_amount),
    constraint fx_revaluation_run_line_run_fk
        foreign key (tenant_id, fx_revaluation_run_id) references acc.fx_revaluation_run (tenant_id, id)
);

create unique index fx_revaluation_run_line_run_no_uq on acc.fx_revaluation_run_line (tenant_id, fx_revaluation_run_id, line_no);

alter table acc.fx_revaluation_run_line enable row level security;
alter table acc.fx_revaluation_run_line force row level security;
create policy fx_revaluation_run_line_tenant_isolation on acc.fx_revaluation_run_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- Đầu đã ghi sổ thì dòng không thêm, không sửa, không xóa (MEP02).
create trigger fx_revaluation_run_line_forbid_change_when_header_posted
    before insert or update or delete on acc.fx_revaluation_run_line
    for each row execute function plt.forbid_line_change_when_header_posted('acc.fx_revaluation_run', 'fx_revaluation_run_id');

comment on table acc.fx_revaluation_run_line is 'Dòng của chứng từ đánh giá lại ngoại tệ: một cặp (tài khoản, ngoại tệ) đã xét, số dư ngoại tệ và VND sổ sách, dòng tỷ giá đã dùng và chênh lệch (có thể 0) (ADR 0041)';

-- Comment cột của bước 4b đã cũ: dòng số ngoại tệ 0 nay có thật (dòng điều chỉnh của ACC-FX).
comment on column acc.journal_line.fx_amount is 'Số ngoại tệ gốc (bên Nợ/Có theo debit/credit); GeneralLedger.post chỉ nhận số dương, số 0 chỉ có ở dòng điều chỉnh của chứng từ đánh giá lại ngoại tệ (GeneralLedger.postFxRevaluation)';
