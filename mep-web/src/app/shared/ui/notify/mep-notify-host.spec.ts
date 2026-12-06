import { TestBed } from '@angular/core/testing';
import { MessageService } from 'primeng/api';
import { Notifier } from '@shared/notify/notifier';
import { MepNotifyHost } from './mep-notify-host';
import { provideMepUi } from '../provide-mep-ui';
import { quietPrimeLicense } from '../testing/quiet-prime-license';

const TRACE = '4bf92f3577b34da6a3ce929d0e0e4736';

async function settle(fixture: { whenStable(): Promise<unknown> }): Promise<void> {
  await fixture.whenStable();
  // Toast và hộp thoại của PrimeNG dựng phần tử ở nhịp kế tiếp.
  await new Promise((resolve) => setTimeout(resolve, 0));
  await fixture.whenStable();
}

describe('mep-notify-host', () => {
  let restoreLicense: () => void;

  beforeEach(() => {
    restoreLicense = quietPrimeLicense();
    TestBed.configureTestingModule({ providers: [provideMepUi()] });
  });

  afterEach(() => {
    TestBed.resetTestingModule();
    document.body.replaceChildren();
    restoreLicense();
    Object.defineProperty(navigator, 'clipboard', { value: undefined, configurable: true });
  });

  it('chứa đúng một p-toast và một p-confirmdialog', async () => {
    const fixture = TestBed.createComponent(MepNotifyHost);
    await settle(fixture);
    const host = fixture.nativeElement as HTMLElement;
    expect(host.querySelectorAll('p-toast')).toHaveLength(1);
    expect(host.querySelectorAll('p-confirmdialog')).toHaveLength(1);
  });

  it('error hiện tiêu đề và nội dung bằng văn bản thuần (HTML không được diễn giải)', async () => {
    const fixture = TestBed.createComponent(MepNotifyHost);
    await settle(fixture); // p-toast nghe MessageService từ ngOnInit: dựng xong rồi mới thông báo
    TestBed.inject(Notifier).error({ title: '<b>Lỗi</b>', detail: '<img src=x onerror=alert(1)>' });
    await settle(fixture);
    const root = document.body; // toast của PrimeNG gắn vào body
    expect(root.querySelector('img')).toBeNull();
    expect(root.querySelector('b')).toBeNull();
    expect(root.textContent).toContain('<b>Lỗi</b>');
    expect(root.textContent).toContain('<img src=x onerror=alert(1)>');
  });

  it.each([
    ['error', 'pi-times-circle', 'Lỗi:'],
    ['warn', 'pi-exclamation-triangle', 'Cảnh báo:'],
    ['info', 'pi-info-circle', 'Thông tin:'],
  ] as const)(
    'toast %s có biểu tượng aria-hidden và nhãn ẩn "%s" (không chỉ dựa vào màu)',
    async (severity, icon, label) => {
      const fixture = TestBed.createComponent(MepNotifyHost);
      await settle(fixture);
      TestBed.inject(MessageService).add({ severity, summary: 'Tiêu đề', detail: 'Nội dung', sticky: true });
      await settle(fixture);
      const glyph = document.body.querySelector('.mep-toast-icon');
      expect(glyph?.classList.contains(icon)).toBe(true);
      expect(glyph?.getAttribute('aria-hidden')).toBe('true');
      const hidden = document.body.querySelector('.mep-visually-hidden');
      expect(hidden?.textContent?.trim()).toBe(label);
    },
  );

  it('hai lỗi giống hệt chỉ hiện một toast; đóng toast rồi báo lại thì hiện lại', async () => {
    const fixture = TestBed.createComponent(MepNotifyHost);
    await settle(fixture);
    const notifier = TestBed.inject(Notifier);
    notifier.error({ title: 'Mất kết nối', detail: 'Kiểm tra mạng.' });
    notifier.error({ title: 'Mất kết nối', detail: 'Kiểm tra mạng.' });
    await settle(fixture);
    expect(document.body.querySelectorAll('.mep-toast')).toHaveLength(1);
    const close = document.body.querySelector<HTMLElement>('.p-toast-close-button');
    expect(close).not.toBeNull();
    close?.click();
    await settle(fixture);
    notifier.error({ title: 'Mất kết nối', detail: 'Kiểm tra mạng.' });
    await settle(fixture);
    expect(document.body.querySelectorAll('.mep-toast')).toHaveLength(1);
    expect(document.body.textContent).toContain('Mất kết nối');
  });

  it('error có traceId thì hiện mã kèm nút "Chép mã" ghi đúng mã vào clipboard', async () => {
    const writeText = vi.fn(() => Promise.resolve());
    Object.defineProperty(navigator, 'clipboard', { value: { writeText }, configurable: true });
    const fixture = TestBed.createComponent(MepNotifyHost);
    await settle(fixture); // p-toast nghe MessageService từ ngOnInit: dựng xong rồi mới thông báo
    TestBed.inject(Notifier).error({ title: 'Lỗi', detail: 'x', traceId: TRACE });
    await settle(fixture);
    const root = document.body; // toast của PrimeNG gắn vào body
    expect(root.textContent).toContain(TRACE);
    const copy = Array.from(root.querySelectorAll('button')).find((b) => b.textContent?.trim() === 'Chép mã');
    expect(copy).toBeDefined();
    copy?.click();
    await settle(fixture);
    expect(writeText).toHaveBeenCalledWith(TRACE);
  });

  it('error có hành động thì hiện nút; bấm nút chạy hành động đúng một lần', async () => {
    const retry = vi.fn();
    const fixture = TestBed.createComponent(MepNotifyHost);
    await settle(fixture); // p-toast nghe MessageService từ ngOnInit: dựng xong rồi mới thông báo
    TestBed.inject(Notifier).error({ title: 'Bận', detail: 'x', actions: [{ label: 'Thử lại', run: retry }] });
    await settle(fixture);
    const root = document.body; // toast của PrimeNG gắn vào body
    const button = Array.from(root.querySelectorAll('button')).find((b) => b.textContent?.trim() === 'Thử lại');
    expect(button).toBeDefined();
    button?.click();
    await settle(fixture);
    expect(retry).toHaveBeenCalledTimes(1);
  });

  it('info hiện tiêu đề', async () => {
    const fixture = TestBed.createComponent(MepNotifyHost);
    await settle(fixture); // p-toast nghe MessageService từ ngOnInit: dựng xong rồi mới thông báo
    TestBed.inject(Notifier).info({ title: 'Đã lưu', detail: 'Chứng từ đã được lưu.' });
    await settle(fixture);
    expect(document.body.textContent).toContain('Đã lưu');
  });

  describe('hộp thoại xung đột', () => {
    function dialogButtons(): HTMLButtonElement[] {
      return Array.from(document.body.querySelectorAll('.p-confirmdialog button, .p-dialog button'));
    }

    it('hiện detail như văn bản thuần, kèm traceId; "Tải lại" trả "reload"', async () => {
      const fixture = TestBed.createComponent(MepNotifyHost);
      const answers: string[] = [];
      TestBed.inject(Notifier)
        .confirmConflict({ detail: '<img src=x onerror=alert(1)> đã đổi', traceId: TRACE })
        .subscribe((answer) => answers.push(answer));
      await settle(fixture);
      expect(document.body.querySelector('.p-dialog img')).toBeNull();
      expect(document.body.textContent).toContain('<img src=x onerror=alert(1)> đã đổi');
      expect(document.body.textContent).toContain(TRACE);
      const reload = dialogButtons().find((b) => b.textContent?.trim() === 'Tải lại');
      expect(reload).toBeDefined();
      reload?.click();
      await settle(fixture);
      expect(answers).toEqual(['reload']);
    });

    it('"Giữ bản đang sửa" trả "cancel"', async () => {
      const fixture = TestBed.createComponent(MepNotifyHost);
      const answers: string[] = [];
      TestBed.inject(Notifier)
        .confirmConflict({ detail: 'x' })
        .subscribe((answer) => answers.push(answer));
      await settle(fixture);
      const keep = dialogButtons().find((b) => b.textContent?.trim() === 'Giữ bản đang sửa');
      expect(keep).toBeDefined();
      keep?.click();
      await settle(fixture);
      expect(answers).toEqual(['cancel']);
    });

    it('phím Escape đóng hộp thoại và trả "cancel"', async () => {
      const fixture = TestBed.createComponent(MepNotifyHost);
      const answers: string[] = [];
      TestBed.inject(Notifier)
        .confirmConflict({ detail: 'x' })
        .subscribe((answer) => answers.push(answer));
      await settle(fixture);
      const dialog = document.body.querySelector('.p-dialog');
      expect(dialog).not.toBeNull();
      document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', code: 'Escape', bubbles: true }));
      (dialog as HTMLElement).dispatchEvent(
        new KeyboardEvent('keydown', { key: 'Escape', code: 'Escape', bubbles: true }),
      );
      await settle(fixture);
      expect(answers).toEqual(['cancel']);
    });
  });
});
