/** Nhóm của loại tệp trên trang nhập, theo thứ tự hiện. */
export const IMPORT_GROUPS = ['Danh mục', 'Kho', 'Sản xuất', 'Bảo trì', 'Nhân sự', 'Dữ liệu đầu kỳ', 'Khác'] as const;

export type ImportGroup = (typeof IMPORT_GROUPS)[number];

/** Nơi xem dữ liệu vừa ghi. */
export interface ImportResult {
  path: string;
  query?: Record<string, string>;
  label: string;
}

export interface ImportKindInfo {
  group: ImportGroup;
  /** Mọi quyền mà lõi đòi khi tải tệp loại này lên, để hỏi xác thực hai lớp trước khi người dùng chọn tệp. */
  permissions: readonly string[];
  /** Điều cần biết trước khi ghi. */
  note?: string;
  /** Có khi loại này đã có màn hình. */
  result?: ImportResult;
}

const OPENING_BALANCE: ImportKindInfo = {
  group: 'Dữ liệu đầu kỳ',
  permissions: ['accounting.opening-balance:create'],
  note: 'Cần có chứng từ số dư đầu kỳ còn ở Nháp. Các dòng của tệp thay toàn bộ phần này của chứng từ.',
  result: { path: '/accounting/opening-balance', label: 'Về số dư đầu kỳ' },
};

/**
 * Phần giao diện tự biết về từng loại tệp nhập; tên gọi, cột và số dòng tối đa lấy từ lõi (`GET /api/import-kinds`).
 * `scripts/import-kinds.test.mjs` đối chiếu với các `ImportTarget` của lõi: thêm loại, đổi quyền mà quên dòng ở đây thì đỏ.
 */
