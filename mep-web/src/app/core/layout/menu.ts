import type { MepMenuItem } from '@ui/shell';
import type { MepModuleInfo, MepModulePage } from './app-module';

/** Phần của `SessionStore` cần để dựng menu. */
export interface MenuPermissions {
  canAnyInModule(module: string): boolean;
  can(code: string): boolean;
}

/** Các trang của phân hệ mà người dùng mở được. */
export function visiblePages(item: MepModuleInfo, session: Pick<MenuPermissions, 'can'>): MepModulePage[] {
  return (item.pages ?? []).filter((page) => session.can(page.permission));
}

/**
 * Menu của shell: chỉ các phân hệ mà người dùng có ít nhất một quyền (`<code>.*`), theo thứ tự của danh mục. Hàm thuần;
 * phân hệ có trang mở được thì là một nhóm với các trang đó. Chỉ ẩn lối vào: lõi và guard route
 * (`requireModule`) vẫn là chốt chặn.
 */
export function buildMenu(modules: readonly MepModuleInfo[], session: MenuPermissions): MepMenuItem[] {
  return modules
    .filter((item) => session.canAnyInModule(item.code))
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
