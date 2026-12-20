-- Chi phí chờ phân bổ TK 242 và chạy phân bổ ACC-ALLOC (ADR 0039, lát 2 của việc "Thuế GTGT, TSCĐ và khấu hao, chi phí chờ phân bổ…" của GĐ 1)
-- — module accounting, schema acc.
-- Quy ước: docs/adr/0005-schema-va-flyway-theo-module.md và docs/db/quy-uoc.md. Luôn ghi rõ schema; không khóa ngoại chéo schema.
--
-- Bốn bảng, cùng khuôn với tài sản cố định (ADR 0038):
--   deferred_expense              thẻ chi phí chờ phân bổ: số tiền, số kỳ, số đã phân bổ; sinh ra khi duyệt chứng từ ghi nhận
--   deferred_expense_recognition  chứng từ ghi nhận chi phí chờ phân bổ: duyệt đủ cấp thì ghi Nợ 242 (và 133) / Có 331 và tạo thẻ
--   allocation_run                chứng từ chạy phân bổ ACC-ALLOC của một tháng: duyệt đủ cấp thì ghi Nợ chi phí / Có 242 và cộng số đã phân bổ vào thẻ
--   allocation_run_line           dòng của chứng từ chạy phân bổ: mỗi thẻ một dòng, kèm số đã phân bổ trước lần chạy để chống chạy trùng

create table acc.deferred_expense (
    id                uuid          primary key,       -- UUID v7 do ứng dụng sinh, không default (ADR 0010)
    tenant_id         uuid          not null,
    code              varchar(30)   not null,          -- mã thẻ, không đổi sau khi tạo; duy nhất trong tenant, không phân biệt hoa thường
    name              varchar(200)  not null,
    org_unit_id       uuid          not null,          -- bộ phận chịu chi phí; id của md.org_unit, không khóa ngoại
    deferred_account  varchar(20)   not null,          -- tài khoản chi phí chờ phân bổ (242…), chép lúc tạo
    expense_account   varchar(20)   not null,          -- tài khoản chi phí được phân bổ vào (627…, 641…, 642…)
    total_amount      numeric(19,0) not null,          -- tổng số tiền cần phân bổ (VND)
    allocated_amount  numeric(19,0) not null,          -- số đã phân bổ và ghi sổ (VND); chỉ AllocationRun và số dư đầu kỳ đổi nó
    periods           integer       not null,          -- số tháng phân bổ
    allocation_start  date          not null,          -- ngày đầu tháng phân bổ đầu tiên
    recognition_id    uuid,                            -- chứng từ ghi nhận sinh ra thẻ; null với thẻ nhập số dư đầu kỳ
    version           bigint        not null,          -- khóa lạc quan (@Version)
    created_at        timestamptz   not null,
    created_by        uuid          not null,
    updated_at        timestamptz   not null,
    updated_by        uuid          not null,
    constraint deferred_expense_total_ck check (total_amount > 0),
    constraint deferred_expense_allocated_ck check (allocated_amount >= 0 and allocated_amount <= total_amount),
    constraint deferred_expense_periods_ck check (periods between 1 and 1200),
    constraint deferred_expense_start_ck check (allocation_start = date_trunc('month', allocation_start)::date),
    constraint deferred_expense_tenant_id_uq unique (tenant_id, id)
);

create unique index deferred_expense_code_uq on acc.deferred_expense (tenant_id, lower(code));
-- Không phải index một phần: phục vụ khóa ngoại và chặn hai thẻ cho một chứng từ ghi nhận (null không trùng nhau).
create unique index deferred_expense_recognition_uq on acc.deferred_expense (tenant_id, recognition_id);
create index deferred_expense_org_unit_idx on acc.deferred_expense (tenant_id, org_unit_id);

alter table acc.deferred_expense enable row level security;
alter table acc.deferred_expense force row level security;
create policy deferred_expense_tenant_isolation on acc.deferred_expense
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- Không xóa cứng dữ liệu kế toán (mục 12).
revoke delete on acc.deferred_expense from mep_app;

comment on table acc.deferred_expense is 'Thẻ chi phí chờ phân bổ (TK 242): tổng số tiền, số tháng, số đã phân bổ và hai tài khoản sổ cái; phân bổ đường thẳng theo tháng (ADR 0039)';
comment on column acc.deferred_expense.allocated_amount is 'Số đã phân bổ và ghi sổ; AllocationRun cộng khi duyệt và trừ khi duyệt phiếu đảo; không vượt tổng số tiền';
comment on column acc.deferred_expense.allocation_start is 'Ngày đầu tháng phân bổ đầu tiên (người lập chứng từ ghi nhận chọn)';

