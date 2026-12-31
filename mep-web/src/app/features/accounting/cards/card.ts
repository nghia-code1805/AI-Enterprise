import { InjectionToken } from '@angular/core';
import type {
  DeferredExpenseStatus,
  DeferredExpenseView,
  DocumentStatus,
  FixedAssetStatus,
  FixedAssetView,
} from '@api/generated';
import type { LabelKind } from '@shared/labels';
import type { MepColumn, MepTagView } from '@ui';

/**
 * Tài sản cố định và chi phí chờ phân bổ có cùng khuôn: một **thẻ** mang nguyên giá và phần đã tính vào chi phí, sinh ra từ một **chứng từ
 * ghi nhận** mỗi chứng từ một thẻ. Các trang ở thư mục này dùng chung cho cả hai; phần khác nhau nằm ở `CardMeta` và `CardApi`.
 */
export type CardKind = 'FIXED_ASSET' | 'DEFERRED_EXPENSE';

export type CardStatus = FixedAssetStatus | DeferredExpenseStatus;

/** Dòng của danh sách thẻ, đúng tên trường của lõi vì cũng là tên để sắp xếp. */
export type CardRow = FixedAssetView | DeferredExpenseView;

/** Một thẻ, gọi tên chung cho cả hai loại. */
export interface Card {
  id: string;
  code: string;
  name: string;
  orgUnitId: string;
  status: CardStatus;
  total: string;
  used: string;
  remaining: string;
  months: number;
  /** Ngày đưa vào sử dụng, hoặc tháng bắt đầu phân bổ. */
  start: string;
  /** Tháng bắt đầu khấu hao; chỉ tài sản có. */
  firstRun: string | null;
  account: string;
  accumulatedAccount: string | null;
  expenseAccount: string;
  /** Chứng từ sinh ra thẻ; `null` là thẻ nhập số dư đầu kỳ. */
  source: { type: string; id: string } | null;
  /** Ngày ghi giảm hoặc kết thúc sớm, và chứng từ ghi giảm. */
  closedOn: string | null;
  disposalId: string | null;
  cancelledOn: string | null;
  /** Chứng từ đảo đã làm thẻ hết hiệu lực. */
  cancelDocId: string | null;
}

export interface CardChanges {
  name: string;
  orgUnitId: string;
  expenseAccount: string;
}

/** Nội dung nhập của chứng từ ghi nhận. */
export interface SourceContent {
  orgUnitId: string;
  docDate: string;
  supplierId: string;
  invoiceNo: string | null;
  invoiceDate: string | null;
  code: string;
  name: string;
  cardOrgUnitId: string;
  account: string;
  accumulatedAccount: string | null;
  expenseAccount: string;
  vatAccount: string | null;
  amount: string;
  vatAmount: string | null;
  months: number;
  start: string;
  description: string;
}

export interface SourceDocument extends SourceContent {
  id: string;
  docNo: string | null;
  status: DocumentStatus;
  reversalOfId: string | null;
  reversedById: string | null;
}

export interface CardTab {
  key: 'cards' | 'sources' | 'disposals';
  label: string;
  path: string;
  permission: string;
}

export interface CardMeta {
  kind: CardKind;
  /** Tên trang danh sách thẻ. */
  title: string;
  path: string;
  tabs: readonly CardTab[];
  intro: string;
  /** Tham số của trang lập chứng từ ghi giảm để chọn sẵn thẻ. */
  disposalParam: 'asset' | 'expense';
  updatePermission: string;
  columns: readonly MepColumn<CardRow>[];
  sorts: readonly string[];
  labelKind: LabelKind;
  names: {
    card: string;
    total: string;
    used: string;
    remaining: string;
    months: string;
    start: string;
    startHint: string;
    account: string;
    accountHint: string;
    expenseAccount: string;
    unit: string;
    closedOn: string;
  };
  source: {
    type: string;
    /** Tên loại, viết hoa chữ đầu. */
    noun: string;
    label: string;
    path: string;
    /** Phần đầu của mã quyền. */
    permission: string;
    addLabel: string;
    approveMessage: string;
    accountPrefixes: readonly string[];
    /** Tài khoản điền sẵn khi lập mới. */
    account: string | null;
    vatAccount: string;
    /** Tên ô của lõi → tên ô trên form. */
    fields: Readonly<Record<string, string>>;
  };
}

