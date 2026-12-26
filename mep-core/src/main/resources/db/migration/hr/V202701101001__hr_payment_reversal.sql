-- Đảo phiếu chi lương, tạm ứng, bảo hiểm, thuế; phiếu thu hoàn lương; hủy tạm ứng (ADR 0067, đợt bổ sung lát 1b).
-- Id của phiếu thu, phiếu chi là tham chiếu logic sang fin nên không khóa ngoại. Dấu của lần chi cũ giữ nguyên, việc hoàn lại ghi theo ngày.

alter table hr.salary_payout_line
    add column awaits_receipt boolean not null default false, -- ngân hàng trả lại tiền, chờ hoặc đã có phiếu thu hoàn lương; dòng cũ là sai
    add column return_doc_id  uuid,                           -- phiếu thu hoàn lương đang giữ dòng, hoặc phiếu chi đảo
    add constraint salary_payout_line_return_doc_ck check (status = 'RETURNED' or (not awaits_receipt and return_doc_id is null));
create index salary_payout_line_awaiting_idx on hr.salary_payout_line (tenant_id, returned_on)
    where awaits_receipt and return_doc_id is null;
create index salary_payout_line_return_doc_idx on hr.salary_payout_line (tenant_id, return_doc_id) where return_doc_id is not null;

alter table hr.salary_advance
    add column returned_on   date,                            -- ngày phiếu chi bị đảo: tiền đã quay lại, bảng lương không trừ
    add column return_doc_id uuid,                            -- phiếu chi đảo
    add column cancelled_on  date,                            -- hủy khi đã duyệt mà chưa chi
    add column cancelled_by  uuid,
    add column cancel_reason varchar(500) check (length(cancel_reason) >= 10),
    add constraint salary_advance_returned_ck check (
        num_nonnulls(returned_on, return_doc_id) in (0, 2)
        and (returned_on is null or (paid_on is not null and returned_on >= paid_on))),
    add constraint salary_advance_cancelled_ck check (
        num_nonnulls(cancelled_on, cancelled_by, cancel_reason) in (0, 3)
        and (cancelled_on is null or (status = 'APPROVED' and payment_id is null)));
create index salary_advance_payment_idx on hr.salary_advance (tenant_id, payment_id) where payment_id is not null;
create index salary_payout_payment_idx on hr.salary_payout (tenant_id, payment_id) where payment_id is not null;

alter table hr.contribution_payment
    add column reverses_payment_id uuid,                      -- dòng ngược của lần nộp bằng phiếu chi này; số vẫn dương, phép cộng lấy dấu theo cột
    add constraint contribution_payment_not_own_reversal_ck check (reverses_payment_id <> payment_id);
create unique index contribution_payment_reverses_uq on hr.contribution_payment (tenant_id, reverses_payment_id);
