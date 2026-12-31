import type { DocumentParty } from '@api/generated';

/** Địa chỉ trang của một việc: đường dẫn, và tham số khi việc nằm ở một thẻ của trang. */
export interface WorkLink {
  path: string;
  query?: Record<string, string>;
}

/** Một việc trong hàng chờ duyệt hay danh sách chứng từ của tôi. */
export interface WorkRef {
  type: string;
  id: string;
  party: DocumentParty | null;
}

interface WorkType {
  label: string;
  /** Có khi loại này đã có màn hình. */
  link?: (work: WorkRef) => WorkLink | null;
}

const PARTNER_PATH: Readonly<Record<string, string>> = {
  CUSTOMER: '/masterdata/customers',
  SUPPLIER: '/masterdata/suppliers',
};

const partnerTab =
  (tab: string) =>
  ({ party }: WorkRef): WorkLink | null => {
    const path = party === null || !Object.hasOwn(PARTNER_PATH, party.kind) ? undefined : PARTNER_PATH[party.kind];
    return path === undefined || party === null ? null : { path: `${path}/${party.id}`, query: { tab } };
  };

const stockMove = ({ id }: WorkRef): WorkLink => ({ path: `/inventory/moves/${id}` });

/**
 * Tên gọi của mọi loại chứng từ, loại luồng duyệt ngoại lệ và loại việc chờ duyệt mà lõi trả về, và trang mở được nó. Làm xong màn hình của một loại thì thêm
 * `link` ở đây. `scripts/work-types.test.mjs` đối chiếu với các lớp chứng từ của lõi: thêm loại mới mà quên dòng ở đây thì đỏ.
 */
