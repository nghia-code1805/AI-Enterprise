import type { PermissionView } from '@api/generated';

const ACTIONS = ['read', 'create', 'update', 'approve', 'cancel', 'export', 'post', 'reopen'];

/** Chức năng không có quyền xem riêng: xem bằng quyền của chức năng khác. */
const READ_ELSEWHERE: Readonly<Record<string, string>> = {
  'masterdata.customer-credit-limit': 'masterdata.customer:read',
  'hr.employee-pin': 'hr.employee:read',
};

export interface PermissionGroup {
  module: string;
  permissions: readonly PermissionView[];
}

/** Xếp quyền theo phân hệ (thứ tự của menu), trong phân hệ theo chức năng rồi hành động: xem, lập, sửa, duyệt… */
export function groupPermissions(
  permissions: readonly PermissionView[],
  modules: readonly { code: string }[],
): PermissionGroup[] {
  const rank = (list: readonly string[], value: string): number => {
    const index = list.indexOf(value);
    return index === -1 ? list.length : index;
  };
  const order = modules.map(({ code }) => code);
  const groups = new Map<string, PermissionView[]>();
  for (const permission of permissions) {
    groups.set(permission.module, [...(groups.get(permission.module) ?? []), permission]);
  }
  return Array.from(groups, ([module, list]) => ({
    module,
    permissions: list.sort(
      (a, b) => a.feature.localeCompare(b.feature) || rank(ACTIONS, a.action) - rank(ACTIONS, b.action),
    ),
  })).sort((a, b) => rank(order, a.module) - rank(order, b.module) || a.module.localeCompare(b.module));
}

const featureOf = (code: string): string => code.slice(0, code.lastIndexOf(':'));

/** Quyền xem đi kèm một quyền khác; `null` khi chính nó là quyền xem hoặc danh mục không có. */
export function readFor(code: string, known: ReadonlySet<string>): string | null {
  const feature = featureOf(code);
  const read = READ_ELSEWHERE[feature] ?? `${feature}:read`;
  return read === code || !known.has(read) ? null : read;
}

/** Các quyền đang chọn không dùng được nếu bỏ quyền xem `read`. */
export function dependentsOf(read: string, chosen: ReadonlySet<string>, known: ReadonlySet<string>): string[] {
  return Array.from(chosen).filter((code) => readFor(code, known) === read);
}

export interface PermissionChange {
  added: string[];
  removed: string[];
}

export function changeOf(before: readonly string[], after: ReadonlySet<string>): PermissionChange {
  return {
    added: Array.from(after)
      .filter((code) => !before.includes(code))
      .sort(),
    removed: before.filter((code) => !after.has(code)).sort(),
  };
}
