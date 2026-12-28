import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { provideMepUi } from '@ui';
import { ShowcasePage } from './showcase-page';

describe('ShowcasePage', () => {
  let root: HTMLElement;
  let fixture: ReturnType<typeof TestBed.createComponent<ShowcasePage>>;

  beforeEach(async () => {
    vi.spyOn(console, 'warn').mockImplementation(() => undefined);
    TestBed.configureTestingModule({ providers: [provideRouter([]), provideMepUi()] });
    fixture = TestBed.createComponent(ShowcasePage);
    await fixture.whenStable();
    fixture.detectChanges();
    root = fixture.nativeElement as HTMLElement;
  });

  afterEach(() => {
    vi.restoreAllMocks();
    document.body.replaceChildren();
  });

  const section = (name: string) => root.querySelector(`[data-testid="${name}"]`) as HTMLElement | null;

  it('gốc của trang mang data-mep-showcase (check:dist tìm dấu này trong bản production)', () => {
    expect(root.querySelector('[data-mep-showcase]')).not.toBeNull();
  });

  it('tiền lớn hơn 2^53 hiện chính xác từng chữ số, không qua số thực', () => {
    expect(section('showcase-money')?.textContent).toContain('9.007.199.254.740.993');
  });

  it('đủ bốn trạng thái chứng từ', () => {
    const text = section('showcase-status')?.textContent ?? '';
    for (const label of ['Nháp', 'Chờ duyệt', 'Đã duyệt', 'Đã ghi sổ']) {
      expect(text).toContain(label);
    }
  });

  it('bảng phân trang giả: có dòng dữ liệu và đổi trang thì đổi dòng', async () => {
    const table = section('showcase-table');
    expect(table?.querySelectorAll('tbody tr').length).toBeGreaterThan(0);
    const before = table?.querySelector('tbody tr')?.textContent;
    const next = table?.querySelector<HTMLButtonElement>('button.p-paginator-next');
    next?.click();
    await fixture.whenStable();
    fixture.detectChanges();
    expect(table?.querySelector('tbody tr')?.textContent).not.toBe(before);
  });

  it('ô tra cứu giả có mặt', () => {
    expect(section('showcase-lookup')?.querySelector('mep-lookup')).not.toBeNull();
  });

  it.each([
    ['showcase-form', 'mep-date-input input, mep-decimal-input input, mep-select select, mep-text-input input', 5],
    ['showcase-lines', 'mep-line-grid tbody tr', 2],
    ['showcase-parts', '[role=tab]', 2],
  ])('%s dựng đủ thành phần', (name, selector, count) => {
    expect(section(name)?.querySelectorAll(selector)).toHaveLength(count);
  });

  it('ma trận thanh thao tác: một thanh cho mỗi trạng thái', () => {
    expect(section('showcase-lifecycle')?.querySelectorAll('mep-lifecycle-actions').length).toBeGreaterThanOrEqual(4);
  });

  it('lịch sử duyệt mẫu có mặt', () => {
    expect(section('showcase-approval')?.querySelector('mep-approval-history')).not.toBeNull();
  });

  it('lệnh có pending: bấm gửi thì nút tắt cho tới khi xong (không gửi hai lần)', async () => {
    vi.useFakeTimers();
    try {
      const button = section('showcase-command')?.querySelector<HTMLButtonElement>('[data-testid="fake-submit"]');
      expect(button?.disabled).toBe(false);
      button?.click();
      fixture.detectChanges();
      expect(button?.disabled).toBe(true);
      button?.click();
      await vi.advanceTimersByTimeAsync(2000);
      fixture.detectChanges();
      expect(button?.disabled).toBe(false);
      expect(section('showcase-command')?.querySelector('[data-testid="fake-count"]')?.textContent).toContain('1');
    } finally {
      vi.useRealTimers();
    }
  });
});
