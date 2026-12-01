import { TestBed } from '@angular/core/testing';
import { MepQuantity } from './mep-quantity';

async function render(value: string | null | undefined) {
  const fixture = TestBed.createComponent(MepQuantity);
  fixture.componentRef.setInput('value', value);
  await fixture.whenStable();
  const host = fixture.nativeElement as HTMLElement;
  return { fixture, host, text: () => (host.textContent ?? '').trim() };
}

describe('mep-quantity', () => {
  afterEach(() => {
    vi.restoreAllMocks();
  });

  it('tối đa 4 số lẻ, bỏ số 0 thừa, dấu phẩy thập phân', async () => {
    expect((await render('12.5000')).text()).toBe('12,5');
    expect((await render('3')).text()).toBe('3');
    expect((await render('1234567.8900')).text()).toBe('1.234.567,89');
    expect((await render('0.0001')).text()).toBe('0,0001');
  });

  it('làm tròn HALF_UP ở số lẻ thứ tư', async () => {
    expect((await render('1.23455')).text()).toBe('1,2346');
    expect((await render('-1.23455')).text()).toBe('-1,2346');
    expect((await render('0.00004')).text()).toBe('0');
  });

  it('số 20 chữ số cộng 4 số lẻ giữ chính xác', async () => {
    expect((await render('12345678901234567890.1234')).text()).toBe('12.345.678.901.234.567.890,1234');
  });

  it('số âm có class mep-negative; không và -0.00004 thì không', async () => {
    expect((await render('-2.5')).host.classList).toContain('mep-negative');
    expect((await render('0')).host.classList).not.toContain('mep-negative');
    const tiny = await render('-0.00004');
    expect(tiny.host.classList).not.toContain('mep-negative');
    expect(tiny.text()).toBe('0');
  });

  it.each([null, undefined, ''])('%j: không hiện gì', async (value) => {
    const { text, host } = await render(value);
    expect(text()).toBe('');
    expect(host.classList).not.toContain('mep-invalid');
  });

  it('chuỗi sai: hiện "—", class mep-invalid, không ném lỗi', async () => {
    const error = vi.spyOn(console, 'error').mockImplementation(() => undefined);
    const { text, host } = await render('1,5');
    expect(text()).toBe('—');
    expect(host.classList).toContain('mep-invalid');
    expect(host.getAttribute('title')).toBe('Số lượng không hợp lệ');
    expect(error).toHaveBeenCalledTimes(1);
  });
});
