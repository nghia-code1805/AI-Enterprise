import { TestBed } from '@angular/core/testing';
import { MepDate } from './mep-date';

async function render(value: string | null | undefined, mode?: 'date' | 'datetime') {
  const fixture = TestBed.createComponent(MepDate);
  fixture.componentRef.setInput('value', value);
  if (mode !== undefined) {
    fixture.componentRef.setInput('mode', mode);
  }
  await fixture.whenStable();
  const host = fixture.nativeElement as HTMLElement;
  return { fixture, host, text: () => (host.textContent ?? '').trim() };
}

describe('mep-date', () => {
  afterEach(() => {
    vi.restoreAllMocks();
  });

  it('mặc định hiện ngày theo giờ Việt Nam', async () => {
    expect((await render('2026-11-30T17:30:00Z')).text()).toBe('01/12/2026');
  });

  it('chế độ datetime hiện cả giờ', async () => {
    expect((await render('2026-11-30T17:30:00Z', 'datetime')).text()).toBe('01/12/2026 00:30');
    expect((await render('2026-11-30T17:30:00+07:00', 'datetime')).text()).toBe('30/11/2026 17:30');
  });

  it('ngày không kèm giờ giữ nguyên ngày', async () => {
    expect((await render('2026-12-01', 'date')).text()).toBe('01/12/2026');
  });

  it.each([null, undefined, ''])('%j: không hiện gì', async (value) => {
    const { text, host } = await render(value);
    expect(text()).toBe('');
    expect(host.classList).not.toContain('mep-invalid');
  });

  it.each(['2026-02-30', '2026-11-30T17:30:00', 'hôm qua', '30/11/2026'])(
    'chuỗi sai %j: không làm hỏng trang, hiện "—"',
    async (value) => {
      const error = vi.spyOn(console, 'error').mockImplementation(() => undefined);
      const { text, host } = await render(value);
      expect(text()).toBe('—');
      expect(host.classList).toContain('mep-invalid');
      expect(host.getAttribute('title')).toBe('Ngày giờ không hợp lệ');
      expect(error).toHaveBeenCalledTimes(1);
    },
  );

  it('đổi mode thì hiển thị đổi theo', async () => {
    const { fixture, text } = await render('2026-11-30T17:30:00Z', 'date');
    expect(text()).toBe('01/12/2026');
    fixture.componentRef.setInput('mode', 'datetime');
    await fixture.whenStable();
    expect(text()).toBe('01/12/2026 00:30');
  });

  it('có thẻ time với thuộc tính datetime khi giá trị hợp lệ (máy đọc được)', async () => {
    const { host } = await render('2026-11-30T17:30:00Z', 'datetime');
    expect(host.querySelector('time')?.getAttribute('datetime')).toBe('2026-11-30T17:30:00Z');
  });
});
