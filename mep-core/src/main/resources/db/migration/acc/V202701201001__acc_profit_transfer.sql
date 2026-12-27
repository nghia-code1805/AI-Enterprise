-- Chuyển lợi nhuận đầu năm 4212 → 4211 (ADR 0071, đợt bổ sung lát 5a). Hệ thống tính dòng từ sổ cái; một năm có thể có nhiều chứng từ đã ghi sổ
-- (chứng từ bổ sung chuyển phần còn lại), nhưng chỉ một chứng từ chưa ghi sổ.

create table acc.profit_transfer (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    org_unit_id          uuid          not null,          -- id của md.org_unit, không khóa ngoại
    doc_date             date          not null,          -- ngày hạch toán: 01/01 của năm nhận (phiếu đảo cùng ngày)
    doc_no               varchar(30),                     -- CLN-<năm>-<6 chữ số>, cấp KHI DUYỆT (ADR 0025); null khi còn nháp
    status               text          not null default 'DRAFT'
                         check (status in ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'POSTED')),
    reversal_of_id       uuid,                            -- chứng từ bị đảo, nếu đây là phiếu đảo
    retention_class      varchar(4)    not null default 'R10' check (retention_class in ('R5', 'R10', 'PERM')),
    retention_until      date,
    content_hash         char(64),
    fiscal_year          integer       not null,          -- năm nhận: lợi nhuận của các năm trước chuyển vào 4211 của năm này
    target_account       varchar(20)   not null,          -- 4211 hoặc tài khoản chi tiết của nó
    total_amount         numeric(19,0) not null check (total_amount >= 0), -- tổng giá trị tuyệt đối của các dòng
    description          text          not null,
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint profit_transfer_year_ck check (fiscal_year between 2000 and 2999),
    constraint profit_transfer_target_ck check (target_account like '4211%'),
    constraint profit_transfer_date_ck check (doc_date = make_date(fiscal_year, 1, 1)),
    constraint profit_transfer_not_own_reversal_ck check (reversal_of_id is null or reversal_of_id <> id),
    constraint profit_transfer_tenant_id_uq unique (tenant_id, id),
    constraint profit_transfer_reversal_fk
        foreign key (tenant_id, reversal_of_id) references acc.profit_transfer (tenant_id, id)
);
create unique index profit_transfer_doc_no_uq on acc.profit_transfer (tenant_id, doc_no) where doc_no is not null;
-- Vừa phục vụ khóa ngoại, vừa chặn hai phiếu đảo cho một chứng từ (null không trùng nhau).
create unique index profit_transfer_reversal_uq on acc.profit_transfer (tenant_id, reversal_of_id);
create index profit_transfer_date_idx on acc.profit_transfer (tenant_id, doc_date);

alter table acc.profit_transfer enable row level security;
alter table acc.profit_transfer force row level security;
create policy profit_transfer_tenant_isolation on acc.profit_transfer
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
create trigger profit_transfer_forbid_delete before delete on acc.profit_transfer
    for each row execute function plt.forbid_delete_unless_draft();
create trigger profit_transfer_forbid_change_when_posted before update on acc.profit_transfer
    for each row execute function plt.forbid_change_when_posted();
create trigger profit_transfer_forbid_status_regression before update on acc.profit_transfer
    for each row execute function plt.forbid_status_regression();
comment on table acc.profit_transfer is 'Chứng từ chuyển lợi nhuận chưa phân phối của các năm trước từ 4212 sang 4211, ngày 01/01 (ADR 0071)';

create table acc.profit_transfer_line (
    id                   uuid          primary key,
    tenant_id            uuid          not null,
    profit_transfer_id   uuid          not null,
    line_no              integer       not null,
    account_code         varchar(20)   not null check (account_code like '4212%'),
    balance              numeric(19,0) not null,          -- số dư cuối năm trước, Nợ trừ Có
    transferred          numeric(19,0) not null,          -- phát sinh trong năm của các bút toán chuyển đã ghi, Nợ trừ Có
    amount               numeric(19,0) not null,          -- số còn phải chuyển = balance + transferred; âm (dư Có) là lãi
    version              bigint        not null,
    created_at           timestamptz   not null,
    created_by           uuid          not null,
    updated_at           timestamptz   not null,
    updated_by           uuid          not null,
    constraint profit_transfer_line_no_ck check (line_no > 0),
    constraint profit_transfer_line_amount_ck check (amount <> 0 and amount = balance + transferred),
    constraint profit_transfer_line_header_fk
        foreign key (tenant_id, profit_transfer_id) references acc.profit_transfer (tenant_id, id)
);
create unique index profit_transfer_line_no_uq on acc.profit_transfer_line (tenant_id, profit_transfer_id, line_no);

alter table acc.profit_transfer_line enable row level security;
alter table acc.profit_transfer_line force row level security;
create policy profit_transfer_line_tenant_isolation on acc.profit_transfer_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
create trigger profit_transfer_line_forbid_change_when_header_posted
    before insert or update or delete on acc.profit_transfer_line
    for each row execute function plt.forbid_line_change_when_header_posted('acc.profit_transfer', 'profit_transfer_id');
comment on table acc.profit_transfer_line is 'Dòng của chứng từ chuyển lợi nhuận: một tài khoản 4212, số dư cuối năm trước, số đã chuyển và số còn phải chuyển';
