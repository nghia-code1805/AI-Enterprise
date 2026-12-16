-- Phiếu chi (đề nghị chi) trả tiền nhà cung cấp, FIN-PAY (ADR 0036) — module finance, schema fin.
-- Quy ước: docs/adr/0005-schema-va-flyway-theo-module.md và docs/db/quy-uoc.md. Luôn ghi rõ schema; không khóa ngoại chéo schema.
--
-- fin.payment/payment_line: một bảng cho cả đề nghị chi lẫn phiếu chi (đề nghị chi là phiếu chi còn nháp). Chứng từ theo khung:
-- duyệt đủ cấp thì phát sự kiện FIN-PAY, bộ hạch toán của accounting ghi bút toán rồi đặt POSTED qua DocumentPostingTarget.
-- Tài khoản nhận tiền chép bản chụp từ md.supplier_bank_account lúc lập; lúc trình và lúc duyệt kiểm lại bản chụp còn khớp.

create table fin.payment (
    id                    uuid          primary key,
    tenant_id             uuid          not null,
    org_unit_id           uuid          not null,         -- pháp nhân/chi nhánh lập phiếu; id của md.org_unit, không khóa ngoại
    doc_date              date          not null,         -- ngày chứng từ = ngày hạch toán: quyết định kỳ kế toán
    doc_no                varchar(30),                    -- PC-<năm>-<6 chữ số>, cấp KHI DUYỆT (ADR 0025); null khi còn nháp
    status                text          not null default 'DRAFT'
                          check (status in ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'POSTED')),
    reversal_of_id        uuid,                           -- cột của khung chứng từ; phiếu chi chưa có phiếu đảo (ADR 0036)
    retention_class       varchar(4)    not null default 'R10' check (retention_class in ('R5', 'R10', 'PERM')),
    retention_until       date,                           -- cuối năm dương lịch chứa chứng từ + số năm lưu trữ (mục 12)
    content_hash          char(64),                       -- SHA-256 khi ghi sổ (mục 12.2)
    cash_account_id       uuid          not null,         -- quỹ/tài khoản ngân hàng chi tiền
    supplier_id           uuid          not null,         -- id của md.supplier, không khóa ngoại
    payee_name            varchar(200)  not null,         -- người nhận tiền
    supplier_bank_account_id uuid,                        -- id của md.supplier_bank_account; bắt buộc khi quỹ là tài khoản ngân hàng
    payee_bank_name       varchar(200),                   -- bản chụp tài khoản nhận lúc lập
    payee_account_no      varchar(50),
    payee_account_holder  varchar(200),
    payee_changed_at      timestamptz,                    -- details_changed_at của tài khoản nhận lúc chụp; lệch với hiện tại là tài khoản đã đổi
    extra_approval_levels integer       not null default 0, -- cấp duyệt thêm sau luồng; quyết định lúc trình (ADR 0036)
    amount                numeric(19,0) not null check (amount > 0),
    description           text          not null,
    version               bigint        not null,
    created_at            timestamptz   not null,
    created_by            uuid          not null,
    updated_at            timestamptz   not null,
    updated_by            uuid          not null,
    constraint payment_not_own_reversal_ck check (reversal_of_id is null or reversal_of_id <> id),
    constraint payment_extra_levels_ck check (extra_approval_levels between 0 and 1),
    constraint payment_snapshot_ck check (
        (supplier_bank_account_id is null and payee_bank_name is null and payee_account_no is null
            and payee_account_holder is null and payee_changed_at is null)
        or (supplier_bank_account_id is not null and payee_bank_name is not null and payee_account_no is not null
            and payee_account_holder is not null and payee_changed_at is not null)),
    constraint payment_tenant_id_uq unique (tenant_id, id),
    constraint payment_reversal_fk foreign key (tenant_id, reversal_of_id) references fin.payment (tenant_id, id),
    constraint payment_cash_account_fk foreign key (tenant_id, cash_account_id) references fin.cash_account (tenant_id, id)
);

