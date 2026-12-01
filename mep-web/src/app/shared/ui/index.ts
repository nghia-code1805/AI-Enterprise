/**
 * `mep-ui`: cổng công khai duy nhất của lớp giao diện dùng PrimeNG (quyết định 1 của ADR 0018). Ngoài `shared/ui`
 * chỉ import từ `@ui` (luật `mep/layer-boundaries`); PrimeNG không được import ở bất kỳ đâu ngoài thư mục này và
 * không có kiểu nào của PrimeNG (`MenuItem`, `TableLazyLoadEvent`…) lọt qua file này.
 * `MepNotifier`, preset và bản dịch là chi tiết nội bộ, cấu hình qua `provideMepUi()`.
 */
export { MepApprovalHistory } from './approval-history/mep-approval-history';
export { MepDate } from './date/mep-date';
export { MepDocumentStatus } from './document-status/mep-document-status';
export { MepFieldError } from './field-error/mep-field-error';
export { MepBreadcrumb, type MepBreadcrumbItem } from './layout/mep-breadcrumb';
export { MepNavMenu, type MepMenuItem } from './layout/mep-nav-menu';
export { MepLifecycleActions, type MepLifecycleAction, type MepLifecycleCan } from './lifecycle/mep-lifecycle-actions';
export { MepLookup, type LookupOption } from './lookup/mep-lookup';
export { MepMoney } from './money/mep-money';
export { MepNotifyHost } from './notify/mep-notify-host';
export { type MepUiOptions, provideMepUi } from './provide-mep-ui';
export { MepQuantity } from './quantity/mep-quantity';
export {
  MepDataTable,
  type MepColumn,
  type MepColumnType,
  type MepPageChange,
  type MepSortChange,
} from './table/mep-data-table';
