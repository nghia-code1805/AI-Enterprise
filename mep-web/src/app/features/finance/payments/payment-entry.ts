import { ChangeDetectionStrategy, Component, input, output, viewChild } from '@angular/core';
import type { PaymentKind, PaymentView, PaymentWriteRequest } from '@api/generated';
import type { ApiError } from '@core/errors';
import { ContributionForm } from './contribution-form';
import { PaymentForm, PaymentStart } from './payment-form';
import { SalaryPaymentForm } from './salary-payment-form';
import { TaxForm } from './tax-form';

/** Form của phiếu chi theo loại; dùng chung cho trang lập mới và trang sửa bản nháp. */
@Component({
  selector: 'mep-payment-entry',
  imports: [ContributionForm, PaymentForm, SalaryPaymentForm, TaxForm],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @switch (kind()) {
      @case ('SALARY') {
        <mep-salary-payment-form
          kind="SALARY"
          [payment]="payment()"
          [busy]="busy()"
          [error]="error()"
          (submitted)="submitted.emit($event)"
          (cancelled)="cancelled.emit()"
        />
      }
      @case ('SALARY_ADVANCE') {
        <mep-salary-payment-form
          kind="SALARY_ADVANCE"
          [payment]="payment()"
          [busy]="busy()"
          [error]="error()"
          (submitted)="submitted.emit($event)"
          (cancelled)="cancelled.emit()"
        />
      }
      @case ('INSURANCE') {
        <mep-contribution-form
          kind="INSURANCE"
          [payment]="payment()"
          [busy]="busy()"
          [error]="error()"
          (submitted)="submitted.emit($event)"
          (cancelled)="cancelled.emit()"
        />
      }
      @case ('INCOME_TAX') {
        <mep-contribution-form
          kind="INCOME_TAX"
          [payment]="payment()"
          [busy]="busy()"
          [error]="error()"
          (submitted)="submitted.emit($event)"
          (cancelled)="cancelled.emit()"
        />
      }
      @case ('TAX') {
        <mep-tax-form
          [payment]="payment()"
          [busy]="busy()"
          [error]="error()"
          (submitted)="submitted.emit($event)"
          (cancelled)="cancelled.emit()"
        />
      }
      @case ('CUSTOMER_REFUND') {
        <mep-payment-form
          kind="CUSTOMER_REFUND"
          [payment]="payment()"
          [start]="start()"
          [busy]="busy()"
          [error]="error()"
          (submitted)="submitted.emit($event)"
          (cancelled)="cancelled.emit()"
        />
      }
      @default {
        <mep-payment-form
          kind="SUPPLIER"
          [payment]="payment()"
          [start]="start()"
          [busy]="busy()"
          [error]="error()"
          (submitted)="submitted.emit($event)"
          (cancelled)="cancelled.emit()"
        />
      }
    }
  `,
})
export class PaymentEntry {
  readonly kind = input.required<PaymentKind>();
  readonly payment = input<PaymentView | null>(null);
  readonly start = input<PaymentStart>({ partnerId: null, settleDocId: null });
  readonly busy = input(false);
  readonly error = input<ApiError | null>(null);
  readonly submitted = output<PaymentWriteRequest>();
  readonly cancelled = output();

  private readonly partner = viewChild(PaymentForm);
  private readonly salary = viewChild(SalaryPaymentForm);
  private readonly contribution = viewChild(ContributionForm);
  private readonly tax = viewChild(TaxForm);

  markSaved(): void {
    (this.partner() ?? this.salary() ?? this.contribution() ?? this.tax())?.markSaved();
  }
}
