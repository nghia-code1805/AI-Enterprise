/**
 * `mep-ui`: cổng công khai duy nhất của lớp giao diện dùng PrimeNG (quyết định 1 của ADR 0018). Ngoài `shared/ui`
 * chỉ import từ `@ui` (luật `mep/layer-boundaries`); PrimeNG không được import ở bất kỳ đâu ngoài thư mục này.
 * `MepNotifier`, preset và bản dịch là chi tiết nội bộ, cấu hình qua `provideMepUi()`.
 */
export { MepDate } from './date/mep-date';
export { MepDocumentStatus } from './document-status/mep-document-status';
export { MepFieldError } from './field-error/mep-field-error';
export { MepMoney } from './money/mep-money';
export { MepNotifyHost } from './notify/mep-notify-host';
export { type MepUiOptions, provideMepUi } from './provide-mep-ui';
export { MepQuantity } from './quantity/mep-quantity';