create table acc.deferred_expense_recognition (
    id                  uuid          primary key,
    tenant_id           uuid          not null,
    org_unit_id         uuid          not null,          -- pháp nhân/chi nhánh lập chứng từ; id của md.org_unit, không khóa ngoại
    doc_date            date          not null,          -- ngày chứng từ = ngày hạch toán: quyết định kỳ kế toán
    doc_no              varchar(30),                     -- CPCPB-<năm>-<6 chữ số>, cấp KHI DUYỆT (ADR 0025); null khi còn nháp
    status              text          not null default 'DRAFT'
                        check (status in ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'POSTED')),
    reversal_of_id      uuid,                            -- không dùng ở lát này; giữ cột theo khung chứng từ
    retention_class     varchar(4)    not null default 'R10' check (retention_class in ('R5', 'R10', 'PERM')),
    retention_until     date,
    content_hash        char(64),
    supplier_id         uuid          not null,          -- id của md.supplier, không khóa ngoại
    invoice_no          varchar(50),
    invoice_date        date,
    card_code           varchar(30)   not null,          -- mã thẻ sẽ tạo khi ghi sổ
    card_name           varchar(200)  not null,
    card_org_unit_id    uuid          not null,          -- bộ phận chịu chi phí
    deferred_account    varchar(20)   not null,
    expense_account     varchar(20)   not null,
    vat_account         varchar(20),                     -- tài khoản thuế GTGT được khấu trừ; bắt buộc khi vat_amount > 0
    amount              numeric(19,0) not null,          -- số tiền chi phí chưa thuế, cũng là tổng số cần phân bổ
    vat_amount          numeric(19,0) not null default 0,
    periods             integer       not null,
    allocation_start    date          not null,          -- ngày đầu tháng phân bổ đầu tiên
    description         text          not null,
    version             bigint        not null,
    created_at          timestamptz   not null,
    created_by          uuid          not null,
    updated_at          timestamptz   not null,
    updated_by          uuid          not null,
    constraint deferred_expense_recognition_amount_ck check (amount > 0),
    constraint deferred_expense_recognition_vat_ck check (vat_amount >= 0 and (vat_amount = 0 or vat_account is not null)),
    constraint deferred_expense_recognition_periods_ck check (periods between 1 and 1200),
    constraint deferred_expense_recognition_start_ck check (allocation_start = date_trunc('month', allocation_start)::date),
    constraint deferred_expense_recognition_invoice_ck check (invoice_date is null or invoice_no is not null),
    constraint deferred_expense_recognition_no_reversal_ck check (reversal_of_id is null),
    constraint deferred_expense_recognition_tenant_id_uq unique (tenant_id, id)
);

create unique index deferred_expense_recognition_doc_no_uq on acc.deferred_expense_recognition (tenant_id, doc_no) where doc_no is not null;
create index deferred_expense_recognition_date_idx on acc.deferred_expense_recognition (tenant_id, doc_date);
create index deferred_expense_recognition_supplier_idx on acc.deferred_expense_recognition (tenant_id, supplier_id);

alter table acc.deferred_expense_recognition enable row level security;
alter table acc.deferred_expense_recognition force row level security;
create policy deferred_expense_recognition_tenant_isolation on acc.deferred_expense_recognition
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create trigger deferred_expense_recognition_forbid_delete before delete on acc.deferred_expense_recognition
    for each row execute function plt.forbid_delete_unless_draft();
create trigger deferred_expense_recognition_forbid_change_when_posted before update on acc.deferred_expense_recognition
    for each row execute function plt.forbid_change_when_posted();
create trigger deferred_expense_recognition_forbid_status_regression before update on acc.deferred_expense_recognition
    for each row execute function plt.forbid_status_regression();

comment on table acc.deferred_expense_recognition is 'Chứng từ ghi nhận chi phí chờ phân bổ (một chứng từ một thẻ): duyệt đủ cấp thì ghi Nợ 242 (và thuế GTGT) / Có 331 và tạo thẻ (ADR 0039)';
comment on column acc.deferred_expense_recognition.vat_account is 'Tài khoản thuế GTGT được khấu trừ (ví dụ 1331); bắt buộc khi vat_amount > 0';
comment on column acc.deferred_expense_recognition.reversal_of_id is 'Chưa dùng: lát này chưa có phiếu đảo chứng từ ghi nhận';

alter table acc.deferred_expense add constraint deferred_expense_recognition_fk
    foreign key (tenant_id, recognition_id) references acc.deferred_expense_recognition (tenant_id, id);

