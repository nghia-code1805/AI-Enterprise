import { Pipe, PipeTransform } from '@angular/core';
import type { DecimalString } from '../decimal/decimal';
import { formatQuantity } from './vi-format';

/** `{{ qty | quantity }}`: số lượng tối đa 4 số lẻ, bỏ số 0 thừa; rỗng, `null`, `undefined` hiện chuỗi rỗng. */
@Pipe({ name: 'quantity' })
export class QuantityPipe implements PipeTransform {
  transform(value: DecimalString | null | undefined): string {
    return value === null || value === undefined || value === '' ? '' : formatQuantity(value);
  }
}
