import { FormControl } from '@angular/forms';
import { decimalRange, textOrNull, trimmedLength } from './validators';

describe('trimmedLength', () => {
  const errors = (value: string | null, min: number, max: number) => trimmedLength(min, max)(new FormControl(value));

  it('đếm sau khi cắt khoảng trắng, như lõi', () => {
    expect(errors('   ', 1, 5)).toEqual({ required: true });
    expect(errors(null, 0, 5)).toBeNull();
    expect(errors('  abc  ', 1, 3)).toBeNull();
    expect(errors('abcd', 10, 20)).toHaveProperty('minlength');
    expect(errors('abcd', 1, 3)).toHaveProperty('maxlength');
  });
});

describe('decimalRange', () => {
  const errors = (value: string | null) => decimalRange('0', '365')(new FormControl(value));

  it('so bằng số thập phân, không theo thứ tự chữ; ô trống không phải lỗi', () => {
    expect(errors(null)).toBeNull();
    expect(errors('99')).toBeNull();
    expect(errors('365')).toBeNull();
    expect(errors('1000')).toHaveProperty('max');
    expect(errors('-1')).toHaveProperty('min');
  });
});

it('textOrNull cắt khoảng trắng, trống thành null', () => {
  expect(textOrNull('  a ')).toBe('a');
  expect(textOrNull('  ')).toBeNull();
  expect(textOrNull(null)).toBeNull();
});
