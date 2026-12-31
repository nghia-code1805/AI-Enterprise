import type { MepMenuItem } from '@ui/shell';
import type { MepModuleInfo, MepModulePage } from './app-module';

/** Phần của `SessionStore` cần để dựng menu. */
export interface MenuPermissions {
  canAnyInModule(module: string): boolean;
  can(code: string): boolean;
  canEverywhere(code: string): boolean;
}

/** Các trang của phân hệ mà người dùng mở được. */
export function visiblePages(item: MepModuleInfo, session: Omit<MenuPermissions, 'canAnyInModule'>): MepModulePage[] {
  return (item.pages ?? []).filter(({ permission, wholeTenant }) =>
    (typeof permission === 'string' ? [permission] : permission).some((code) =>
      wholeTenant ? session.canEverywhere(code) : session.can(code),
    ),
  );
}

/**
 * Các mục đầu của menu, không thuộc phân hệ nào. `waiting` là số việc chờ duyệt, `undefined` khi người dùng không duyệt gì;
 * `imports` là có nhập được từ tệp hay không.
 */
export function workMenu(waiting: string | null | undefined, imports = false): MepMenuItem[] {
  const home: MepMenuItem = { label: 'Trang chủ', routerLink: '/', icon: 'pi pi-home', exact: true };
  const upload: MepMenuItem[] = imports ? [{ label: 'Nhập từ tệp', routerLink: '/imports', icon: 'pi pi-upload' }] : [];
  if (waiting === undefined) {
    return [home, ...upload];
  }
  const approvals: MepMenuItem = { label: 'Chờ duyệt', routerLink: '/approvals', icon: 'pi pi-inbox' };
  return [
    home,
    waiting === null ? approvals : { ...approvals, badge: { text: waiting, label: 'việc đang chờ' } },
    ...upload,
  ];
}

/**
 * Menu của shell: các phân hệ mà người dùng mở được một trang, và các phân hệ chưa làm xong mà người dùng có ít nhất một quyền
 * (`<code>.*`), theo thứ tự của danh mục. Hàm thuần; phân hệ có trang mở được thì là một nhóm với các trang đó. Chỉ ẩn lối vào: lõi và guard route
 * (`requireModule`) vẫn là chốt chặn.
 */
export function buildMenu(modules: readonly MepModuleInfo[], session: MenuPermissions): MepMenuItem[] {
  return modules
    .filter((item) => visiblePages(item, session).length > 0 || (!item.complete && session.canAnyInModule(item.code)))
    .map((item) => {
      const pages = visiblePages(item, session);
      const entry: MepMenuItem = { label: item.label, routerLink: `/${item.code}`, icon: item.icon };
      return pages.length === 0
        ? entry
        : {
            ...entry,
            children: pages.map((page) => ({ label: page.label, routerLink: `/${item.code}/${page.path}` })),
          };
    });
}