/** Trang đang nói về tài sản cố định hay chi phí chờ phân bổ; cấp ở route. */
export const CARD = new InjectionToken<CardMeta>('CARD');

export const CARD_STATUS: Readonly<Record<CardStatus, MepTagView>> = {
  ACTIVE: { label: 'Đang dùng', tone: 'good' },
  DISPOSED: { label: 'Đã ghi giảm', tone: 'neutral' },
  ENDED: { label: 'Đã kết thúc sớm', tone: 'neutral' },
  CANCELLED: { label: 'Đã hủy', tone: 'neutral' },
};

/** Chứng từ ghi giảm dùng chung cho cả hai loại thẻ, nằm ở mục Tài sản cố định. */
export const DISPOSAL_PATH = '/accounting/fixed-assets/disposals';
export const DISPOSAL_CREATE = 'accounting.asset-disposal:create';

const DISPOSALS: CardTab = {
  key: 'disposals',
  label: 'Ghi giảm',
  path: DISPOSAL_PATH,
  permission: 'accounting.asset-disposal:read',
};

export const ASSET_META: CardMeta = {
  kind: 'FIXED_ASSET',
  title: 'Tài sản cố định',
  path: '/accounting/fixed-assets',
  tabs: [
    {
      key: 'cards',
      label: 'Thẻ tài sản',
      path: '/accounting/fixed-assets',
      permission: 'accounting.fixed-asset:read',
    },
    {
      key: 'sources',
      label: 'Ghi tăng',
      path: '/accounting/fixed-assets/acquisitions',
      permission: 'accounting.asset-acquisition:read',
    },
    DISPOSALS,
  ],
  intro: 'Thẻ có khi chứng từ ghi tăng, hóa đơn mua tài sản hoặc số dư đầu kỳ được duyệt.',
  disposalParam: 'asset',
  updatePermission: 'accounting.fixed-asset:update',
  columns: [
    { field: 'code', header: 'Mã', sortable: true },
    { field: 'name', header: 'Tên', sortable: true },
    { field: 'orgUnitId', header: 'Bộ phận sử dụng', type: 'ref', refKind: 'ORG_UNIT' },
    { field: 'inServiceDate', header: 'Đưa vào sử dụng', type: 'date', sortable: true },
    { field: 'originalCost', header: 'Nguyên giá', type: 'money', sortable: true },
    { field: 'accumulatedDepreciation', header: 'Đã khấu hao', type: 'money' },
    { field: 'netBookValue', header: 'Giá trị còn lại', type: 'money' },
    { field: 'status', header: 'Trạng thái', type: 'tag', tags: CARD_STATUS },
  ],
  sorts: ['code', 'name', 'inServiceDate', 'originalCost'],
  labelKind: 'FIXED_ASSET',
  names: {
    card: 'thẻ tài sản',
    total: 'Nguyên giá',
    used: 'Đã khấu hao',
    remaining: 'Giá trị còn lại',
    months: 'Số tháng sử dụng',
    start: 'Ngày đưa vào sử dụng',
    startHint: 'Khấu hao tính từ tháng sau.',
    account: 'Tài khoản nguyên giá',
    accountHint: '211 hữu hình, 213 vô hình',
    expenseAccount: 'Chi phí khấu hao vào tài khoản',
    unit: 'Bộ phận sử dụng',
    closedOn: 'Ngày ghi giảm',
  },
  source: {
    type: 'ASSET_ACQUISITION',
    noun: 'Chứng từ ghi tăng',
    label: 'Ghi tăng tài sản',
    path: '/accounting/fixed-assets/acquisitions',
    permission: 'accounting.asset-acquisition',
    addLabel: 'Lập chứng từ ghi tăng',
    approveMessage: 'Duyệt xong thì ghi sổ, ghi nợ nhà cung cấp và có thẻ tài sản ngay; muốn bỏ thì lập phiếu đảo.',
    accountPrefixes: ['211', '213'],
    account: null,
    vatAccount: '1332',
    fields: {
      assetCode: 'code',
      assetName: 'name',
      assetOrgUnitId: 'cardOrgUnitId',
      assetAccount: 'account',
      cost: 'amount',
      usefulLifeMonths: 'months',
      inServiceDate: 'start',
    },
  },
};

