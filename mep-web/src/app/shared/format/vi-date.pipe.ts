import { Pipe, PipeTransform } from '@angular/core';
import { formatViDate } from './vi-format';

/**
 * `{{ at | viDate:'datetime' }}`: ngày giờ theo giờ Việt Nam (+0700), `'date'` (mặc định) là `dd/MM/yyyy`,
 * `'datetime'` là `dd/MM/yyyy HH:mm`; rỗng, `null`, `undefined` hiện chuỗi rỗng.
 */
@Pipe({ name: 'viDate' })
export class ViDatePipe implements PipeTransform {
  transform(value: string | null | undefined, mode: 'date' | 'datetime' = 'date'): string {
    return value === null || value === undefined || value === '' ? '' : formatViDate(value, mode);
  }
}
