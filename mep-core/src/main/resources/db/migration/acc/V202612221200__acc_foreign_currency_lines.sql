-- Chiều ngoại tệ của dòng sổ cái và dòng phiếu kế toán (ADR 0041, bước 4b).
-- Số tiền Nợ/Có luôn là VND; ba cột mới ghi số ngoại tệ gốc và tỷ giá đã dùng để quy đổi ra VND đó.
-- Cả ba cùng có hoặc cùng trống. GeneralLedger hiện chỉ nhận fx_amount > 0; ràng buộc cho phép 0 để dành cho dòng điều chỉnh
-- chênh lệch tỷ giá của chứng từ ACC-FX (bước 4c), đi qua đường riêng.

alter table acc.journal_line
    add column currency  varchar(3),
    add column fx_amount numeric(19,3),
    add column fx_rate   numeric(19,4);

alter table acc.journal_line add constraint journal_line_fx_ck check (
    (currency is null and fx_amount is null and fx_rate is null)
    or (currency ~ '^[A-Z]{3}$' and currency <> 'VND' and fx_amount >= 0 and fx_rate > 0));

comment on column acc.journal_line.currency is 'Ngoại tệ gốc của dòng (ISO 4217), trống nếu dòng chỉ có VND; chỉ phiếu kế toán và chứng từ đánh giá lại mang ngoại tệ (ADR 0041)';
comment on column acc.journal_line.fx_amount is 'Số ngoại tệ gốc (bên Nợ/Có theo debit/credit); GeneralLedger chỉ nhận số dương, số 0 để dành cho dòng điều chỉnh của ACC-FX (4c)';
comment on column acc.journal_line.fx_rate is 'Tỷ giá đã dùng: VND cho một đơn vị ngoại tệ, 4 số lẻ; debit/credit = làm tròn một lần (fx_amount × fx_rate)';

create index journal_line_currency_idx on acc.journal_line (tenant_id, account_code, currency) where currency is not null;

alter table acc.journal_voucher_line
    add column currency  varchar(3),
    add column fx_amount numeric(19,3),
    add column fx_rate   numeric(19,4);

alter table acc.journal_voucher_line add constraint journal_voucher_line_fx_ck check (
    (currency is null and fx_amount is null and fx_rate is null)
    or (currency ~ '^[A-Z]{3}$' and currency <> 'VND' and fx_amount >= 0 and fx_rate > 0));

comment on column acc.journal_voucher_line.currency is 'Ngoại tệ gốc của dòng (ISO 4217), trống nếu dòng chỉ có VND (ADR 0041)';
comment on column acc.journal_voucher_line.fx_amount is 'Số ngoại tệ gốc (không âm)';
comment on column acc.journal_voucher_line.fx_rate is 'Tỷ giá đã dùng: VND cho một đơn vị ngoại tệ, 4 số lẻ';
