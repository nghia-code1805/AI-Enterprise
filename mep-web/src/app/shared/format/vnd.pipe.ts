import { Pipe, PipeTransform } from '@angular/core';
import type { DecimalString } from '../decimal/decimal';
import { formatVnd } from './vi-format';

/** `{{ amount | vnd }}`: tiền VND không số lẻ (`'1250000'` là `'1.250.000'`); rỗng, `null`, `undefined` hiện chuỗi rỗng. */
@Pipe({ name: 'vnd' })
export class VndPipe implements PipeTransform {
  transform(value: DecimalString | null | undefined): string {
    return value === null || value === undefined || value === '' ? '' : formatVnd(value);
  }
}
