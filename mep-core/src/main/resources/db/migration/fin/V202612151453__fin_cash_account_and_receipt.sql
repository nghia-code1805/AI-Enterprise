-- Quỹ, tài khoản ngân hàng của doanh nghiệp và phiếu thu (ADR 0035) — module finance, schema fin.
-- Quy ước: docs/adr/0005-schema-va-flyway-theo-module.md và docs/db/quy-uoc.md. Luôn ghi rõ schema; không khóa ngoại chéo schema.
--
-- fin.cash_account: quỹ tiền mặt hoặc tài khoản ngân hàng của doanh nghiệp, kèm số hiệu tài khoản sổ cái (111x/112x) mà sự kiện
-- FIN-RCV/FIN-PAY mang sang bộ hạch toán (finance không gọi accounting nên không tự kiểm số hiệu).
-- fin.receipt/receipt_line: phiếu thu tiền khách hàng (FIN-RCV): chứng từ theo khung, duyệt đủ cấp thì phát sự kiện, bộ hạch toán
-- của accounting ghi bút toán rồi đặt POSTED qua DocumentPostingTarget (ADR 0033).

create table fin.cash_account (
    id                  uuid         primary key,       -- UUID v7 do ứng dụng sinh, không default (ADR 0010)
    tenant_id           uuid         not null,
    code                varchar(30)  not null,          -- mã quỹ, không đổi sau khi tạo; không phân biệt hoa thường
    name                varchar(200) not null,
    kind                text         not null check (kind in ('CASH', 'BANK')),
    ledger_account_code varchar(20)  not null,          -- số hiệu tài khoản sổ cái (1111, 1121…); kiểm hạch toán được ở bộ hạch toán
    org_unit_id         uuid         not null,          -- pháp nhân/chi nhánh giữ quỹ; id của md.org_unit, không khóa ngoại
    bank_name           varchar(200),                   -- chỉ tài khoản ngân hàng
    bank_account_no     varchar(50),                    -- chỉ tài khoản ngân hàng
    status              text         not null check (status in ('ACTIVE', 'INACTIVE')),
    version             bigint       not null,          -- khóa lạc quan (@Version)
    created_at          timestamptz  not null,          -- ứng dụng đặt theo Clock, không default now()
    created_by          uuid         not null,
    updated_at          timestamptz  not null,
    updated_by          uuid         not null,
    constraint cash_account_tenant_id_uq unique (tenant_id, id),
    constraint cash_account_bank_ck check (kind = 'BANK' or (bank_name is null and bank_account_no is null))
);

create unique index cash_account_code_uq on fin.cash_account (tenant_id, lower(code));
create index cash_account_org_unit_idx on fin.cash_account (tenant_id, org_unit_id);

alter table fin.cash_account enable row level security;
alter table fin.cash_account force row level security;
create policy cash_account_tenant_isolation on fin.cash_account
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- Không xóa cứng: phiếu đã ghi sổ trỏ về quỹ; ngừng dùng bằng status.
revoke delete on fin.cash_account from mep_app;

comment on table fin.cash_account is 'Quỹ tiền mặt hoặc tài khoản ngân hàng của doanh nghiệp, kèm số hiệu tài khoản sổ cái (ADR 0035); không xóa, ngừng dùng bằng status';
comment on column fin.cash_account.ledger_account_code is 'Số hiệu tài khoản sổ cái của quỹ (111x hoặc 112x): sự kiện FIN-RCV/FIN-PAY mang số này, quy tắc hạch toán đọc bằng đường dẫn trường';

create table fin.receipt (
    id               uuid          primary key,
    tenant_id        uuid          not null,
    org_unit_id      uuid          not null,          -- pháp nhân/chi nhánh lập phiếu; id của md.org_unit, không khóa ngoại
    doc_date         date          not null,          -- ngày chứng từ = ngày hạch toán: quyết định kỳ kế toán
    doc_no           varchar(30),                     -- PT-<năm>-<6 chữ số>, cấp KHI DUYỆT (ADR 0025); null khi còn nháp
    status           text          not null default 'DRAFT'
                     check (status in ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'POSTED')),
    reversal_of_id   uuid,                            -- cột của khung chứng từ; phiếu thu chưa có phiếu đảo (ADR 0035)
    retention_class  varchar(4)    not null default 'R10' check (retention_class in ('R5', 'R10', 'PERM')),
    retention_until  date,                            -- cuối năm dương lịch chứa chứng từ + số năm lưu trữ (mục 12)
    content_hash     char(64),                        -- SHA-256 khi ghi sổ (mục 12.2)
    cash_account_id  uuid          not null,          -- quỹ/tài khoản ngân hàng nhận tiền
    customer_id      uuid          not null,          -- id của md.customer, không khóa ngoại
    payer_name       varchar(200)  not null,          -- người nộp tiền
    amount           numeric(19,0) not null check (amount > 0),
    description      text          not null,
    version          bigint        not null,
    created_at       timestamptz   not null,
    created_by       uuid          not null,
    updated_at       timestamptz   not null,
    updated_by       uuid          not null,
    constraint receipt_not_own_reversal_ck check (reversal_of_id is null or reversal_of_id <> id),
    constraint receipt_tenant_id_uq unique (tenant_id, id),
    constraint receipt_reversal_fk foreign key (tenant_id, reversal_of_id) references fin.receipt (tenant_id, id),
    constraint receipt_cash_account_fk foreign key (tenant_id, cash_account_id) references fin.cash_account (tenant_id, id)
);

