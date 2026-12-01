import { DATE_PIPE_DEFAULT_OPTIONS, DatePipe } from '@angular/common';
import { DEFAULT_CURRENCY_CODE, LOCALE_ID, inject } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideViLocale } from './locale';

describe('provideViLocale', () => {
  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideViLocale()] });
  });

  it('cung cấp LOCALE_ID "vi", tiền tệ mặc định VND và múi giờ +0700 cho DatePipe', () => {
    expect(TestBed.inject(LOCALE_ID)).toBe('vi');
    expect(TestBed.inject(DEFAULT_CURRENCY_CODE)).toBe('VND');
    expect(TestBed.inject(DATE_PIPE_DEFAULT_OPTIONS)).toEqual({ timezone: '+0700' });
  });

  it('đã đăng ký dữ liệu locale vi: DatePipe dùng được "vi" và múi giờ +0700', () => {
    const pipe = TestBed.runInInjectionContext(
      () => new DatePipe(inject(LOCALE_ID), null, inject(DATE_PIPE_DEFAULT_OPTIONS)),
    );
    expect(pipe.transform('2026-11-30T17:30:00Z', 'dd/MM/yyyy HH:mm')).toBe('01/12/2026 00:30');
    expect(pipe.transform('2026-12-01T00:00:00+07:00', 'EEEE')).toBe('Thứ Ba');
  });
});
