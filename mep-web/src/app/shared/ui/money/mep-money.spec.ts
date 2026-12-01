import { TestBed } from '@angular/core/testing';
import { MepMoney } from './mep-money';

async function render(value: string | null | undefined) {
  const fixture = TestBed.createComponent(MepMoney);
  fixture.componentRef.setInput('value', value);
  await fixture.whenStable();
  const host = fixture.nativeElement as HTMLElement;
  return { fixture, host, text: () => (host.textContent ?? '').trim() };
}

describe('mep-money', () => {
  afterEach(() => {
    vi.restoreAllMocks();
  });

  it('hiện tiền VND có dấu chấm nghìn, không số lẻ', async () => {
    const { text, host } = await render('1250000');
    expect(text()).toBe('1.250.000');
    expect(host.classList).not.toContain('mep-negative');
    expect(host.classList).toContain('mep-money');
  });

  it('số âm hiện dấu trừ và có class mep-negative', async () => {
    const { text, host } = await render('-1250000');
    expect(text()).toBe('-1.250.000');
    expect(host.classList).toContain('mep-negative');
  });

  it('số 20 chữ số giữ đúng từng chữ số (không qua số thực)', async () => {
    const { text } = await render('12345678901234567890');
    expect(text()).toBe('12.345.678.901.234.567.890');
  });

  it('làm tròn HALF_UP theo scale 0', async () => {
    expect((await render('2.5')).text()).toBe('3');
    expect((await render('-2.5')).text()).toBe('-3');
  });

  it.each(['0', '-0', '0.0', '-0.4'])('"%s" là không, không phải số âm', async (value) => {
    const { text, host } = await render(value);
    expect(text()).toBe('0');
    expect(host.classList).not.toContain('mep-negative');
  });

  it.each([null, undefined, ''])('%j: không hiện gì và không bị coi là lỗi', async (value) => {
    const error = vi.spyOn(console, 'error').mockImplementation(() => undefined);
    const { text, host } = await render(value);
    expect(text()).toBe('');
    expect(host.classList).not.toContain('mep-invalid');
    expect(error).not.toHaveBeenCalled();
  });

  it.each(['abc', '1e3', '12,5', ' 1', '1.', 'NaN', '--1'])(
    'chuỗi sai %j: không làm hỏng trang, hiện "—" kèm class mep-invalid và ghi log',
    async (value) => {
      const error = vi.spyOn(console, 'error').mockImplementation(() => undefined);
      const { text, host } = await render(value);
      expect(text()).toBe('—');
      expect(host.classList).toContain('mep-invalid');
      expect(host.getAttribute('title')).toBe('Giá trị tiền không hợp lệ');
      expect(host.classList).not.toContain('mep-negative');
      expect(error).toHaveBeenCalledTimes(1);
      // Log không được chép giá trị gốc (có thể là dữ liệu nhập tay).
      expect(JSON.stringify(error.mock.calls)).not.toContain(value);
    },
  );

  it('đổi giá trị thì hiển thị đổi theo (zoneless, OnPush)', async () => {
    vi.spyOn(console, 'error').mockImplementation(() => undefined);
    const { fixture, text, host } = await render('1000');
    expect(text()).toBe('1.000');
    fixture.componentRef.setInput('value', '-5000');
    await fixture.whenStable();
    expect(text()).toBe('-5.000');
    expect(host.classList).toContain('mep-negative');
    fixture.componentRef.setInput('value', 'sai');
    await fixture.whenStable();
    expect(text()).toBe('—');
    expect(host.classList).not.toContain('mep-negative');
    expect(host.classList).toContain('mep-invalid');
    fixture.componentRef.setInput('value', '7');
    await fixture.whenStable();
    expect(text()).toBe('7');
    expect(host.classList).not.toContain('mep-invalid');
    expect(host.hasAttribute('title')).toBe(false);
  });
});
