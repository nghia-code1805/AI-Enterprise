import { InjectionToken } from '@angular/core';
import type { PartnerKind, PartnerStatus } from '@api/generated';

/** Phần chung của khách hàng và nhà cung cấp mà các thẻ, form và khung trang dùng. */
export interface PartnerView {
  id: string;
  code: string;
  name: string;
  taxCode: string | null;
  address: string | null;
  paymentTermDays: number;
  /** Chỉ nhà cung cấp có. */
  rating?: number | null;
  status: PartnerStatus;
  createdBy: string | null;
  updatedBy: string | null;
  approvedBy: string | null;
}

export interface PartnerMeta {
  kind: PartnerKind;
  /** Tên loại, viết thường: "khách hàng". */
  noun: string;
  /** Tên trang danh sách. */
  label: string;
  path: string;
  /** Phần đầu của mã quyền: `masterdata.customer`. */
  permission: string;
  bankPermission: string;
  /** Hậu quả của việc duyệt, ngừng dùng, hiện ở hộp thoại hỏi. */
  approveMessage: string;
  deactivateMessage: string;
}

/** Trang đang nói về khách hàng hay nhà cung cấp; cấp ở component của trang, các thẻ bên trong đọc lại. */
export const PARTNER = new InjectionToken<PartnerMeta>('PARTNER');

export const CUSTOMER_META: PartnerMeta = {
  kind: 'CUSTOMER',
  noun: 'khách hàng',
  label: 'Khách hàng',
  path: '/masterdata/customers',
  permission: 'masterdata.customer',
  bankPermission: 'masterdata.customer-bank-account',
  approveMessage:
    'Duyệt xong thì lập được báo giá, đơn bán cho khách hàng này, và tên, mã số thuế không sửa thẳng được nữa.',
  deactivateMessage: 'Khách hàng không còn chọn được ở chứng từ mới. Chứng từ đã có giữ nguyên.',
};

export const SUPPLIER_META: PartnerMeta = {
  kind: 'SUPPLIER',
  noun: 'nhà cung cấp',
  label: 'Nhà cung cấp',
  path: '/masterdata/suppliers',
  permission: 'masterdata.supplier',
  bankPermission: 'masterdata.supplier-bank-account',
  approveMessage:
    'Duyệt xong thì lập được đơn mua, phiếu chi cho nhà cung cấp này, và tên, mã số thuế không sửa thẳng được nữa.',
  deactivateMessage: 'Nhà cung cấp không còn chọn được ở chứng từ mới. Chứng từ đã có giữ nguyên.',
};
