import type { MepMenuItem } from '@ui/shell';
import type { MepModuleInfo } from './app-module';

/**
 * Menu của shell: chỉ các phân hệ mà người dùng có ít nhất một quyền (`<code>.*`), theo thứ tự của danh mục. Hàm thuần;
 * `session` chỉ cần `canAnyInModule` (SessionStore thật hay giả đều được). Chỉ ẩn lối vào: lõi và guard route
 * (`requireModule`) vẫn là chốt chặn.
 */
export function buildMenu(
  modules: readonly MepModuleInfo[],
  session: { canAnyInModule(module: string): boolean },
): MepMenuItem[] {
  return modules
    .filter((item) => session.canAnyInModule(item.code))
    .map((item) => ({ label: item.label, routerLink: `/${item.code}`, icon: item.icon }));
}
