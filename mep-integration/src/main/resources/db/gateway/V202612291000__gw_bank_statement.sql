-- Việc lấy sao kê ngân hàng (thiết kế GĐ 5 lát 2 mục 6). Chỉ đọc ở phía ngân hàng, nên gateway không giữ sao kê: báo lõi không được thì hỏi lại.

create table gw.bank_statement_job (
    id                 uuid         primary key,       -- id việc của lõi (plt.integration_job.id), khóa idempotency
    tenant_id          uuid         not null,
    payload            jsonb        not null,          -- quỹ, số tài khoản, khoảng ngày
    attempts           integer      not null check (attempts >= 0),
    provider_failures  integer      not null check (provider_failures >= 0), -- số lần ngân hàng không trả lời; đủ số thì báo thất bại
    next_attempt_at    timestamptz  not null,          -- lúc sớm nhất làm; cũng là hạn giữ việc của bản gateway đang làm
    last_error         varchar(500),
    outcome            text         check (outcome in ('SUCCEEDED', 'FAILED')),
    received_at        timestamptz  not null,
    reported_at        timestamptz,                    -- lúc lõi đã nhận kết quả
    constraint bank_statement_job_reported_ck check ((outcome is null) = (reported_at is null))
);
create index bank_statement_job_due_idx on gw.bank_statement_job (next_attempt_at, id) where reported_at is null;
comment on table gw.bank_statement_job is 'Việc lấy sao kê ngân hàng nhận từ lõi; không lưu giao dịch';

-- Nhật ký dùng chung cho mọi loại việc, nên không còn trỏ riêng vào bảng hóa đơn điện tử.
alter table gw.exchange_log drop constraint exchange_log_job_id_fkey;
comment on column gw.exchange_log.job_id is 'Id việc của lõi: ở gw.einvoice_job hoặc gw.bank_statement_job';