const IMPORT_KINDS: Readonly<Record<string, ImportKindInfo>> = {
  // Danh mục
  CUSTOMER: {
    group: 'Danh mục',
    permissions: ['masterdata.customer:create'],
    note: 'Khách hàng nhập xong ở trạng thái Chờ duyệt. Bạn không tự duyệt được, cần một người khác duyệt.',
    result: { path: '/masterdata/customers', query: { status: 'DRAFT' }, label: 'Xem khách hàng chờ duyệt' },
  },
  SUPPLIER: {
    group: 'Danh mục',
    permissions: ['masterdata.supplier:create'],
    note: 'Nhà cung cấp nhập xong ở trạng thái Chờ duyệt. Bạn không tự duyệt được, cần một người khác duyệt.',
    result: { path: '/masterdata/suppliers', query: { status: 'DRAFT' }, label: 'Xem nhà cung cấp chờ duyệt' },
  },
  ITEM: {
    group: 'Danh mục',
    permissions: ['masterdata.item:create'],
    note: 'Mã, loại, đơn vị tính cơ sở và cách theo dõi của mặt hàng không đổi được sau khi ghi.',
    result: { path: '/masterdata/items', label: 'Xem mặt hàng' },
  },
  ITEM_BARCODE: {
    group: 'Danh mục',
    permissions: ['masterdata.item:update'],
    result: { path: '/masterdata/items', label: 'Xem mặt hàng' },
  },
  WAREHOUSE: {
    group: 'Danh mục',
    permissions: ['masterdata.warehouse:create'],
    result: { path: '/masterdata/warehouses', label: 'Xem kho' },
  },
  LOCATION: {
    group: 'Danh mục',
    permissions: ['masterdata.location:create'],
    result: { path: '/masterdata/warehouses', label: 'Xem kho' },
  },
  // Kho
  ITEM_WAREHOUSE_SETTING: { group: 'Kho', permissions: ['inventory.item-setting:update'] },
  // Sản xuất
  BOM: {
    group: 'Sản xuất',
    permissions: ['manufacturing.bom:create'],
    note: 'Định mức nhập xong ở Nháp, phải đưa vào dùng thì mới có hiệu lực.',
  },
  ROUTING: {
    group: 'Sản xuất',
    permissions: ['manufacturing.routing:create'],
    note: 'Quy trình nhập xong ở Nháp, phải đưa vào dùng thì mới có hiệu lực.',
  },
  // Bảo trì
  EQUIPMENT: { group: 'Bảo trì', permissions: ['maintenance.equipment:create'] },
  MAINTENANCE_PLAN: { group: 'Bảo trì', permissions: ['maintenance.plan:create'] },
  // Nhân sự
  EMPLOYEE: { group: 'Nhân sự', permissions: ['hr.employee:create'] },
  EMPLOYEE_PROFILE: {
    group: 'Nhân sự',
    permissions: ['hr.employee:update', 'hr.employee-private:update', 'hr.employee-bank-account:update'],
    note: 'Tệp này bổ sung hồ sơ cho nhân viên đã có. Ô để trống thì giữ thông tin cũ.',
  },
  DEPENDENT: { group: 'Nhân sự', permissions: ['hr.dependent:update'] },
  CONTRACT: {
    group: 'Nhân sự',
    permissions: ['hr.contract:create'],
    note: 'Hợp đồng nhập xong ở Nháp, vẫn phải gửi duyệt.',
  },
  TIMESHEET: {
    group: 'Nhân sự',
    permissions: ['hr.timesheet:create'],
    note: 'Công được ghi vào bảng công còn ở Nháp.',
  },
  TIME_CARD: { group: 'Nhân sự', permissions: ['hr.time-card:create'] },
  SHIFT_ASSIGNMENT: { group: 'Nhân sự', permissions: ['hr.shift-assignment:create'] },
  TIME_PUNCH: {
    group: 'Nhân sự',
    permissions: ['hr.time-punch:create'],
    note: 'Lượt quẹt đã có thì được bỏ qua, nên nạp lại tệp có phần trùng vẫn được.',
  },
  LEAVE_ENTITLEMENT: { group: 'Nhân sự', permissions: ['hr.leave:create'] },
  PAY_INPUT: { group: 'Nhân sự', permissions: ['hr.payroll:create', 'hr.payroll:update', 'hr.salary:read'] },
  // Dữ liệu đầu kỳ
  OPENING_ACCOUNT: OPENING_BALANCE,
  OPENING_OPEN_ITEM: OPENING_BALANCE,
  OPENING_FIXED_ASSET: OPENING_BALANCE,
  OPENING_DEFERRED_EXPENSE: OPENING_BALANCE,
  OPENING_WIP: OPENING_BALANCE,
  OPENING_STOCK: {
    group: 'Dữ liệu đầu kỳ',
    permissions: ['inventory.stock-move:create'],
    note: 'Mỗi kho thành một phiếu nhập kho ở Nháp, vẫn phải gửi duyệt.',
  },
  OPENING_SALES_ORDER: {
    group: 'Dữ liệu đầu kỳ',
    permissions: ['sales.order:create'],
    note: 'Đơn nhập xong ở Nháp và không sửa được, sai thì xóa rồi nhập lại. Vẫn phải gửi duyệt.',
  },
  OPENING_PURCHASE_ORDER: {
    group: 'Dữ liệu đầu kỳ',
    permissions: ['purchasing.order:create'],
    note: 'Đơn nhập xong ở Nháp, vẫn phải gửi duyệt.',
  },
  OPENING_PRODUCTION_ORDER: {
    group: 'Dữ liệu đầu kỳ',
    permissions: ['manufacturing.order:create'],
    note: 'Lệnh nhập xong ở Nháp và không sửa được, sai thì xóa rồi nhập lại. Vẫn phải gửi duyệt.',
  },
  TAX_OPENING: {
    group: 'Dữ liệu đầu kỳ',
    permissions: ['hr.payroll:create', 'hr.payroll:update', 'hr.salary:read'],
    note: 'Phải nhập trước khi duyệt bảng lương đầu tiên của năm.',
  },
};

const UNKNOWN: ImportKindInfo = { group: 'Khác', permissions: [] };

/** Loại lạ (lõi mới hơn giao diện) vẫn nhập được, nằm ở nhóm "Khác". */
export function importKindInfo(kind: string): ImportKindInfo {
  return (Object.hasOwn(IMPORT_KINDS, kind) ? IMPORT_KINDS[kind] : undefined) ?? UNKNOWN;
}
