import { TestBed } from '@angular/core/testing';
import { MepTraceId } from './mep-trace-id';

const TRACE = '4bf92f3577b34da6a3ce929d0e0e4736';

async function render(traceId: string | undefined) {
  const fixture = TestBed.createComponent(MepTraceId);
  fixture.componentRef.setInput('traceId', traceId);
  await fixture.whenStable();
  const host = fixture.nativeElement as HTMLElement;
  const button = () => host.querySelector('button');
  const status = () => host.querySelector('[data-testid="copy-status"]')?.textContent?.trim() ?? '';
  return { fixture, host, button, status };
}

function stubClipboard(writeText: (text: string) => Promise<void>): void {
  Object.defineProperty(navigator, 'clipboard', { value: { writeText }, configurable: true });
}

function removeClipboard(): void {
  Object.defineProperty(navigator, 'clipboard', { value: undefined, configurable: true });
}

describe('mep-trace-id', () => {
  afterEach(() => {
    removeClipboard();
    vi.restoreAllMocks();
  });

  it('hiện mã truy vết dạng văn bản chọn được kèm nút "Chép mã"', async () => {
    const { host, button } = await render(TRACE);
    expect(host.textContent).toContain(`Mã truy vết: ${TRACE}`);
    expect(host.querySelector('code')?.textContent).toBe(TRACE);
    expect(button()?.textContent?.trim()).toBe('Chép mã');
  });

  it('không có traceId thì không hiện gì (không nút chép)', async () => {
    const { host, button } = await render(undefined);
    expect((host.textContent ?? '').trim()).toBe('');
    expect(button()).toBeNull();
  });

  it('bấm nút ghi mã vào clipboard và báo "Đã chép"', async () => {
    const writeText = vi.fn(() => Promise.resolve());
    stubClipboard(writeText);
    const { fixture, button, status } = await render(TRACE);
    button()?.click();
    await fixture.whenStable();
    expect(writeText).toHaveBeenCalledWith(TRACE);
    expect(status()).toBe('Đã chép');
  });

  it('clipboard từ chối (thiếu quyền, trang không an toàn) thì báo cách chép thủ công, không ném lỗi', async () => {
    stubClipboard(() => Promise.reject(new DOMException('denied', 'NotAllowedError')));
    const { fixture, button, status } = await render(TRACE);
    button()?.click();
    await fixture.whenStable();
    expect(status()).toBe('Chưa chép được, hãy chọn mã và sao chép thủ công');
  });

  it('trình duyệt không có navigator.clipboard thì báo cách chép thủ công', async () => {
    removeClipboard();
    const { fixture, button, status } = await render(TRACE);
    button()?.click();
    await fixture.whenStable();
    expect(status()).toBe('Chưa chép được, hãy chọn mã và sao chép thủ công');
  });

  it('writeText ném đồng bộ cũng không làm hỏng trang', async () => {
    stubClipboard(() => {
      throw new Error('boom');
    });
    const { fixture, button, status } = await render(TRACE);
    button()?.click();
    await fixture.whenStable();
    expect(status()).toBe('Chưa chép được, hãy chọn mã và sao chép thủ công');
  });

  it('trạng thái chép có aria-live để trình đọc màn hình báo kết quả', async () => {
    const { host } = await render(TRACE);
    expect(host.querySelector('[data-testid="copy-status"]')?.getAttribute('aria-live')).toBe('polite');
  });

  it('đổi traceId thì xóa trạng thái "Đã chép" của mã cũ', async () => {
    stubClipboard(() => Promise.resolve());
    const { fixture, button, status } = await render(TRACE);
    button()?.click();
    await fixture.whenStable();
    expect(status()).toBe('Đã chép');
    fixture.componentRef.setInput('traceId', 'f'.repeat(32));
    await fixture.whenStable();
    expect(status()).toBe('');
  });
});
