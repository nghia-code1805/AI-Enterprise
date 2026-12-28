import type { CreditLimitChangeStatus, IdentityChangeStatus, PartnerStatus } from '@api/generated';
import type { ListUrlConfig } from '@core/state';
import type { MepOption, MepTagView } from '@ui';

/** Trạng thái của khách hàng và nhà cung cấp. `DRAFT` hiện là "Chờ duyệt": bản mới tạo đã nằm sẵn ở hàng chờ, không có bước trình. */
export const PARTNER_STATUS: Readonly<Record<PartnerStatus, MepTagView>> = {
  DRAFT: { label: 'Chờ duyệt', tone: 'waiting' },
  ACTIVE: { label: 'Đang dùng', tone: 'good' },
  INACTIVE: { label: 'Ngừng dùng', tone: 'neutral' },
  CANCELLED: { label: 'Đã hủy', tone: 'neutral' },
};

export const PARTNER_STATUS_OPTIONS: readonly MepOption[] = Object.entries(PARTNER_STATUS).map(([value, view]) => ({
  value,
  label: view.label,
}));

export function isPartnerStatus(value: string | undefined): value is PartnerStatus {
  return value !== undefined && Object.hasOwn(PARTNER_STATUS, value);
}

export interface PartnerFilter {
  q?: string;
  status?: PartnerStatus;
}

export const PARTNER_LIST_URL: ListUrlConfig<PartnerFilter> = {
  filterKeys: ['q', 'status'],
  sorts: ['code', 'name', 'createdAt'],
  readFilter: ({ q, status }) => ({
    ...(q === undefined ? {} : { q }),
    ...(isPartnerStatus(status) ? { status } : {}),
  }),
};

/** Trạng thái của đề nghị tăng hạn mức và đề nghị sửa tên, mã số thuế. */
export const CHANGE_STATUS: Readonly<Record<CreditLimitChangeStatus | IdentityChangeStatus, MepTagView>> = {
  PENDING: { label: 'Chờ duyệt', tone: 'waiting' },
  APPROVED: { label: 'Đã duyệt', tone: 'good' },
  REJECTED: { label: 'Từ chối', tone: 'bad' },
  CANCELLED: { label: 'Đã hủy', tone: 'neutral' },
};

/** Đánh giá nhà cung cấp: 1 là kém, 5 là tốt. */
export const RATINGS: readonly MepOption[] = [
  { value: '5', label: '5 (tốt)' },
  { value: '4', label: '4' },
  { value: '3', label: '3' },
  { value: '2', label: '2' },
  { value: '1', label: '1 (kém)' },
];
