-- Quyền chỉ có hiệu lực khi giao ở toàn doanh nghiệp (thiết kế giao diện C3, TK-287, ADR 0074).
-- Sổ cái, công nợ, kỳ kế toán, chứng từ chạy tháng và báo cáo tính trên cả doanh nghiệp, nên giao ở một đơn vị thì không có nghĩa:
-- lõi bỏ qua lần giao đó lúc nạp quyền.

alter table plt.permission add column whole_tenant boolean not null default false;

comment on column plt.permission.whole_tenant is 'true: quyền trên số liệu của cả doanh nghiệp, chỉ có hiệu lực khi vai trò được giao không kèm đơn vị; lần giao kèm đơn vị bị bỏ qua lúc nạp quyền (ADR 0074)';

-- Các chức năng kế toán còn lại đi theo đơn vị của chứng từ hoặc của thẻ, hoặc là danh mục: account, journal, netting, fixed-asset,
-- asset-acquisition, deferred-expense, expense-recognition, asset-disposal. Sổ cái dùng chung accounting.journal:read với phiếu kế toán
-- nên được kiểm riêng ở service.
update plt.permission set whole_tenant = true where module = 'accounting' and feature in (
    'period',
    'posting-rule',
    'posting-event',
    'open-item',
    'depreciation',
    'allocation',
    'vat-deduction',
    'fx-revaluation',
    'closing',
    'profit-transfer',
    'income-tax',
    'costing',
    'opening-balance',
    'financial-statement',
    'ledger-book',
    'inventory-reconciliation',
    'payroll-reconciliation'
);
