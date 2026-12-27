-- Hóa đơn gắn vào chứng từ ghi giảm; đảo chứng từ ghi tăng tài sản và ghi nhận chi phí 242 (ADR 0070, bổ sung lát 4 phần 4b)
-- — module accounting, schema acc.

create table acc.asset_disposal_invoice (
    id                uuid         primary key,
    tenant_id         uuid         not null,
    asset_disposal_id uuid         not null,            -- không khóa ngoại: gắn sau khi chứng từ đã ghi sổ, không phải dòng của chứng từ
    doc_type          varchar(30)  not null,            -- SALES_INVOICE: hóa đơn bán; SUPPLIER_INVOICE: hóa đơn chi phí thanh lý
    doc_id            uuid         not null,            -- id hóa đơn ở sal, pur; không khóa ngoại
    doc_no            varchar(30)  not null,            -- số chứng từ nội bộ HDB-…, HDMV-… lúc gắn
    removed_at        timestamptz,
    removed_by        uuid,
    remove_reason     varchar(500),
    version           bigint       not null,
    created_at        timestamptz  not null,
    created_by        uuid         not null,
    updated_at        timestamptz  not null,
    updated_by        uuid         not null,
    constraint asset_disposal_invoice_type_ck check (doc_type in ('SALES_INVOICE', 'SUPPLIER_INVOICE')),
    constraint asset_disposal_invoice_removed_ck check (
        (removed_at is null) = (removed_by is null) and (removed_at is null) = (remove_reason is null))
);

-- Mỗi hóa đơn gắn vào tối đa một chứng từ. Chuỗi hóa đơn thay thế kiểm ở service, dưới khóa theo hóa đơn đầu chuỗi.
create unique index asset_disposal_invoice_doc_uq on acc.asset_disposal_invoice (tenant_id, doc_type, doc_id)
    where removed_at is null;
create index asset_disposal_invoice_disposal_idx on acc.asset_disposal_invoice (tenant_id, asset_disposal_id);

alter table acc.asset_disposal_invoice enable row level security;
alter table acc.asset_disposal_invoice force row level security;
create policy asset_disposal_invoice_tenant_isolation on acc.asset_disposal_invoice
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- Gỡ là đánh dấu, không xóa.
revoke delete on acc.asset_disposal_invoice from mep_app;

comment on table acc.asset_disposal_invoice is 'Hóa đơn bán và hóa đơn chi phí của một lần ghi giảm tài sản: tính lãi, lỗ và cách trình bày B02, B03 (ADR 0070)';

-- Đảo chứng từ ghi tăng tài sản. Không phải index một phần: vừa phục vụ khóa ngoại, vừa chặn hai phiếu đảo cho một chứng từ.
alter table acc.asset_acquisition
    drop constraint asset_acquisition_no_reversal_ck,
    add constraint asset_acquisition_not_own_reversal_ck check (reversal_of_id is null or reversal_of_id <> id),
    add constraint asset_acquisition_reversal_fk
        foreign key (tenant_id, reversal_of_id) references acc.asset_acquisition (tenant_id, id);
create unique index asset_acquisition_reversal_uq on acc.asset_acquisition (tenant_id, reversal_of_id);

-- Đảo chứng từ ghi nhận chi phí chờ phân bổ.
alter table acc.deferred_expense_recognition
    drop constraint deferred_expense_recognition_no_reversal_ck,
    add constraint deferred_expense_recognition_not_own_reversal_ck check (reversal_of_id is null or reversal_of_id <> id),
    add constraint deferred_expense_recognition_reversal_fk
        foreign key (tenant_id, reversal_of_id) references acc.deferred_expense_recognition (tenant_id, id);
create unique index deferred_expense_recognition_reversal_uq
    on acc.deferred_expense_recognition (tenant_id, reversal_of_id);

-- Thẻ 242 thêm "đã hủy".
alter table acc.deferred_expense
    add column cancelled_on  date,
    add column cancel_doc_id uuid;
alter table acc.deferred_expense
    drop constraint deferred_expense_status_ck,
    add constraint deferred_expense_status_ck check (status in ('ACTIVE', 'ENDED', 'CANCELLED')),
    add constraint deferred_expense_cancelled_ck check ((status = 'CANCELLED') = (cancelled_on is not null)
        and (cancelled_on is null) = (cancel_doc_id is null));
comment on column acc.deferred_expense.status is 'ACTIVE: vào bảng phân bổ; ENDED: đã kết thúc sớm bằng chứng từ ghi giảm; CANCELLED: chứng từ ghi nhận đã bị đảo (ADR 0070)';
comment on column acc.deferred_expense.cancel_doc_id is 'Phiếu đảo đã hủy thẻ';
comment on column acc.fixed_asset.status is 'ACTIVE: đang dùng, vào bảng khấu hao; CANCELLED: chứng từ ghi tăng hoặc hóa đơn mua sinh ra thẻ đã bị đảo; DISPOSED: đã ghi giảm (thanh lý, nhượng bán, mất)';

-- Mã của thẻ đã hủy dùng lại được.
drop index acc.fixed_asset_code_uq;
create unique index fixed_asset_code_uq on acc.fixed_asset (tenant_id, lower(code)) where status <> 'CANCELLED';
drop index acc.deferred_expense_code_uq;
create unique index deferred_expense_code_uq on acc.deferred_expense (tenant_id, lower(code)) where status <> 'CANCELLED';

-- Tìm bút toán theo chứng từ nguồn, và hóa đơn bán theo số nội bộ (sổ cái ghi số hóa đơn điện tử).
create index journal_entry_source_doc_idx on acc.journal_entry (tenant_id, source_doc_type, source_doc_id);
create index posting_event_internal_no_idx on acc.posting_event (tenant_id, (payload ->> 'internalNo'))
    where payload ->> 'internalNo' is not null;