create table acc.allocation_run (
    id              uuid          primary key,
    tenant_id       uuid          not null,
    org_unit_id     uuid          not null,          -- pháp nhân/chi nhánh lập chứng từ; id của md.org_unit, không khóa ngoại
    doc_date        date          not null,          -- ngày hạch toán: ngày cuối tháng của kỳ (phiếu đảo: ngày đảo)
    doc_no          varchar(30),                     -- PBCP-<năm>-<6 chữ số>, cấp KHI DUYỆT (ADR 0025); null khi còn nháp
    status          text          not null default 'DRAFT'
                    check (status in ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'POSTED')),
    reversal_of_id  uuid,                            -- chứng từ phân bổ bị đảo, nếu đây là phiếu đảo
    retention_class varchar(4)    not null default 'R10' check (retention_class in ('R5', 'R10', 'PERM')),
    retention_until date,
    content_hash    char(64),
    period_year     integer       not null,
    period_month    integer       not null,
    total_amount    numeric(19,0) not null,          -- tổng số phân bổ của các dòng
    description     text          not null,
    version         bigint        not null,
    created_at      timestamptz   not null,
    created_by      uuid          not null,
    updated_at      timestamptz   not null,
    updated_by      uuid          not null,
    constraint allocation_run_month_ck check (period_month between 1 and 12 and period_year between 2000 and 2999),
    constraint allocation_run_total_ck check (total_amount >= 0),
    constraint allocation_run_date_ck check (
        reversal_of_id is not null
        or doc_date = ((make_date(period_year, period_month, 1) + interval '1 month')::date - 1)),
    constraint allocation_run_not_own_reversal_ck check (reversal_of_id is null or reversal_of_id <> id),
    constraint allocation_run_tenant_id_uq unique (tenant_id, id),
    constraint allocation_run_reversal_fk foreign key (tenant_id, reversal_of_id) references acc.allocation_run (tenant_id, id)
);

create unique index allocation_run_doc_no_uq on acc.allocation_run (tenant_id, doc_no) where doc_no is not null;
-- Không phải index một phần: vừa phục vụ khóa ngoại, vừa chặn hai phiếu đảo cho một chứng từ (null không trùng nhau).
create unique index allocation_run_reversal_uq on acc.allocation_run (tenant_id, reversal_of_id);
create index allocation_run_period_idx on acc.allocation_run (tenant_id, period_year, period_month);
create index allocation_run_date_idx on acc.allocation_run (tenant_id, doc_date);

alter table acc.allocation_run enable row level security;
alter table acc.allocation_run force row level security;
create policy allocation_run_tenant_isolation on acc.allocation_run
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create trigger allocation_run_forbid_delete before delete on acc.allocation_run
    for each row execute function plt.forbid_delete_unless_draft();
create trigger allocation_run_forbid_change_when_posted before update on acc.allocation_run
    for each row execute function plt.forbid_change_when_posted();
create trigger allocation_run_forbid_status_regression before update on acc.allocation_run
    for each row execute function plt.forbid_status_regression();

comment on table acc.allocation_run is 'Chứng từ chạy phân bổ ACC-ALLOC của một tháng: dòng do hệ thống tính từ thẻ chi phí chờ phân bổ; duyệt đủ cấp thì ghi Nợ chi phí / Có 242 và cộng số đã phân bổ vào thẻ (ADR 0039)';
comment on column acc.allocation_run.reversal_of_id is 'Chứng từ phân bổ bị đảo; duy nhất nên mỗi chứng từ có tối đa một phiếu đảo (kể cả phiếu đảo còn nháp)';

create table acc.allocation_run_line (
    id                  uuid          primary key,
    tenant_id           uuid          not null,
    allocation_run_id   uuid          not null,
    line_no             integer       not null,
    deferred_expense_id uuid          not null,
    amount              numeric(19,0) not null,          -- số phân bổ của thẻ trong tháng
    allocated_before    numeric(19,0) not null,          -- số đã phân bổ của thẻ lúc tính; duyệt chỉ qua khi thẻ vẫn đúng số này (chống chạy trùng, sai thứ tự)
    expense_account     varchar(20)   not null,          -- chép từ thẻ lúc tính
    deferred_account    varchar(20)   not null,
    org_unit_id         uuid          not null,          -- bộ phận chịu chi phí của thẻ lúc tính
    version             bigint        not null,
    created_at          timestamptz   not null,
    created_by          uuid          not null,
    updated_at          timestamptz   not null,
    updated_by          uuid          not null,
    constraint allocation_run_line_amount_ck check (amount > 0),
    constraint allocation_run_line_before_ck check (allocated_before >= 0),
    constraint allocation_run_line_line_no_ck check (line_no > 0),
    constraint allocation_run_line_run_fk
        foreign key (tenant_id, allocation_run_id) references acc.allocation_run (tenant_id, id),
    constraint allocation_run_line_card_fk
        foreign key (tenant_id, deferred_expense_id) references acc.deferred_expense (tenant_id, id)
);

create unique index allocation_run_line_run_no_uq on acc.allocation_run_line (tenant_id, allocation_run_id, line_no);
create index allocation_run_line_card_idx on acc.allocation_run_line (tenant_id, deferred_expense_id);

alter table acc.allocation_run_line enable row level security;
alter table acc.allocation_run_line force row level security;
create policy allocation_run_line_tenant_isolation on acc.allocation_run_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- Đầu đã ghi sổ thì dòng không thêm, không sửa, không xóa (MEP02).
create trigger allocation_run_line_forbid_change_when_header_posted
    before insert or update or delete on acc.allocation_run_line
    for each row execute function plt.forbid_line_change_when_header_posted('acc.allocation_run', 'allocation_run_id');

comment on table acc.allocation_run_line is 'Dòng của chứng từ chạy phân bổ: số phân bổ của một thẻ chi phí chờ phân bổ trong tháng và số đã phân bổ của thẻ lúc tính (ADR 0039)';
