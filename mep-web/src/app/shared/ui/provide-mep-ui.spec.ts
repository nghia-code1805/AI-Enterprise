import type { MockInstance } from 'vitest';
import { TestBed } from '@angular/core/testing';
import { ConfirmationService, MessageService } from 'primeng/api';
import { PrimeNG } from 'primeng/config';
import { Notifier } from '@shared/notify/notifier';
import { MepMoney } from './money/mep-money';
import { MepNotifier } from './notify/mep-notifier';
import { PRIMENG_VI } from './i18n/primeng-vi';
import { provideMepUi } from './provide-mep-ui';
import { PRIME_LICENSE_BANNER_ID } from './testing/quiet-prime-license';

const FAKE_KEY = 'KHOA-GIA-DE-KIEM-TRA-0123456789';

/** Chờ app initializer của PrimeNG (kiểm khóa chạy bất đồng bộ) xong. */
async function untilLicenseChecked(): Promise<void> {
  TestBed.inject(PrimeNG);
  await new Promise((resolve) => setTimeout(resolve, 20));
}

describe('provideMepUi', () => {
  let warn: MockInstance<typeof console.warn>;

  beforeEach(() => {
    warn = vi.spyOn(console, 'warn').mockImplementation(() => undefined);
  });

  afterEach(() => {
    document.getElementById(PRIME_LICENSE_BANNER_ID)?.remove();
    vi.restoreAllMocks();
  });

  it('cấp Notifier là MepNotifier, MessageService và ConfirmationService', () => {
    TestBed.configureTestingModule({ providers: [provideMepUi()] });
    expect(TestBed.inject(Notifier)).toBeInstanceOf(MepNotifier);
    expect(TestBed.inject(MessageService)).toBeTruthy();
    expect(TestBed.inject(ConfirmationService)).toBeTruthy();
  });

  it('cấu hình PrimeNG: bản dịch tiếng Việt, tắt ripple, không dark mode, CSS layer có tên', () => {
    TestBed.configureTestingModule({ providers: [provideMepUi()] });
    const primeng = TestBed.inject(PrimeNG);
    expect(primeng.ripple()).toBe(false);
    expect(primeng.translation.dayNames?.[1]).toBe('Thứ hai');
    expect(primeng.translation.accept).toBe(PRIMENG_VI.accept);
    const theme = primeng.theme() as { options: { darkModeSelector: unknown; cssLayer: { name: string } } };
    expect(theme.options.darkModeSelector).toBe(false);
    expect(theme.options.cssLayer.name).toBe('primeui');
  });

  it('có ô hiển thị dùng được dù chưa có khóa giấy phép (không phụ thuộc biểu ngữ)', async () => {
    TestBed.configureTestingModule({ providers: [provideMepUi()] });
    const fixture = TestBed.createComponent(MepMoney);
    fixture.componentRef.setInput('value', '1250000');
    await fixture.whenStable();
    await untilLicenseChecked();
    expect((fixture.nativeElement as HTMLElement).textContent?.trim()).toBe('1.250.000');
  });

  it('chưa có khóa thì PrimeNG cảnh báo "chưa cấu hình" ở console (hành vi của thư viện, được ghi nhận)', async () => {
    TestBed.configureTestingModule({ providers: [provideMepUi()] });
    await untilLicenseChecked();
    const messages = warn.mock.calls.map((call) => String(call[0]));
    expect(messages.some((m) => m.startsWith('[PrimeUI]'))).toBe(true);
  });

  it.each([undefined, '', '   '])(
    'khóa %j được coi như không có khóa (không chuyển cho PrimeNG)',
    async (licenseKey) => {
      TestBed.configureTestingModule({ providers: [provideMepUi(licenseKey === undefined ? {} : { licenseKey })] });
      await untilLicenseChecked();
      const messages = warn.mock.calls.map((call) => String(call[0]));
      expect(messages.some((m) => /not configured/i.test(m))).toBe(true);
    },
  );

  // Đặt cuối file: đăng ký khóa là trạng thái toàn cục của thư viện giấy phép trong tiến trình test.
  it('khóa được chuyển cho PrimeNG (trạng thái không còn là "chưa cấu hình") và không bị ghi ra log', async () => {
    TestBed.configureTestingModule({ providers: [provideMepUi({ licenseKey: FAKE_KEY })] });
    await untilLicenseChecked();
    const logged = JSON.stringify(warn.mock.calls);
    expect(logged).not.toContain(FAKE_KEY);
    expect(logged).not.toMatch(/not configured/i);
  });
});