const WORK_TYPES: Readonly<Record<string, WorkType>> = {
  // Danh mục
  CUSTOMER: { label: 'Khách hàng mới', link: ({ id }) => ({ path: `/masterdata/customers/${id}` }) },
  SUPPLIER: { label: 'Nhà cung cấp mới', link: ({ id }) => ({ path: `/masterdata/suppliers/${id}` }) },
  CUSTOMER_SUPPLIER_LINK: {
    label: 'Liên kết bù trừ',
    link: ({ id }) => ({ path: `/masterdata/partner-links/${id}` }),
  },
  CUSTOMER_CREDIT_LIMIT_CHANGE: { label: 'Tăng hạn mức công nợ', link: partnerTab('credit') },
  PARTNER_IDENTITY_CHANGE: { label: 'Đổi tên, mã số thuế', link: partnerTab('identity') },
  // Bán hàng
  QUOTATION: { label: 'Báo giá', link: ({ id }) => ({ path: `/sales/quotations/${id}` }) },
  SALES_ORDER: { label: 'Đơn bán', link: ({ id }) => ({ path: `/sales/orders/${id}` }) },
  SALES_ORDER_EXCEPTION: { label: 'Đơn bán vượt hạn mức hoặc chiết khấu' },
  SALES_INVOICE: { label: 'Hóa đơn bán', link: ({ id }) => ({ path: `/sales/invoices/${id}` }) },
  SALES_RETURN: { label: 'Hàng bán trả lại, giảm giá', link: ({ id }) => ({ path: `/sales/returns/${id}` }) },
  // Mua hàng
  REQUISITION: { label: 'Đề nghị mua', link: ({ id }) => ({ path: `/purchasing/requisitions/${id}` }) },
  // Không phải chứng từ duyệt, nhưng là một bước giữa đề nghị mua và đơn mua.
  RFQ: { label: 'Yêu cầu báo giá', link: ({ id }) => ({ path: `/purchasing/rfqs/${id}` }) },
  PURCHASE_ORDER: { label: 'Đơn mua', link: ({ id }) => ({ path: `/purchasing/orders/${id}` }) },
  SUPPLIER_INVOICE: { label: 'Hóa đơn mua', link: ({ id }) => ({ path: `/purchasing/invoices/${id}` }) },
  SUPPLIER_CREDIT_NOTE: {
    label: 'Giảm công nợ nhà cung cấp',
    link: ({ id }) => ({ path: `/purchasing/credit-notes/${id}` }),
  },
  // Kho
  STOCK_RECEIPT: { label: 'Phiếu nhập kho', link: stockMove },
  STOCK_ISSUE: { label: 'Phiếu xuất kho', link: stockMove },
  STOCK_ISSUE_OVER_NORM: { label: 'Phiếu xuất kho vượt định mức' },
  STOCK_TRANSFER: { label: 'Phiếu chuyển kho', link: stockMove },
  STOCK_COUNT: { label: 'Kiểm kê kho', link: ({ id }) => ({ path: `/inventory/counts/${id}` }) },
  // Không phải chứng từ duyệt, nhưng là nguồn của phiếu xuất phụ tùng.
  MAINTENANCE_ORDER: { label: 'Phiếu bảo trì' },
  // Tài chính
  RECEIPT: { label: 'Phiếu thu', link: ({ id }) => ({ path: `/finance/receipts/${id}` }) },
  PAYMENT: { label: 'Phiếu chi', link: ({ id }) => ({ path: `/finance/payments/${id}` }) },
  // Kế toán
  JOURNAL_VOUCHER: { label: 'Phiếu kế toán', link: ({ id }) => ({ path: `/accounting/journal-vouchers/${id}` }) },
  NETTING_VOUCHER: { label: 'Bù trừ công nợ', link: ({ id }) => ({ path: `/accounting/nettings/${id}` }) },
  ASSET_ACQUISITION: {
    label: 'Ghi tăng tài sản cố định',
    link: ({ id }) => ({ path: `/accounting/fixed-assets/acquisitions/${id}` }),
  },
  DEPRECIATION_RUN: { label: 'Khấu hao tháng' },
  ASSET_DISPOSAL: {
    label: 'Ghi giảm tài sản',
    link: ({ id }) => ({ path: `/accounting/fixed-assets/disposals/${id}` }),
  },
  DEFERRED_EXPENSE_RECOGNITION: {
    label: 'Ghi nhận chi phí chờ phân bổ',
    link: ({ id }) => ({ path: `/accounting/deferred-expenses/recognitions/${id}` }),
  },
  ALLOCATION_RUN: { label: 'Phân bổ chi phí tháng' },
  VAT_DEDUCTION_RUN: { label: 'Khấu trừ thuế GTGT' },
  FX_REVALUATION_RUN: { label: 'Đánh giá lại ngoại tệ' },
  CLOSING_RUN: { label: 'Kết chuyển cuối tháng' },
  PROFIT_TRANSFER: { label: 'Chuyển lợi nhuận đầu năm' },
  INCOME_TAX_RUN: { label: 'Thuế thu nhập doanh nghiệp' },
  COSTING_RUN: { label: 'Giá thành tháng' },
  // Không phải chứng từ duyệt: bút toán chia lại chênh lệch giá mà lõi ghi khi đảo hóa đơn mua.
  PURCHASE_REVALUATION: { label: 'Chia lại chênh lệch giá mua' },
  OPENING_BALANCE: { label: 'Số dư đầu kỳ', link: ({ id }) => ({ path: `/accounting/opening-balance/${id}` }) },
  // Sản xuất, chất lượng
  PRODUCTION_ORDER: { label: 'Lệnh sản xuất' },
  OPERATION_REPORT: { label: 'Phiếu báo công đoạn' },
  NCR: { label: 'Xử lý hàng không phù hợp' },
  // Nhân sự
  EMPLOYMENT_CONTRACT: { label: 'Hợp đồng lao động' },
  LEAVE_REQUEST: { label: 'Đơn nghỉ' },
  TIMESHEET: { label: 'Bảng công' },
  PAYROLL: { label: 'Bảng lương' },
  SALARY_ADVANCE: { label: 'Tạm ứng lương' },
};

function find(type: string): WorkType | undefined {
  return Object.hasOwn(WORK_TYPES, type) ? WORK_TYPES[type] : undefined;
}

/** Tên gọi của loại; loại lạ (lõi mới hơn giao diện) hiện nguyên mã. */
export function workTypeLabel(type: string): string {
  return find(type)?.label ?? type;
}

/** Trang mở được việc này, hoặc `null` khi loại đó chưa có màn hình. */
export function workLink(work: WorkRef): WorkLink | null {
  return find(work.type)?.link?.(work) ?? null;
}
