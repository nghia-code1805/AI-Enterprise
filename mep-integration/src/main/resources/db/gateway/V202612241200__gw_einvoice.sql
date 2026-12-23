-- Database riêng của integration-gateway (mục 9.1, ADR 0049): việc hóa đơn điện tử nhận từ lõi và nhật ký gửi/nhận.
-- Không có RLS: gateway không phục vụ người dùng, chỉ nhận việc của core-worker; tenant_id là dữ liệu của việc.

create table gw.einvoice_job (
    id                 uuid         primary key,       -- id việc của lõi (plt.integration_job.id), khóa idempotency
    tenant_id          uuid         not null,
    job_type           varchar(40)  not null,
    payload            jsonb        not null,
    status             text         not null check (status in ('RECEIVED', 'ISSUED', 'REJECTED')),
    attempts           integer      not null check (attempts >= 0), -- số lần gọi ở bước hiện tại (gọi nhà cung cấp, rồi báo lõi)
    next_attempt_at    timestamptz  not null,          -- lúc sớm nhất làm bước kế; cũng là hạn giữ việc của bản gateway đang làm
    last_error         varchar(500),
    series             varchar(20),
    number             varchar(20),
    issued_on          date,
    lookup_code        varchar(50),
    document           bytea,                          -- XML hóa đơn
    reject_reason      varchar(500),
    received_at        timestamptz  not null,
    reported_at        timestamptz,                    -- lúc lõi đã nhận kết quả; null: chưa báo
    constraint einvoice_job_issued_ck check ((status = 'ISSUED') = (number is not null and series is not null and issued_on is not null)),
    constraint einvoice_job_rejected_ck check ((status = 'REJECTED') = (reject_reason is not null)),
    constraint einvoice_job_reported_ck check (reported_at is null or status <> 'RECEIVED')
);
create index einvoice_job_due_idx on gw.einvoice_job (next_attempt_at, id) where reported_at is null;

comment on table gw.einvoice_job is 'Việc phát hành hóa đơn điện tử nhận từ lõi: RECEIVED chờ gọi nhà cung cấp, ISSUED hoặc REJECTED chờ báo lõi, reported_at có là xong';

create table gw.exchange_log (
    id         bigint       generated always as identity primary key,
    job_id     uuid         not null references gw.einvoice_job (id),
    step       text         not null check (step in ('RECEIVED', 'PROVIDER', 'CALLBACK')),
    outcome    varchar(30)  not null,
    detail     varchar(500),
    logged_at  timestamptz  not null
);
create index exchange_log_job_idx on gw.exchange_log (job_id, id);
comment on table gw.exchange_log is 'Nhật ký gửi/nhận của gateway: nhận việc từ lõi, từng lần gọi nhà cung cấp, từng lần báo kết quả về lõi';

create table gw.simulated_invoice (
    job_id     uuid         primary key,               -- cùng việc thì trả lại đúng hóa đơn đã cấp
    tenant_id  uuid         not null,
    series     varchar(20)  not null,
    number     integer      not null check (number > 0),
    issued_on  date         not null,
    document   bytea        not null,
    constraint simulated_invoice_number_uq unique (tenant_id, series, number)
);
comment on table gw.simulated_invoice is 'Hóa đơn do nhà cung cấp giả lập cấp (chỉ dev và test), không có giá trị pháp lý';
