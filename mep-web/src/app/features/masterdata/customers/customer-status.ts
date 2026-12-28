import type { CreditLimitChangeStatus, IdentityChangeStatus, PartnerStatus } from '@api/generated';
import type { MepOption, MepTagView } from '@ui';

/** Trạng thái của khách hàng. `DRAFT` hiện là "Chờ duyệt": bản mới tạo đã nằm sẵn ở hàng chờ, không có bước trình. */
export const CUSTOMER_STATUS: Readonly<Record<PartnerStatus, MepTagView>> = {
  DRAFT: { label: 'Chờ duyệt', tone: 'waiting' },
  ACTIVE: { label: 'Đang dùng', tone: 'good' },
  INACTIVE: { label: 'Ngừng dùng', tone: 'neutral' },
  CANCELLED: { label: 'Đã hủy', tone: 'neutral' },
};

export const CUSTOMER_STATUS_OPTIONS: readonly MepOption[] = Object.entries(CUSTOMER_STATUS).map(([value, view]) => ({
  value,
  label: view.label,
}));

export function isCustomerStatus(value: string | undefined): value is PartnerStatus {
  return value !== undefined && Object.hasOwn(CUSTOMER_STATUS, value);
}

/** Trạng thái của đề nghị tăng hạn mức và đề nghị sửa tên, mã số thuế. */
export const CHANGE_STATUS: Readonly<Record<CreditLimitChangeStatus | IdentityChangeStatus, MepTagView>> = {
  PENDING: { label: 'Chờ duyệt', tone: 'waiting' },
  APPROVED: { label: 'Đã duyệt', tone: 'good' },
  REJECTED: { label: 'Từ chối', tone: 'bad' },
  CANCELLED: { label: 'Đã hủy', tone: 'neutral' },
};
