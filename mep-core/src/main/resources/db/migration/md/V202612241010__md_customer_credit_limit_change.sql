-- Đề nghị tăng hạn mức công nợ của khách hàng (ADR 0050) — module masterdata, schema md. Quy ước: docs/db/quy-uoc.md.
--
-- Giảm hạn mức có hiệu lực ngay; tăng hạn mức là một đề nghị PENDING, người giữ masterdata.customer-credit-limit:approve và khác người
-- đề nghị duyệt (APPROVED, hạn mức của khách hàng đổi cùng transaction) hoặc từ chối kèm lý do (REJECTED); người đề nghị tự hủy
-- (CANCELLED). Ba trạng thái sau là cuối. Mỗi khách hàng tối đa một đề nghị PENDING (chỉ mục duy nhất một phần). Không phải chứng từ:
-- không số chứng từ, không bút toán. Không xóa cứng (mục 12): mep_app bị thu quyền delete.

create table md.customer_credit_limit_change (
    id               uuid          primary key,       -- UUID v7 do ứng dụng sinh, không default (ADR 0010)
    tenant_id        uuid          not null,
    customer_id      uuid          not null,
    previous_limit   numeric(19,0) not null,          -- hạn mức lúc đề nghị; duyệt khi hạn mức đã khác số này thì xung đột
    requested_limit  numeric(19,0) not null,          -- hạn mức đề nghị, lớn hơn previous_limit
    reason           varchar(500)  not null,          -- lý do tăng của người đề nghị
    status           text          not null,          -- PENDING | APPROVED | REJECTED | CANCELLED
    decided_by       uuid,                            -- người duyệt hoặc từ chối (khác người đề nghị); người hủy khi CANCELLED
    decided_at       timestamptz,
    decision_note    varchar(500),                    -- lý do từ chối; ý kiến của người duyệt (tùy chọn)
    version          bigint        not null,
    created_at       timestamptz   not null,
    created_by       uuid          not null,          -- người đề nghị
    updated_at       timestamptz   not null,
    updated_by       uuid          not null,
    constraint customer_credit_limit_change_status_ck check (status in ('PENDING', 'APPROVED', 'REJECTED', 'CANCELLED')),
    constraint customer_credit_limit_change_increase_ck check (previous_limit >= 0 and requested_limit > previous_limit),
    constraint customer_credit_limit_change_decision_ck check (
        (decided_by is null) = (status = 'PENDING') and (decided_by is null) = (decided_at is null)),
    constraint customer_credit_limit_change_decider_ck check (status = 'CANCELLED' or decided_by is null or decided_by <> created_by),
    constraint customer_credit_limit_change_reject_note_ck check (status <> 'REJECTED' or decision_note is not null),
    constraint customer_credit_limit_change_customer_fk foreign key (tenant_id, customer_id) references md.customer (tenant_id, id),
    constraint customer_credit_limit_change_tenant_id_uq unique (tenant_id, id)
);

create index customer_credit_limit_change_customer_idx on md.customer_credit_limit_change (tenant_id, customer_id);
create unique index customer_credit_limit_change_pending_uq on md.customer_credit_limit_change (tenant_id, customer_id)
    where status = 'PENDING';

comment on table md.customer_credit_limit_change is 'Đề nghị tăng hạn mức công nợ của khách hàng, chờ người khác người đề nghị duyệt (ADR 0050)';
comment on column md.customer_credit_limit_change.previous_limit is 'Hạn mức của khách hàng lúc đề nghị; lúc duyệt hạn mức phải còn bằng số này';
comment on column md.customer_credit_limit_change.requested_limit is 'Hạn mức đề nghị (VND), lớn hơn hạn mức lúc đề nghị';
comment on column md.customer_credit_limit_change.status is 'PENDING: chờ duyệt; APPROVED: đã đặt hạn mức; REJECTED: bị từ chối; CANCELLED: người đề nghị hủy';
comment on column md.customer_credit_limit_change.decided_by is 'Người duyệt hoặc từ chối (khác người đề nghị), hoặc người đề nghị khi tự hủy';

alter table md.customer_credit_limit_change enable row level security;
alter table md.customer_credit_limit_change force row level security;
create policy customer_credit_limit_change_tenant_isolation on md.customer_credit_limit_change
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke delete on md.customer_credit_limit_change from mep_app;
