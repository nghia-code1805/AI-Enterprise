import { DATE_PIPE_DEFAULT_OPTIONS, registerLocaleData } from '@angular/common';
import localeVi from '@angular/common/locales/vi';
import { DEFAULT_CURRENCY_CODE, EnvironmentProviders, LOCALE_ID, makeEnvironmentProviders } from '@angular/core';

/**
 * Locale `vi` cho cả ứng dụng: đăng ký dữ liệu locale, `LOCALE_ID` `'vi'`, tiền tệ mặc định VND và múi giờ `+0700`
 * cho `DatePipe`. Tiền, số lượng và ngày của giao diện đi qua `shared/format` (không phụ thuộc các provider này);
 * provider ở đây để `DatePipe`/`CurrencyPipe` của Angular và PrimeNG nói cùng một ngôn ngữ.
 */
export function provideViLocale(): EnvironmentProviders {
  registerLocaleData(localeVi);
  return makeEnvironmentProviders([
    { provide: LOCALE_ID, useValue: 'vi' },
    { provide: DEFAULT_CURRENCY_CODE, useValue: 'VND' },
    { provide: DATE_PIPE_DEFAULT_OPTIONS, useValue: { timezone: '+0700' } },
  ]);
}
