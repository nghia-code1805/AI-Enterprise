import {
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  effect,
  ElementRef,
  inject,
  Injector,
  input,
  signal,
  untracked,
} from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { ApiClient, OperationData } from '@api/api-client';
import type { CurrencyView, ExchangeRateView } from '@api/generated';
import { focusFirstError, showFormErrors, UnsavedChanges } from '@core/forms';
import { withIdempotencyKey } from '@core/http';
import { SessionStore } from '@core/session';
import { vietnamToday } from '@shared/dates';
import { compare } from '@shared/decimal/decimal';
import { decimalRange } from '@shared/forms';
import { Notifier } from '@shared/notify/notifier';
import { MepColumn, MepDataTable, MepDateInput, MepDecimalInput, MepField, MepTagView } from '@ui';
import { RowCommands } from '../common/row-commands';
import { RateListStore, RateOwner, RateRow, RateState } from './currency.store';

const RATE_STATE: Readonly<Record<RateState, MepTagView>> = {
  IN_USE: { label: 'Có hiệu lực', tone: 'good' },
  REPLACED: { label: 'Đã thay', tone: 'neutral' },
};

const rate = () =>
  new FormControl<string | null>(null, [Validators.required, decimalRange('0.0001', '999999999999999')]);

/**
 * Tỷ giá theo ngày của một ngoại tệ. Chỉ thêm, không sửa: nhập sai thì thêm dòng mới cùng ngày, dòng cũ ở lại, gạch mờ và ghi "Đã thay"
 * (ADR 0041).
 */
@Component({
  selector: 'mep-currency-rates',
  imports: [ReactiveFormsModule, MepDataTable, MepDateInput, MepDecimalInput, MepField],
  providers: [RateListStore, RateOwner, RowCommands],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2>Tỷ giá</h2>
    @if (formOpen()) {
      <form [formGroup]="form" novalidate (ngSubmit)="submit()">
        <div class="mep-form-grid">
          <mep-field label="Ngày" required [control]="form.controls.rateDate">
            <mep-date-input formControlName="rateDate" />
          </mep-field>
          <mep-field label="Giá mua" required [control]="form.controls.buyRate" [hint]="unitHint()">
            <mep-decimal-input formControlName="buyRate" kind="unitPrice" />
          </mep-field>
          <mep-field label="Giá bán" required [control]="form.controls.sellRate" [hint]="unitHint()">
            <mep-decimal-input formControlName="sellRate" kind="unitPrice" />
          </mep-field>
        </div>
        <p class="mep-note">Tỷ giá đã lưu không sửa, không xóa được. Ngày đã có tỷ giá thì dòng mới thay dòng cũ.</p>
        <div class="mep-form-actions">
          <button type="submit" class="mep-button" [disabled]="commands.busy()">
            {{ commands.busy() ? 'Đang lưu…' : 'Lưu tỷ giá' }}
          </button>
          <button
            type="button"
            class="mep-button mep-button-secondary"
            [disabled]="commands.busy()"
            (click)="discard()"
          >
            Hủy bỏ
          </button>
        </div>
      </form>
    } @else if (canCreate()) {
      <p><button type="button" class="mep-button" (click)="open()">Thêm tỷ giá</button></p>
    }
    <mep-data-table
      label="Tỷ giá"
      emptyText="Chưa có tỷ giá nào. Cần có để đánh giá lại số dư ngoại tệ cuối tháng."
      [columns]="columns"
      [rows]="list.items()"
      [totalItems]="list.totalItems()"
      [page]="list.page()"
      [size]="list.size()"
      [loading]="list.loading()"
      [rowStruck]="struck"
      [error]="list.error()?.detail ?? null"
      (pageChange)="list.setPage($event.page, $event.size)"
      (retry)="list.reload()"
    />
  `,
  styles: `
    form {
      margin-bottom: 1.25rem;
    }
  `,
})
export class CurrencyRates {
  readonly currency = input.required<CurrencyView>();

  protected readonly list = inject(RateListStore);
  protected readonly commands = inject(RowCommands);
  private readonly owner = inject(RateOwner);
  private readonly api = inject(ApiClient);
  private readonly session = inject(SessionStore);
  private readonly notifier = inject(Notifier);
  private readonly unsaved = inject(UnsavedChanges);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef).nativeElement;
  private readonly injector = inject(Injector);

  protected readonly columns: readonly MepColumn<RateRow>[] = [
    { field: 'rateDate', header: 'Ngày', type: 'date' },
    { field: 'buyRate', header: 'Giá mua', type: 'unitPrice' },
    { field: 'sellRate', header: 'Giá bán', type: 'unitPrice' },
    { field: 'state', header: 'Trạng thái', type: 'tag', tags: RATE_STATE },
    { field: 'createdAt', header: 'Lúc nhập', type: 'date', dateMode: 'datetime' },
    { field: 'createdBy', header: 'Người nhập', type: 'ref', refKind: 'USER' },
  ];
  protected readonly struck = (row: RateRow): boolean => row.state === 'REPLACED';
  protected readonly unitHint = computed(() => `Đồng Việt Nam cho 1 ${this.currency().code}.`);
  protected readonly canCreate = computed(
    () => this.session.can('masterdata.exchange-rate:create') && this.currency().status === 'ACTIVE',
  );
  protected readonly formOpen = signal(false);

  protected readonly form = new FormGroup({
    rateDate: new FormControl<string | null>(null, Validators.required),
    buyRate: rate(),
    sellRate: rate(),
  });

  constructor() {
    this.unsaved.track(() => this.formOpen() && this.form.dirty, inject(DestroyRef));
    const currencyId = computed(() => this.currency().id);
    effect(() => {
      this.owner.currencyId = currencyId();
      untracked(() => this.list.load({ page: 0 }));
    });
    effect(() => {
      const error = this.commands.error();
      if (error !== null) {
        showFormErrors(this.form, error, {});
        focusFirstError(this.host, this.injector);
      }
    });
  }

  protected open(): void {
    this.form.reset({ rateDate: vietnamToday(), buyRate: null, sellRate: null });
    this.formOpen.set(true);
  }

  protected submit(): void {
    this.form.markAllAsTouched();
    const { rateDate, buyRate, sellRate } = this.form.getRawValue();
    if (this.commands.busy()) {
      return;
    }
    if (buyRate !== null && sellRate !== null && compare(sellRate, buyRate) < 0) {
      this.form.controls.sellRate.setErrors({ server: 'Giá bán không được nhỏ hơn giá mua.' });
    }
    if (this.form.invalid || rateDate === null || buyRate === null || sellRate === null) {
      focusFirstError(this.host, this.injector);
      return;
    }
    const body = { currencyId: this.currency().id, rateDate, buyRate, sellRate };
    this.commands.add(
      (key) =>
        this.api.post<OperationData, { 201: ExchangeRateView }>(
          { url: '/api/exchange-rates', body },
          { context: withIdempotencyKey(key) },
        ),
      () => {
        this.formOpen.set(false);
        this.form.reset();
        this.notifier.info({ title: 'Đã lưu tỷ giá' });
        this.list.setPage(0, this.list.size());
      },
    );
  }

  protected async discard(): Promise<void> {
    if (await this.unsaved.confirmDiscard()) {
      this.formOpen.set(false);
      this.form.reset();
    }
  }
}
