import type { AccountRequestStatus, AccountRequestType, AppUserStatus } from '@api/generated';
import type { MepOption, MepTagView } from '@ui';

export const USER_STATUS: Readonly<Record<AppUserStatus, MepTagView>> = {
  ACTIVE: { label: 'Đang dùng', tone: 'good' },
  DISABLED: { label: 'Đã khóa', tone: 'neutral' },
};

export const REQUEST_TYPE: Readonly<Record<AccountRequestType, string>> = {
  CREATE_USER: 'Tạo tài khoản',
  DISABLE_USER: 'Khóa tài khoản',
  ENABLE_USER: 'Mở lại tài khoản',
};

export const REQUEST_STATUS: Readonly<Record<AccountRequestStatus, MepTagView>> = {
  PENDING: { label: 'Đang chờ', tone: 'waiting' },
  CLAIMED: { label: 'Đang làm', tone: 'waiting' },
  DONE: { label: 'Đã xong', tone: 'good' },
  REJECTED: { label: 'Bị từ chối', tone: 'bad' },
};

/** Lựa chọn của ô chọn trạng thái từ bảng nhãn. */
export const statusOptions = (tags: Readonly<Record<string, MepTagView>>): MepOption[] =>
  Object.entries(tags).map(([value, { label }]) => ({ value, label }));

/** Kiểm một chuỗi từ địa chỉ trang hay ô chọn có phải giá trị đã biết. */
export const isKeyOf =
  <K extends string>(names: Readonly<Record<K, unknown>>) =>
  (value: string | null | undefined): value is K =>
    typeof value === 'string' && Object.hasOwn(names, value);

/** Nhắc sau mỗi lần đổi quyền: lõi giữ quyền trong bộ nhớ đệm một phút. */
export const EFFECT_NOTE = 'Có hiệu lực trong khoảng một phút.';
