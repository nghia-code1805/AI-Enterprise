import type { MasterStatus } from '@api/generated';
import type { MepOption, MepTagView } from '@ui';

/** Nhãn trạng thái của danh mục không có bước duyệt. */
export const MASTER_STATUS: Readonly<Record<MasterStatus, MepTagView>> = {
  ACTIVE: { label: 'Đang dùng', tone: 'good' },
  INACTIVE: { label: 'Ngừng dùng', tone: 'neutral' },
};

export const MASTER_STATUS_OPTIONS: readonly MepOption[] = optionsOf({
  ACTIVE: MASTER_STATUS.ACTIVE.label,
  INACTIVE: MASTER_STATUS.INACTIVE.label,
});

/** Bộ lọc chung của danh mục. */
export interface MasterFilter {
  q?: string;
  status?: MasterStatus;
}

export const isMasterStatus = isKeyOf(MASTER_STATUS);

/** Đọc bộ lọc chung từ địa chỉ trang; trạng thái lạ thì bỏ. */
export function readMasterFilter({ q, status }: Partial<Record<string, string>>): MasterFilter {
  return { ...(q === undefined ? {} : { q }), ...(isMasterStatus(status) ? { status } : {}) };
}

/** Lựa chọn của `mep-select` từ bảng tên. */
export function optionsOf(names: Readonly<Record<string, string>>): MepOption[] {
  return Object.entries(names).map(([value, label]) => ({ value, label }));
}

/** Kiểm một chuỗi (từ địa chỉ trang, từ ô chọn) có phải giá trị đã biết. */
export function isKeyOf<K extends string>(names: Readonly<Record<K, unknown>>) {
  return (value: string | null | undefined): value is K => typeof value === 'string' && Object.hasOwn(names, value);
}
