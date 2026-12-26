-- Hủy hóa đơn, chứng từ trả lại bị từ chối phát hành; hóa đơn thay thế; bản chụp người mua (đợt bổ sung lát 3b, ADR 0069) — module sales,
-- schema sal. Dòng cũ để trống mọi cột mới, nên mã băm của chứng từ đã ghi sổ không đổi.

alter table sal.invoice
    add column replaces_id        uuid,              -- hóa đơn cũ mà hóa đơn này thay thế; trống là hóa đơn thường
    add column replacement_reason varchar(500),      -- hóa đơn cũ sai gì, in trên hóa đơn thay thế
    add column agreement_no       varchar(50),       -- văn bản thỏa thuận với người mua (Thông tư 91/2026 Điều 10)
    add column agreement_date     date,
    add column tax_date           date,              -- ngày tra thuế suất = ngày của hóa đơn đầu tiên trong chuỗi thay thế
    add column buyer_name         varchar(200),      -- người mua đã gửi phát hành; trống với hóa đơn phát hành trước khi có cột này
    add column buyer_tax_code     varchar(20),
    add column buyer_address      varchar(500),
    add column cancelled_at       timestamptz,       -- hủy sau khi bị từ chối dứt khoát; vẫn giữ số HDB, không có bút toán
    add column cancelled_by       uuid,
    add column cancel_reason      varchar(500),
    add constraint invoice_replaces_fk foreign key (tenant_id, replaces_id) references sal.invoice (tenant_id, id),
    add constraint invoice_replaces_other_ck check (replaces_id is null or replaces_id <> id),
    add constraint invoice_replacement_ck check (
        (replaces_id is null) = (replacement_reason is null) and (replaces_id is null) = (tax_date is null)
        and (replaces_id is not null or (agreement_no is null and agreement_date is null))),
    add constraint invoice_agreement_ck check ((agreement_no is null) = (agreement_date is null)),
    add constraint invoice_buyer_ck check (buyer_name is not null or (buyer_tax_code is null and buyer_address is null)),
    add constraint invoice_cancel_ck check (num_nonnulls(cancelled_at, cancelled_by, cancel_reason) in (0, 3)),
    add constraint invoice_cancel_failed_ck check (cancelled_at is null or (status = 'APPROVED' and einvoice_status = 'FAILED'));

-- Mỗi hóa đơn tối đa một hóa đơn thay thế chưa hủy, kể cả bản nháp.
create unique index invoice_replaces_uq on sal.invoice (tenant_id, replaces_id) where replaces_id is not null and cancelled_at is null;
create index invoice_replaces_idx on sal.invoice (tenant_id, replaces_id);

comment on column sal.invoice.replaces_id is 'Hóa đơn cũ bị thay; hóa đơn cũ đã ghi sổ nên không ghi gì thêm, "đã bị thay thế" suy từ cột này của hóa đơn mới (ADR 0069)';

alter table sal.sales_return
    add column buyer_name     varchar(200),          -- người mua trên hóa đơn điều chỉnh = người mua của hóa đơn gốc
    add column buyer_tax_code varchar(20),
    add column buyer_address  varchar(500),
    add column cancelled_at   timestamptz,
    add column cancelled_by   uuid,
    add column cancel_reason  varchar(500),
    add constraint sales_return_buyer_ck check (buyer_name is not null or (buyer_tax_code is null and buyer_address is null)),
    add constraint sales_return_cancel_ck check (num_nonnulls(cancelled_at, cancelled_by, cancel_reason) in (0, 3)),
    add constraint sales_return_cancel_failed_ck check (cancelled_at is null or (status = 'APPROVED' and einvoice_status = 'FAILED'));
