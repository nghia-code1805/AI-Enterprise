-- Yêu cầu lấy sao kê từ ngân hàng qua cổng tích hợp (thiết kế GĐ 5 lát 2 mục 6). Không phải chứng từ. Việc gửi đi là một dòng
-- plt.integration_job có source_doc_id trỏ về đây; kết quả đi qua đúng đường nạp sao kê.

create table fin.bank_statement_request (
    id              uuid         primary key,
    tenant_id       uuid         not null,
    cash_account_id uuid         not null,
    period_from     date         not null,
    period_to       date         not null,
    status          text         not null check (status in ('PENDING', 'DONE', 'FAILED')),
    statement_id    uuid,                              -- sao kê đã nhập; trống khi DONE mà khoảng ngày không có giao dịch nào
    error           varchar(500),                      -- vì sao không lấy hoặc không nhập được
    version         bigint       not null,
    created_at      timestamptz  not null,
    created_by      uuid         not null,
    updated_at      timestamptz  not null,
    updated_by      uuid         not null,
    constraint bank_statement_request_period_ck check (period_from <= period_to),
    constraint bank_statement_request_statement_ck check (statement_id is null or status = 'DONE'),
    constraint bank_statement_request_error_ck check ((error is not null) = (status = 'FAILED')),
    constraint bank_statement_request_cash_account_fk foreign key (tenant_id, cash_account_id) references fin.cash_account (tenant_id, id),
    constraint bank_statement_request_statement_fk foreign key (tenant_id, statement_id) references fin.bank_statement (tenant_id, id)
);

create index bank_statement_request_cash_account_idx on fin.bank_statement_request (tenant_id, cash_account_id, created_at desc);
create index bank_statement_request_statement_idx on fin.bank_statement_request (tenant_id, statement_id);

alter table fin.bank_statement_request enable row level security;
alter table fin.bank_statement_request force row level security;
create policy bank_statement_request_tenant_isolation on fin.bank_statement_request
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
revoke delete on fin.bank_statement_request from mep_app;

comment on table fin.bank_statement_request is 'Yêu cầu lấy sao kê từ ngân hàng qua cổng tích hợp: PENDING chờ kết quả, DONE đã nhập, FAILED kèm lý do';
