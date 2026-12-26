-- Sao kê khớp được phiếu đảo (ADR 0067, đợt bổ sung lát 1): phiếu thu đảo là tiền ra, phiếu chi đảo là tiền vào.
-- Phiếu đảo nằm cùng bảng với phiếu gốc (reversal_of_id đã có từ V202612151453, V202612151620).

alter table fin.bank_statement_line drop constraint bank_statement_line_matched_doc_type_check;
alter table fin.bank_statement_line add constraint bank_statement_line_matched_doc_type_check
    check (matched_doc_type in ('RECEIPT', 'PAYMENT', 'TRANSFER_ORDER', 'RECEIPT_REVERSAL', 'PAYMENT_REVERSAL'));
