/**
 * Cổng công khai thứ hai của `mep-ui`, **chỉ cho phần chạy lúc khởi động**: những gì gốc ứng dụng (`app.ts`,
 * `app.config.ts`) và shell cần ngay từ gói đầu (cấu hình PrimeNG, nơi hiện thông báo, menu, breadcrumb).
 *
 * Lý do tách khỏi `index.ts`: gói đầu mà import `index.ts` (barrel) bằng giá trị thì bundler kéo **mọi** thành phần của
 * barrel (bảng, tra cứu, `AutoComplete`, `Scroller`…, hơn 500 kB) vào gói đầu ngay khi một feature lazy dùng một thành phần
 * trong đó, vì barrel đã nằm trong gói đầu (đo ở M7 task 13: gói đầu 0,9 MB → 1,5 MB). Với cổng này, chỉ code lazy
 * (feature, `dev`) import `@ui` (`index.ts`), nên phần nặng nằm ở chunk lazy tương ứng.
 *
 * Quy tắc: `core` và gốc ứng dụng import **giá trị** từ `@ui/shell`; `import type` từ `@ui` vẫn được (xóa lúc biên dịch).
 * Mọi thứ ở đây cũng được `index.ts` xuất lại, nên feature chỉ cần `@ui`.
 */
export { MepBreadcrumb, type MepBreadcrumbItem } from './layout/mep-breadcrumb';
export { MepNavMenu, type MepMenuItem } from './layout/mep-nav-menu';
export { MepNotifyHost } from './notify/mep-notify-host';
export { type MepUiOptions, provideMepUi } from './provide-mep-ui';
