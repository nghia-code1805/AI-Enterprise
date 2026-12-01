import { AbstractControl, FormControl, FormGroup, ValidatorFn, Validators } from '@angular/forms';
import { TestBed } from '@angular/core/testing';
import { MepFieldError } from './mep-field-error';

async function render(control: AbstractControl | null | undefined) {
  const fixture = TestBed.createComponent(MepFieldError);
  fixture.componentRef.setInput('control', control);
  await fixture.whenStable();
  const host = fixture.nativeElement as HTMLElement;
  return {
    fixture,
    host,
    alert: () => host.querySelector('[role="alert"]'),
    text: () => (host.textContent ?? '').trim(),
  };
}

describe('mep-field-error', () => {
  it('hiện thông điệp lỗi server của ô (do applyFieldErrors đặt)', async () => {
    const control = new FormControl('');
    control.setErrors({ server: 'Khách hàng không tồn tại' });
    control.markAsTouched();
    const { text, alert } = await render(control);
    expect(text()).toBe('Khách hàng không tồn tại');
    expect(alert()).not.toBeNull();
  });

  it('thông điệp server là văn bản thuần: thẻ HTML không được diễn giải', async () => {
    const control = new FormControl('');
    control.setErrors({ server: '<img src=x onerror=alert(1)><b>đậm</b>' });
    control.markAsTouched();
    const { host, text } = await render(control);
    expect(host.querySelector('img')).toBeNull();
    expect(host.querySelector('b')).toBeNull();
    expect(text()).toBe('<img src=x onerror=alert(1)><b>đậm</b>');
  });

  it('lỗi server không phải chuỗi thì dùng câu chung, không ném lỗi', async () => {
    const control = new FormControl('');
    control.setErrors({ server: { nested: true } });
    control.markAsTouched();
    expect((await render(control)).text()).toBe('Giá trị không hợp lệ');
  });

  it('lỗi server được ưu tiên hơn validator khác', async () => {
    const control = new FormControl('', [Validators.required]);
    control.markAsTouched();
    control.setErrors({ required: true, server: 'Máy chủ từ chối' });
    expect((await render(control)).text()).toBe('Máy chủ từ chối');
  });

  describe('thông điệp tiếng Việt của validator thường dùng', () => {
    const cases: [string, FormControl, string][] = [
      ['required', new FormControl('', [Validators.required]), 'Bắt buộc nhập'],
      ['min', new FormControl(2, [Validators.min(5)]), 'Giá trị tối thiểu là 5'],
      ['max', new FormControl(9, [Validators.max(5)]), 'Giá trị tối đa là 5'],
      ['minlength', new FormControl('ab', [Validators.minLength(3)]), 'Nhập ít nhất 3 ký tự'],
      ['maxlength', new FormControl('abcd', [Validators.maxLength(3)]), 'Nhập tối đa 3 ký tự'],
      ['pattern', new FormControl('x1', [Validators.pattern(/^\d+$/)]), 'Định dạng không hợp lệ'],
      ['email', new FormControl('khong-phai-email', [Validators.email]), 'Email không hợp lệ'],
    ];
    it.each(cases)('%s', async (_name, control, expected) => {
      control.markAsTouched();
      expect((await render(control)).text()).toBe(expected);
    });
  });

  it('mã lỗi lạ (validator tự viết) hiện câu chung, không lộ tên khóa', async () => {
    const custom: ValidatorFn = () => ({ taxCodeInvalid: true });
    const control = new FormControl('x', [custom]);
    control.markAsTouched();
    expect((await render(control)).text()).toBe('Giá trị không hợp lệ');
  });

  describe('chỉ hiện khi đã chạm hoặc đã sửa', () => {
    it('chưa chạm, chưa sửa: không hiện gì dù ô đang lỗi', async () => {
      const control = new FormControl('', [Validators.required]);
      const { text, alert } = await render(control);
      expect(text()).toBe('');
      expect(alert()).toBeNull();
    });

    it('đã chạm (touched) thì hiện', async () => {
      const control = new FormControl('', [Validators.required]);
      const { fixture, text } = await render(control);
      control.markAsTouched();
      await fixture.whenStable();
      expect(text()).toBe('Bắt buộc nhập');
    });

    it('đã sửa (dirty) thì hiện dù chưa rời ô', async () => {
      const control = new FormControl('abc', [Validators.required]);
      const { fixture, text } = await render(control);
      control.setValue('');
      control.markAsDirty();
      await fixture.whenStable();
      expect(text()).toBe('Bắt buộc nhập');
    });
  });

  describe('cập nhật khi ô đổi (zoneless, OnPush)', () => {
    it('sửa thành giá trị hợp lệ thì thông điệp biến mất', async () => {
      const control = new FormControl('', [Validators.required]);
      control.markAsTouched();
      const { fixture, text, alert } = await render(control);
      expect(text()).toBe('Bắt buộc nhập');
      control.setValue('có giá trị');
      await fixture.whenStable();
      expect(text()).toBe('');
      expect(alert()).toBeNull();
    });

    it('lỗi mới hiện ra khi validator đổi kết quả', async () => {
      const control = new FormControl('abc', [Validators.minLength(5)]);
      control.markAsTouched();
      const { fixture, text } = await render(control);
      expect(text()).toBe('Nhập ít nhất 5 ký tự');
      control.setValue('abcdefgh');
      await fixture.whenStable();
      expect(text()).toBe('');
      control.setValue('');
      control.setValidators([Validators.required]);
      control.updateValueAndValidity();
      await fixture.whenStable();
      expect(text()).toBe('Bắt buộc nhập');
    });

    it('setErrors({ server }) sau khi đã hiển thị cũng cập nhật', async () => {
      const control = new FormControl('x');
      control.markAsTouched();
      const { fixture, text } = await render(control);
      expect(text()).toBe('');
      control.setErrors({ server: 'Mã đã tồn tại' });
      await fixture.whenStable();
      expect(text()).toBe('Mã đã tồn tại');
    });

    it('lỗi server tự mất khi người dùng sửa giá trị (validator chạy lại)', async () => {
      const control = new FormControl('x');
      control.setErrors({ server: 'Mã đã tồn tại' });
      control.markAsTouched();
      const { fixture, text } = await render(control);
      expect(text()).toBe('Mã đã tồn tại');
      control.setValue('y');
      await fixture.whenStable();
      expect(text()).toBe('');
    });

    it('đổi sang ô khác thì hiện lỗi của ô mới, và thôi nghe ô cũ', async () => {
      const first = new FormControl('', [Validators.required]);
      const second = new FormControl('abc', [Validators.minLength(5)]);
      first.markAsTouched();
      second.markAsTouched();
      const { fixture, text } = await render(first);
      expect(text()).toBe('Bắt buộc nhập');
      fixture.componentRef.setInput('control', second);
      await fixture.whenStable();
      expect(text()).toBe('Nhập ít nhất 5 ký tự');
      first.setValue('a');
      first.setValue('');
      await fixture.whenStable();
      expect(text()).toBe('Nhập ít nhất 5 ký tự');
    });
  });

  it('ô nằm trong FormGroup: hiện lỗi của chính ô, không phải của nhóm', async () => {
    const group = new FormGroup({ name: new FormControl('', [Validators.required]) });
    const control = group.controls.name;
    control.markAsTouched();
    expect((await render(control)).text()).toBe('Bắt buộc nhập');
  });

  it.each([null, undefined])('control %j: không hiện gì', async (control) => {
    const { text, alert } = await render(control);
    expect(text()).toBe('');
    expect(alert()).toBeNull();
  });

  it('thông điệp có role="alert" để trình đọc màn hình đọc ngay', async () => {
    const control = new FormControl('', [Validators.required]);
    control.markAsTouched();
    expect((await render(control)).alert()?.getAttribute('role')).toBe('alert');
  });

  it('hủy component thì thôi nghe ô (không rò rỉ)', async () => {
    const control = new FormControl('', [Validators.required]);
    const { fixture } = await render(control);
    fixture.destroy();
    expect(() => {
      control.markAsTouched();
      control.setValue('a');
    }).not.toThrow();
  });
});