export const EXPENSE_META: CardMeta = {
  kind: 'DEFERRED_EXPENSE',
  title: 'Chi phí chờ phân bổ',
  path: '/accounting/deferred-expenses',
  tabs: [
    {
      key: 'cards',
      label: 'Thẻ chi phí',
      path: '/accounting/deferred-expenses',
      permission: 'accounting.deferred-expense:read',
    },
    {
      key: 'sources',
      label: 'Ghi nhận',
      path: '/accounting/deferred-expenses/recognitions',
      permission: 'accounting.expense-recognition:read',
    },
  ],
  intro: 'Khoản chi một lần nhưng tính vào chi phí nhiều tháng: tiền thuê, bảo hiểm, công cụ dụng cụ, sửa chữa lớn.',
  disposalParam: 'expense',
  updatePermission: 'accounting.deferred-expense:update',
  columns: [
    { field: 'code', header: 'Mã', sortable: true },
    { field: 'name', header: 'Tên', sortable: true },
    { field: 'orgUnitId', header: 'Bộ phận chịu chi phí', type: 'ref', refKind: 'ORG_UNIT' },
    { field: 'allocationStart', header: 'Phân bổ từ', type: 'date', sortable: true },
    { field: 'totalAmount', header: 'Tổng chi phí', type: 'money', sortable: true },
    { field: 'allocatedAmount', header: 'Đã phân bổ', type: 'money' },
    { field: 'remainingAmount', header: 'Còn lại', type: 'money' },
    { field: 'status', header: 'Trạng thái', type: 'tag', tags: CARD_STATUS },
  ],
  sorts: ['code', 'name', 'allocationStart', 'totalAmount'],
  labelKind: 'DEFERRED_EXPENSE',
  names: {
    card: 'thẻ chi phí',
    total: 'Tổng chi phí',
    used: 'Đã phân bổ',
    remaining: 'Còn lại',
    months: 'Số tháng phân bổ',
    start: 'Phân bổ từ tháng của ngày',
    startHint: 'Ngày bất kỳ trong tháng đầu tiên; không trước tháng của ngày chứng từ.',
    account: 'Tài khoản chờ phân bổ',
    accountHint: '242',
    expenseAccount: 'Phân bổ vào tài khoản',
    unit: 'Bộ phận chịu chi phí',
    closedOn: 'Ngày kết thúc sớm',
  },
  source: {
    type: 'DEFERRED_EXPENSE_RECOGNITION',
    noun: 'Chứng từ ghi nhận',
    label: 'Ghi nhận chi phí',
    path: '/accounting/deferred-expenses/recognitions',
    permission: 'accounting.expense-recognition',
    addLabel: 'Ghi nhận chi phí',
    approveMessage: 'Duyệt xong thì ghi sổ, ghi nợ nhà cung cấp và có thẻ chi phí ngay; muốn bỏ thì lập phiếu đảo.',
    accountPrefixes: ['242'],
    account: '242',
    vatAccount: '1331',
    fields: {
      cardCode: 'code',
      cardName: 'name',
      deferredAccount: 'account',
      periods: 'months',
      allocationStart: 'start',
    },
  },
};
