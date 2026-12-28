import { Component, signal, Type } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { FormControl, ReactiveFormsModule, Validators } from '@angular/forms';
import { MepDateInput, parseViDate } from './mep-date-input';
import { MepDecimalInput, MepDecimalKind } from './mep-decimal-input';
import { MepField } from './mep-field';
import { MepOption, MepSelect } from './mep-select';
import { MepTextInput } from './mep-text-input';

@Component({
  imports: [ReactiveFormsModule, MepField, MepTextInput],
  template: `
    <mep-field label="Tên" required hint="Tên trên hóa đơn" [control]="control">
      <mep-text-input [formControl]="control" [maxLength]="20" [rows]="rows()" />
    </mep-field>
  `,
})
class TextHost {
  readonly control = new FormControl<string | null>(null, Validators.required);
  readonly rows = signal<number | null>(null);
}

@Component({
  imports: [ReactiveFormsModule, MepDecimalInput],
  template: `<mep-decimal-input ariaLabel="Số" [formControl]="control" [kind]="kind()" />`,
})
class DecimalHost {
  readonly control = new FormControl<string | null>(null);
  readonly kind = signal<MepDecimalKind>('quantity');
}

@Component({
  imports: [ReactiveFormsModule, MepDateInput],
  template: `<mep-date-input ariaLabel="Ngày" [formControl]="control" />`,
})
class DateHost {
  readonly control = new FormControl<string | null>(null);
}

@Component({
  imports: [ReactiveFormsModule, MepSelect],
  template: `<mep-select ariaLabel="Loại" [formControl]="control" [options]="options" [emptyLabel]="empty()" />`,
})
class SelectHost {
  readonly control = new FormControl<string | null>(null);
  readonly empty = signal<string | undefined>(undefined);
  readonly options: readonly MepOption[] = [
    { value: 'A', label: 'Loại A' },
    { value: 'B', label: 'Loại B' },
  ];
}

async function render<T>(host: Type<T>): Promise<{
  fixture: ComponentFixture<T>;
  host: T;
  root: HTMLElement;
  field: HTMLInputElement;
  type(text: string): Promise<void>;
  blur(): Promise<void>;
}> {
  const fixture = TestBed.createComponent(host);
  await fixture.whenStable();
  const root = fixture.nativeElement as HTMLElement;
  const field = root.querySelector('input, textarea, select') as HTMLInputElement;
  return {
    fixture,
    host: fixture.componentInstance,
    root,
    field,
    async type(text) {
      field.value = text;
      field.dispatchEvent(new Event('input'));
      await fixture.whenStable();
    },
    async blur() {
      field.dispatchEvent(new Event('blur'));
      await fixture.whenStable();
    },
  };
}

describe('mep-field và mep-text-input', () => {
  it('nhãn, lời nhắc và lỗi gắn đúng ô cho trình đọc màn hình', async () => {
    const { root, field, blur } = await render(TextHost);
    expect(root.querySelector('label')?.getAttribute('for')).toBe(field.id);
    expect(field.id).not.toBe('');
    expect(field.getAttribute('aria-required')).toBe('true');
    const described = () => (field.getAttribute('aria-describedby') ?? '').split(' ');
    expect(
      described().map((id) => document.getElementById(id) ?? root.querySelector(`#${id}`)?.textContent),
    ).toHaveLength(1);
    expect(field.getAttribute('aria-invalid')).toBeNull();

    await blur();
    expect(field.getAttribute('aria-invalid')).toBe('true');
    expect(described()).toHaveLength(2);
    expect(root.querySelector(`#${described()[1] ?? ''}`)?.textContent.trim()).not.toBe('');
  });

  it('gõ thì vào form; xóa hết là null; khóa form thì khóa ô', async () => {
    const { host, field, type, fixture } = await render(TextHost);
    await type('Cơ khí A');
    expect(host.control.value).toBe('Cơ khí A');
    expect(host.control.dirty).toBe(true);
    await type('');
    expect(host.control.value).toBeNull();
    host.control.disable();
    await fixture.whenStable();
    expect(field.disabled).toBe(true);
  });

  it('có rows thì là ô nhiều dòng', async () => {
    const { host, root, fixture } = await render(TextHost);
    host.rows.set(3);
    await fixture.whenStable();
    expect(root.querySelector('textarea')?.rows).toBe(3);
  });
});

