import type { MepModuleInfo } from './core/layout/app-module';

/**
 * 12 phân hệ của lõi (bảng module ở CLAUDE.md gốc): mã khớp tên module và tiền tố mã quyền `<code>.`; `phase` là giai
 * đoạn làm chức năng. Mỗi mục phải có một route lazy ở `app.routes.ts` và một thư mục `features/<code>` (có test).
 */
export const MODULE_CATALOG = [
  {
    code: 'platform',
    label: 'Quản trị hệ thống',
    icon: 'pi pi-cog',
    phase: 0,
    // Hầu hết vai trò có quyền nhập tệp (`platform.import-batch`), việc đó có mục riêng ở menu.
    complete: true,
    pages: [
      { path: 'users', label: 'Người dùng', permission: 'platform.user:read' },
      { path: 'roles', label: 'Vai trò', permission: 'platform.role:read' },
      { path: 'account-requests', label: 'Yêu cầu tài khoản', permission: 'platform.account-request:read' },
      { path: 'approval-flows', label: 'Luồng duyệt', permission: 'platform.approval-flow:read' },
      {
        path: 'settings',
        label: 'Cài đặt',
        permission: ['platform.tenant-setting:read', 'sales.setting:read', 'purchasing.setting:read'],
      },
      { path: 'exceptions', label: 'Ngoại lệ', permission: 'platform.separation-exception:read' },
      { path: 'integration-jobs', label: 'Việc gửi hệ thống ngoài', permission: 'platform.integration-job:read' },
    ],
  },
  {
    code: 'masterdata',
    label: 'Danh mục',
    icon: 'pi pi-database',
    phase: 0,
    pages: [
      { path: 'org-units', label: 'Cơ cấu tổ chức', permission: 'masterdata.org-unit:read' },
      { path: 'uoms', label: 'Đơn vị tính', permission: 'masterdata.uom:read' },
      { path: 'items', label: 'Mặt hàng', permission: 'masterdata.item:read' },
      { path: 'warehouses', label: 'Kho', permission: 'masterdata.warehouse:read' },
      { path: 'customers', label: 'Khách hàng', permission: 'masterdata.customer:read' },
      { path: 'suppliers', label: 'Nhà cung cấp', permission: 'masterdata.supplier:read' },
      { path: 'partner-links', label: 'Liên kết bù trừ', permission: 'masterdata.customer-supplier-link:read' },
      { path: 'currencies', label: 'Ngoại tệ và tỷ giá', permission: 'masterdata.currency:read' },
    ],
  },
  {
    code: 'accounting',
    label: 'Kế toán',
    icon: 'pi pi-calculator',
    phase: 1,
    pages: [
      { path: 'journal-vouchers', label: 'Phiếu kế toán', permission: 'accounting.journal:read' },
      { path: 'open-items', label: 'Công nợ', permission: 'accounting.open-item:read' },
      { path: 'nettings', label: 'Bù trừ công nợ', permission: 'accounting.netting:read' },
      { path: 'fixed-assets', label: 'Tài sản cố định', permission: 'accounting.fixed-asset:read' },
      { path: 'deferred-expenses', label: 'Chi phí chờ phân bổ', permission: 'accounting.deferred-expense:read' },
      { path: 'posting-events', label: 'Hạch toán lỗi', permission: 'accounting.posting-event:read' },
      // Phiếu kế toán xem được theo đơn vị; sổ cái là của cả doanh nghiệp.
      { path: 'entries', label: 'Sổ cái', permission: 'accounting.journal:read', wholeTenant: true },
      { path: 'accounts', label: 'Hệ thống tài khoản', permission: 'accounting.account:read' },
      { path: 'posting-rules', label: 'Quy tắc hạch toán', permission: 'accounting.posting-rule:read' },
      {
        path: 'opening-balance',
        label: 'Số dư đầu kỳ',
        permission: 'accounting.opening-balance:read',
        wholeTenant: true,
      },
    ],
  },
  {
    code: 'finance',
    label: 'Tài chính',
    icon: 'pi pi-wallet',
    phase: 1,
    complete: true,
    pages: [
      { path: 'cash-accounts', label: 'Quỹ', permission: 'finance.cash-account:read' },
      { path: 'receipts', label: 'Phiếu thu', permission: 'finance.receipt:read' },
      { path: 'payments', label: 'Phiếu chi', permission: 'finance.payment:read' },
      { path: 'transfer-orders', label: 'Lệnh chuyển tiền', permission: 'finance.transfer-order:read' },
      { path: 'bank-statements', label: 'Sao kê ngân hàng', permission: 'finance.bank-statement:read' },
    ],
  },
  {
    code: 'sales',
    label: 'Bán hàng',
    icon: 'pi pi-shopping-cart',
    phase: 2,
    pages: [
      { path: 'price-lists', label: 'Bảng giá', permission: 'sales.price-list:read' },
      { path: 'quotations', label: 'Báo giá', permission: 'sales.quote:read' },
      { path: 'orders', label: 'Đơn bán', permission: 'sales.order:read' },
      { path: 'invoices', label: 'Hóa đơn bán', permission: 'sales.invoice:read' },
      { path: 'returns', label: 'Hàng trả lại, giảm giá', permission: 'sales.return:read' },
    ],
  },
  {
    code: 'purchasing',
    label: 'Mua hàng',
    icon: 'pi pi-shopping-bag',
    phase: 2,
    pages: [
      { path: 'requisitions', label: 'Đề nghị mua', permission: 'purchasing.requisition:read' },
      { path: 'rfqs', label: 'Yêu cầu báo giá', permission: 'purchasing.rfq:read' },
      { path: 'orders', label: 'Đơn mua', permission: 'purchasing.order:read' },
      { path: 'invoices', label: 'Hóa đơn mua', permission: 'purchasing.supplier-invoice:read' },
      { path: 'credit-notes', label: 'Giảm công nợ', permission: 'purchasing.supplier-credit-note:read' },
    ],
  },
  {
    code: 'inventory',
    label: 'Kho',
    icon: 'pi pi-box',
    phase: 2,
    // Người chỉ có quyền phụ như xem giá vốn thì không có trang nào ở đây.
    complete: true,
    pages: [
      { path: 'work', label: 'Việc của kho', permission: 'inventory.stock-move:create' },
      { path: 'moves', label: 'Phiếu kho', permission: 'inventory.stock-move:read' },
      { path: 'balances', label: 'Tồn kho', permission: 'inventory.stock-balance:read' },
      { path: 'counts', label: 'Kiểm kê', permission: 'inventory.stock-count:read' },
      { path: 'bin-transfers', label: 'Chuyển ô', permission: 'inventory.bin-transfer:read' },
      { path: 'alerts', label: 'Cảnh báo', permission: 'inventory.stock-balance:read' },
      { path: 'labels', label: 'In tem', permission: 'inventory.stock-balance:read' },
      {
        path: 'settings',
        label: 'Cấu hình',
        permission: ['inventory.item-setting:read', 'inventory.costing-policy:read'],
      },
    ],
  },
  { code: 'manufacturing', label: 'Sản xuất', icon: 'pi pi-wrench', phase: 3 },
  { code: 'quality', label: 'Chất lượng', icon: 'pi pi-verified', phase: 3 },
  { code: 'hr', label: 'Nhân sự', icon: 'pi pi-users', phase: 4 },
  { code: 'reporting', label: 'Báo cáo', icon: 'pi pi-chart-bar', phase: 5 },
  { code: 'maintenance', label: 'Bảo trì', icon: 'pi pi-hammer', phase: 5 },
] as const satisfies readonly MepModuleInfo[];

export type ModuleCode = (typeof MODULE_CATALOG)[number]['code'];
