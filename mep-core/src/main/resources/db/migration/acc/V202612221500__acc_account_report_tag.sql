-- Nhãn trình bày báo cáo tài chính của tài khoản chi tiết (ADR 0043): trống là ngắn hạn; nút danh mục được nhận nhãn nào do
-- AccountService kiểm (MEP-ACC-REPORT-TAG-INVALID), cột chỉ chặn giá trị lạ.
alter table acc.account
    add column report_tag text,
    add constraint account_report_tag_ck check (report_tag in ('LONG_TERM', 'CASH_EQUIVALENT', 'INTEREST'));

comment on column acc.account.report_tag is 'Nhãn trình bày báo cáo tài chính (ADR 0043): LONG_TERM dài hạn, CASH_EQUIVALENT tương đương tiền, INTEREST chi phí lãi vay; null là ngắn hạn, áp cho cả tài khoản con không có nhãn riêng';