create unique index payment_doc_no_uq on fin.payment (tenant_id, doc_no) where doc_no is not null;
create unique index payment_reversal_uq on fin.payment (tenant_id, reversal_of_id);
create index payment_date_idx on fin.payment (tenant_id, doc_date);
create index payment_cash_account_idx on fin.payment (tenant_id, cash_account_id);
create index payment_supplier_idx on fin.payment (tenant_id, supplier_id);

alter table fin.payment enable row level security;
alter table fin.payment force row level security;
create policy payment_tenant_isolation on fin.payment
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- Không xóa cứng, không sửa khi đã ghi sổ, không lùi trạng thái đã duyệt (mục 12.2): hàm trigger dùng chung của plt
-- (SQLSTATE MEP01, MEP02, MEP04). Trigger before chạy theo thứ tự tên: _forbid_change_when_posted đứng trước
-- _forbid_status_regression để dòng POSTED báo MEP02 trước.
create trigger payment_forbid_delete before delete on fin.payment
    for each row execute function plt.forbid_delete_unless_draft();
create trigger payment_forbid_change_when_posted before update on fin.payment
    for each row execute function plt.forbid_change_when_posted();
create trigger payment_forbid_status_regression before update on fin.payment
    for each row execute function plt.forbid_status_regression();

comment on table fin.payment is 'Phiếu chi trả tiền nhà cung cấp (FIN-PAY; đề nghị chi là phiếu còn nháp): chứng từ theo khung; duyệt đủ cấp thì phát sự kiện SupplierPaymentMade, bộ hạch toán ghi bút toán rồi đặt POSTED (ADR 0036)';
comment on column fin.payment.amount is 'Tổng tiền chi (VND); phần chưa phân bổ vào hóa đơn nào là tiền ứng trước cho nhà cung cấp, nằm lại làm khoản mở bên Nợ 331';
comment on column fin.payment.payee_changed_at is 'details_changed_at của tài khoản nhận lúc chụp bản chụp; tài khoản đổi sau đó thì phiếu bị chặn trình và duyệt (MEP-FIN-PAYEE-CHANGED)';
comment on column fin.payment.extra_approval_levels is 'Số cấp duyệt thêm sau luồng (0 hoặc 1): 1 khi tài khoản nhận mới thêm hoặc đổi trong 7 ngày trước lúc trình (mục 10.3); đặt lúc trình, đứng yên suốt lượt duyệt';

create table fin.payment_line (
    id              uuid          primary key,
    tenant_id       uuid          not null,
    payment_id      uuid          not null,
    line_no         integer       not null,
    settle_doc_type varchar(30)   not null,           -- loại chứng từ công nợ được đóng (JOURNAL_VOUCHER, sau này PURCHASE_INVOICE…)
    settle_doc_id   uuid          not null,           -- id chứng từ đó; tham chiếu logic sang module khác, không khóa ngoại
    amount          numeric(19,0) not null check (amount > 0),
    version         bigint        not null,
    created_at      timestamptz   not null,
    created_by      uuid          not null,
    updated_at      timestamptz   not null,
    updated_by      uuid          not null,
    constraint payment_line_line_no_ck check (line_no > 0),
    constraint payment_line_doc_type_ck check (settle_doc_type ~ '^[A-Z][A-Z0-9_]{0,29}$'),
    constraint payment_line_payment_fk foreign key (tenant_id, payment_id) references fin.payment (tenant_id, id)
);

create unique index payment_line_payment_no_uq on fin.payment_line (tenant_id, payment_id, line_no);

alter table fin.payment_line enable row level security;
alter table fin.payment_line force row level security;
create policy payment_line_tenant_isolation on fin.payment_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- Đầu đã ghi sổ thì dòng không thêm, không sửa, không xóa (MEP02).
create trigger payment_line_forbid_change_when_header_posted
    before insert or update or delete on fin.payment_line
    for each row execute function plt.forbid_line_change_when_header_posted('fin.payment', 'payment_id');

comment on table fin.payment_line is 'Dòng phân bổ của phiếu chi: mỗi dòng chỉ đích danh chứng từ công nợ (hóa đơn mua) mà số tiền đóng; phần còn lại của phiếu là tiền ứng trước cho nhà cung cấp (ADR 0036)';
