import { Pipe, PipeTransform } from '@angular/core';
import type { DecimalString } from '../decimal/decimal';
import { formatUnitPrice } from './vi-format';

/** `{{ price | unitPrice }}`: đơn giá tối đa 4 số lẻ, bỏ số 0 thừa; rỗng, `null`, `undefined` hiện chuỗi rỗng. */
@Pipe({ name: 'unitPrice' })
export class UnitPricePipe implements PipeTransform {
  transform(value: DecimalString | null | undefined): string {
    return value === null || value === undefined || value === '' ? '' : formatUnitPrice(value);
  }
}
