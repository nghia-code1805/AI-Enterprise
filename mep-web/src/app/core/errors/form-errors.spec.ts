import { FormArray, FormControl, FormGroup, Validators } from '@angular/forms';
import { ApiError } from './api-error';
import { applyFieldErrors } from './form-errors';

function validation(errors: { field: string; message: string }[]): ApiError {
  return new ApiError({ status: 400, code: 'MEP-API-VALIDATION', title: 't', detail: 'd', errors });
}

function buildForm() {
  return new FormGroup({
    customerId: new FormControl('', { nonNullable: true }),
    note: new FormControl('', { nonNullable: true }),
    address: new FormGroup({ city: new FormControl('', { nonNullable: true }) }),
    lines: new FormArray([
      new FormGroup({ quantity: new FormControl('0', { nonNullable: true }) }),
      new FormGroup({ quantity: new FormControl('1', { nonNullable: true }) }),
    ]),
  });
}

describe('applyFieldErrors', () => {
  it('đặt {server: message} lên ô khớp đường dẫn và đánh dấu đã chạm để hiện lỗi', () => {
    const form = buildForm();
    const leftover = applyFieldErrors(form, validation([{ field: 'customerId', message: 'Phải chọn khách hàng' }]));
    expect(leftover).toEqual([]);
    expect(form.controls.customerId.errors).toEqual({ server: 'Phải chọn khách hàng' });
    expect(form.controls.customerId.touched).toBe(true);
    expect(form.controls.note.errors).toBeNull();
  });

  it('đường dẫn lồng lines[0].quantity đi qua FormArray và FormGroup', () => {
    const form = buildForm();
    const leftover = applyFieldErrors(
      form,
      validation([
        { field: 'lines[0].quantity', message: 'Số lượng phải lớn hơn 0' },
        { field: 'lines[1].quantity', message: 'Vượt tồn' },
        { field: 'address.city', message: 'Thiếu tỉnh' },
      ]),
    );
    expect(leftover).toEqual([]);
    expect(form.controls.lines.at(0).controls.quantity.errors).toEqual({ server: 'Số lượng phải lớn hơn 0' });
    expect(form.controls.lines.at(1).controls.quantity.errors).toEqual({ server: 'Vượt tồn' });
    expect(form.controls.address.controls.city.errors).toEqual({ server: 'Thiếu tỉnh' });
  });

  it('trả về các lỗi không khớp ô nào (đường dẫn không có, chỉ số ngoài mảng, field lạ)', () => {
    const form = buildForm();
    const unmatched = [
      { field: 'lines[5].quantity', message: 'a' },
      { field: 'khongCo', message: 'b' },
      { field: 'lines[0].khongCo', message: 'c' },
      { field: 'customerId.sau', message: 'd' },
      { field: '', message: 'e' },
    ];
    const leftover = applyFieldErrors(form, validation([{ field: 'customerId', message: 'ok' }, ...unmatched]));
    expect(leftover).toEqual(unmatched);
    expect(form.controls.customerId.errors).toEqual({ server: 'ok' });
  });

  it('đường dẫn lạ (tên thuộc tính của Object, ký tự điều khiển, ngoặc hỏng) không khớp và không ném', () => {
    const form = buildForm();
    const weird = [
      { field: '__proto__', message: 'a' },
      { field: 'constructor', message: 'b' },
      { field: 'lines[x]', message: 'c' },
      { field: 'lines[0', message: 'd' },
      { field: 'lines[-1].quantity', message: 'e' },
      { field: '..', message: 'f' },
    ];
    expect(applyFieldErrors(form, validation(weird))).toEqual(weird);
  });

  it('nhiều lỗi cùng một ô gộp thành một thông điệp', () => {
    const form = buildForm();
    applyFieldErrors(
      form,
      validation([
        { field: 'customerId', message: 'Thiếu' },
        { field: 'customerId', message: 'Sai dạng' },
      ]),
    );
    expect(form.controls.customerId.errors).toEqual({ server: 'Thiếu; Sai dạng' });
  });

  it('lỗi của máy chủ tự mất khi giá trị đổi (kiểm tra lại chạy lại validator của ô)', () => {
    const form = buildForm();
    form.controls.customerId.addValidators(Validators.required);
    form.controls.customerId.setValue('c1');
    applyFieldErrors(form, validation([{ field: 'customerId', message: 'Không tồn tại' }]));
    expect(form.controls.customerId.errors).toEqual({ server: 'Không tồn tại' });
    form.controls.customerId.setValue('c2');
    expect(form.controls.customerId.errors).toBeNull();
  });

  it('lỗi không phải ApiError hoặc không có errors[] thì không đụng form và trả mảng rỗng', () => {
    const form = buildForm();
    const other = new ApiError({ status: 500, code: 'MEP-API-INTERNAL', title: 't', detail: 'd' });
    expect(applyFieldErrors(form, other)).toEqual([]);
    expect(form.valid).toBe(true);
  });
});
