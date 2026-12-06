import { EnvironmentProviders, makeEnvironmentProviders } from '@angular/core';
import { ConfirmationService, MessageService } from 'primeng/api';
import { providePrimeNG, type PrimeNGConfigType } from 'primeng/config';
import { Notifier } from '@shared/notify/notifier';
import { PRIMENG_VI } from './i18n/primeng-vi';
import { MepNotifier } from './notify/mep-notifier';
import { MepPreset } from './theme/mep-preset';

export interface MepUiOptions {
  /**
   * Khóa giấy phép PrimeUI (PrimeNG 22). Tùy chọn: không có (hoặc rỗng) thì PrimeNG vẫn chạy nhưng ghi
   * `console.warn('[PrimeUI] …')` và hiện biểu ngữ "Invalid PrimeUI License". Chuỗi này đi thẳng cho `providePrimeNG`
   * (thư viện kiểm chữ ký ngoại tuyến, không gửi đi đâu); đừng ghi vào mã nguồn hay log. Nối từ
   * `AppConfig.primeLicenseKey` ở `app.config.ts` (`shared/ui` không import `core`).
   */
  readonly licenseKey?: string;
}

/**
 * Điểm cấu hình duy nhất của `mep-ui` cho `app.config.ts`:
 * - PrimeNG: preset `MepPreset` (Aura), bản dịch tiếng Việt, không chế độ tối, tắt ripple, các style của PrimeNG nằm
 *   trong CSS layer `primeui` (khai báo thứ tự ở `styles.scss`, style của ứng dụng không thuộc layer nên luôn thắng);
 * - `MessageService`, `ConfirmationService` cho toast và hộp thoại;
 * - `Notifier` của `core` được cài bằng `MepNotifier`. Cần thêm `<mep-notify-host />` đúng một lần ở gốc `App` (`app.html`).
 */
export function provideMepUi(options: MepUiOptions = {}): EnvironmentProviders {
  const licenseKey = options.licenseKey?.trim();
  const config: PrimeNGConfigType = {
    theme: { preset: MepPreset, options: { darkModeSelector: false, cssLayer: { name: 'primeui' } } },
    translation: PRIMENG_VI,
    ripple: false,
    ...(licenseKey ? { license: licenseKey } : {}),
  };
  return makeEnvironmentProviders([
    providePrimeNG(config),
    MessageService,
    ConfirmationService,
    { provide: Notifier, useClass: MepNotifier },
  ]);
}