create unique index receipt_doc_no_uq on fin.receipt (tenant_id, doc_no) where doc_no is not null;
create unique index receipt_reversal_uq on fin.receipt (tenant_id, reversal_of_id);
create index receipt_date_idx on fin.receipt (tenant_id, doc_date);
create index receipt_cash_account_idx on fin.receipt (tenant_id, cash_account_id);
create index receipt_customer_idx on fin.receipt (tenant_id, customer_id);

alter table fin.receipt enable row level security;
alter table fin.receipt force row level security;
create policy receipt_tenant_isolation on fin.receipt
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- Không xóa cứng, không sửa khi đã ghi sổ, không lùi trạng thái đã duyệt (mục 12.2): hàm trigger dùng chung của plt
-- (SQLSTATE MEP01, MEP02, MEP04). Trigger before chạy theo thứ tự tên: _forbid_change_when_posted đứng trước
-- _forbid_status_regression để dòng POSTED báo MEP02 trước.
create trigger receipt_forbid_delete before delete on fin.receipt
    for each row execute function plt.forbid_delete_unless_draft();
create trigger receipt_forbid_change_when_posted before update on fin.receipt
    for each row execute function plt.forbid_change_when_posted();
create trigger receipt_forbid_status_regression before update on fin.receipt
    for each row execute function plt.forbid_status_regression();

comment on table fin.receipt is 'Phiếu thu tiền khách hàng (FIN-RCV): chứng từ theo khung; duyệt đủ cấp thì phát sự kiện CustomerPaymentReceived, bộ hạch toán ghi bút toán rồi đặt POSTED (ADR 0035)';
comment on column fin.receipt.amount is 'Tổng tiền thu (VND); phần chưa phân bổ vào hóa đơn nào là tiền ứng trước, nằm lại làm khoản mở bên Có 131';

create table fin.receipt_line (
    id              uuid          primary key,
    tenant_id       uuid          not null,
    receipt_id      uuid          not null,
    line_no         integer       not null,
    settle_doc_type varchar(30)   not null,           -- loại chứng từ công nợ được đóng (JOURNAL_VOUCHER, sau này SALES_INVOICE…)
    settle_doc_id   uuid          not null,           -- id chứng từ đó; tham chiếu logic sang module khác, không khóa ngoại
    amount          numeric(19,0) not null check (amount > 0),
    version         bigint        not null,
    created_at      timestamptz   not null,
    created_by      uuid          not null,
    updated_at      timestamptz   not null,
    updated_by      uuid          not null,
    constraint receipt_line_line_no_ck check (line_no > 0),
    constraint receipt_line_doc_type_ck check (settle_doc_type ~ '^[A-Z][A-Z0-9_]{0,29}$'),
    constraint receipt_line_receipt_fk foreign key (tenant_id, receipt_id) references fin.receipt (tenant_id, id)
);

create unique index receipt_line_receipt_no_uq on fin.receipt_line (tenant_id, receipt_id, line_no);

alter table fin.receipt_line enable row level security;
alter table fin.receipt_line force row level security;
create policy receipt_line_tenant_isolation on fin.receipt_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- Đầu đã ghi sổ thì dòng không thêm, không sửa, không xóa (MEP02).
create trigger receipt_line_forbid_change_when_header_posted
    before insert or update or delete on fin.receipt_line
    for each row execute function plt.forbid_line_change_when_header_posted('fin.receipt', 'receipt_id');

comment on table fin.receipt_line is 'Dòng phân bổ của phiếu thu: mỗi dòng chỉ đích danh chứng từ công nợ (hóa đơn) mà số tiền đóng; phần còn lại của phiếu là tiền ứng trước (ADR 0035)';