describe('mep-decimal-input', () => {
  it('giá trị là chuỗi của lõi; rời ô mới định dạng lại', async () => {
    const { host, field, type, blur } = await render(DecimalHost);
    await type('1250,5');
    expect(host.control.value).toBe('1250.5');
    expect(field.value).toBe('1250,5');
    await blur();
    expect(field.value).toBe('1.250,5');
  });

  it('số lớn không mất chữ số nào', async () => {
    const { host, type } = await render(DecimalHost);
    host.kind.set('money');
    await type('9.007.199.254.740.993');
    expect(host.control.value).toBe('9007199254740993');
  });

  it.each(['12.5', 'abc', '1,2,3'])('gõ sai "%s": giữ chữ đã gõ, form có lỗi và không giữ số cũ', async (text) => {
    const { host, field, type, blur } = await render(DecimalHost);
    host.control.setValue('7');
    await type(text);
    await blur();
    expect(field.value).toBe(text);
    expect(host.control.value).toBeNull();
    expect(host.control.invalid).toBe(true);
    await type('8');
    expect(host.control.valid).toBe(true);
    expect(host.control.value).toBe('8');
  });

  it('tiền không nhận số lẻ', async () => {
    const { host, type, fixture } = await render(DecimalHost);
    host.kind.set('money');
    await fixture.whenStable();
    await type('10,5');
    expect(host.control.errors).toEqual({ server: 'Số chưa đúng. Gõ số nguyên, như 1.250' });
  });

  it('form đặt lại đúng giá trị cũ thì chữ sai biến mất', async () => {
    const { host, field, type, fixture } = await render(DecimalHost);
    await type('abc');
    host.control.reset(null);
    await fixture.whenStable();
    expect(field.value).toBe('');
    expect(host.control.valid).toBe(true);
  });
});

describe('mep-date-input', () => {
  it.each([
    ['28/12/2026', '2026-12-28'],
    ['5-1-2027', '2027-01-05'],
    ['28.12.26', '2026-12-28'],
    ['28122026', '2026-12-28'],
    ['281226', '2026-12-28'],
    ['31/02/2026', null],
    ['12/28/2026', null],
    ['2026-12-28', null],
    ['hôm nay', null],
  ])('parseViDate(%s) = %s', (text, iso) => expect(parseViDate(text)).toBe(iso));

  it('gõ ngày/tháng/năm, giá trị là yyyy-MM-dd; rời ô thì viết lại đủ chữ số', async () => {
    const { host, field, type, blur } = await render(DateHost);
    await type('5/1/27');
    expect(host.control.value).toBe('2027-01-05');
    await blur();
    expect(field.value).toBe('05/01/2027');
  });

  it('ngày không có thật: form có lỗi, giá trị null', async () => {
    const { host, type } = await render(DateHost);
    host.control.setValue('2026-01-01');
    await type('31/02/2026');
    expect(host.control.value).toBeNull();
    expect(host.control.invalid).toBe(true);
  });

  it('chọn trên lịch của trình duyệt', async () => {
    const { host, root, field, fixture } = await render(DateHost);
    const native = root.querySelector('input[type=date]') as HTMLInputElement;
    native.showPicker = vi.fn();
    root.querySelector('button')?.click();
    expect(native.showPicker).toHaveBeenCalled();
    native.value = '2026-12-31';
    native.dispatchEvent(new Event('change'));
    await fixture.whenStable();
    expect(host.control.value).toBe('2026-12-31');
    expect(field.value).toBe('31/12/2026');
  });
});

describe('mep-select', () => {
  const choose = (field: HTMLInputElement, value: string) => {
    field.value = value;
    field.dispatchEvent(new Event('change'));
  };

  it('chọn thì vào form; có emptyLabel thì bỏ chọn được', async () => {
    const { host, field, fixture } = await render(SelectHost);
    host.empty.set('Mọi loại');
    await fixture.whenStable();
    choose(field, 'B');
    expect(host.control.value).toBe('B');
    choose(field, '');
    expect(host.control.value).toBeNull();
  });

  it('giá trị không có trong danh sách hiện nguyên văn, không đổi thành dòng đầu', async () => {
    const { host, field, fixture } = await render(SelectHost);
    host.control.setValue('MỚI');
    await fixture.whenStable();
    expect(field.value).toBe('MỚI');
    expect(host.control.value).toBe('MỚI');
  });
});
