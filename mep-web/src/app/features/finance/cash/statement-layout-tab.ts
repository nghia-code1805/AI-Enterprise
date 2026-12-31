import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormArray, FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import type { CsvDelimiter, DateFormat, StatementLayoutWriteRequest, ThousandsSeparator } from '@api/generated';
import type { ApiError } from '@core/errors';
import { textOrNull, trimmedLength } from '@shared/forms';
import { optionsOf } from '@shared/records';
import { MepField, MepLineColumn, MepLineGrid, MepSelect, MepTextInput } from '@ui';
import { StatementLayout, StatementLayoutStore } from './cash-account.store';
import { LayoutTab } from './layout-tab';

type Money = 'TWO' | 'ONE';
type NameLine = FormGroup<{ name: FormControl<string | null> }>;

const DATE_FORMAT: Readonly<Record<DateFormat, string>> = {
  DMY_SLASH: 'Ngày/tháng/năm (31/12/2026)',
  DMY_DASH: 'Ngày-tháng-năm (31-12-2026)',
  YMD_DASH: 'Năm-tháng-ngày (2026-12-31)',
};
const THOUSANDS: Readonly<Record<ThousandsSeparator, string>> = {
  COMMA: 'Dấu phẩy (1,250,000)',
  DOT: 'Dấu chấm (1.250.000)',
};
const DELIMITER: Readonly<Record<CsvDelimiter, string>> = {
  COMMA: 'Dấu phẩy',
  SEMICOLON: 'Dấu chấm phẩy',
  TAB: 'Dấu tab',
};
const MONEY: Readonly<Record<Money, string>> = {
  TWO: 'Hai cột: tiền ra và tiền vào',
  ONE: 'Một cột có dấu, số âm là tiền ra',
};
const MAX_NAMES = 5;

const title = (required: boolean) => new FormControl<string | null>(null, trimmedLength(required ? 1 : 0, 200));

/** Mẫu cột của tệp sao kê ngân hàng xuất ra: tiêu đề nào trên tệp chứa ngày, diễn giải, số tiền. */
@Component({
  selector: 'mep-statement-layout-tab',
  imports: [ReactiveFormsModule, MepField, MepLineGrid, MepSelect, MepTextInput],
  providers: [StatementLayoutStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (store.doc(); as layout) {
      <p class="mep-form-hint">
        {{ layout.declared ? '' : 'Quỹ này chưa khai mẫu.' }} Mở một tệp sao kê của ngân hàng rồi chép đúng tiêu đề từng
        cột vào đây. Khai xong thì nhập sao kê bằng tệp được.
      </p>
      <form [formGroup]="form" novalidate (ngSubmit)="save()">
        <div class="mep-form-grid">
          <mep-field label="Cột ngày giao dịch" required [control]="form.controls.dateColumn">
            <mep-text-input [formControl]="form.controls.dateColumn" [maxLength]="200" />
          </mep-field>
          <mep-field label="Cách ghi ngày" required [control]="form.controls.dateFormat">
            <mep-select [formControl]="form.controls.dateFormat" [options]="dateFormats" />
          </mep-field>
          <mep-field label="Cách ghi số tiền" required [control]="form.controls.money">
            <mep-select [formControl]="form.controls.money" [options]="moneyModes" />
          </mep-field>
          @if (twoColumns()) {
            <mep-field label="Cột tiền ra (ghi nợ)" required [control]="form.controls.debitColumn">
              <mep-text-input [formControl]="form.controls.debitColumn" [maxLength]="200" />
            </mep-field>
            <mep-field label="Cột tiền vào (ghi có)" required [control]="form.controls.creditColumn">
              <mep-text-input [formControl]="form.controls.creditColumn" [maxLength]="200" />
            </mep-field>
          } @else {
            <mep-field label="Cột số tiền" required [control]="form.controls.amountColumn">
              <mep-text-input [formControl]="form.controls.amountColumn" [maxLength]="200" />
            </mep-field>
          }
          <mep-field label="Dấu ngăn hàng nghìn" required [control]="form.controls.thousandsSeparator">
            <mep-select [formControl]="form.controls.thousandsSeparator" [options]="thousands" />
          </mep-field>
          <mep-field
            label="Cột số tham chiếu"
            [control]="form.controls.refColumn"
            hint="Nên khai: nhờ nó mà không nhập trùng giao dịch."
          >
            <mep-text-input [formControl]="form.controls.refColumn" [maxLength]="200" />
          </mep-field>
          <mep-field
            label="Cột số dư"
            [control]="form.controls.balanceColumn"
            hint="Có thì hệ thống kiểm được tệp có thiếu dòng không."
          >
            <mep-text-input [formControl]="form.controls.balanceColumn" [maxLength]="200" />
          </mep-field>
          <mep-field label="Dấu ngăn cột của tệp CSV" required [control]="form.controls.csvDelimiter">
            <mep-select [formControl]="form.controls.csvDelimiter" [options]="delimiters" />
          </mep-field>
        </div>
        <h2>Cột diễn giải</h2>
        <mep-line-grid
          label="Cột diễn giải"
          [lines]="names"
          [columns]="nameColumns"
          [createLine]="createName"
          [readonly]="!editing()"
          [canAdd]="nameCount() < maxNames"
        />
        @if (layoutError(); as text) {
          <p class="mep-form-error" role="alert">{{ text }}</p>
        }
        @if (editing()) {
          <div class="mep-form-actions">
            <button type="submit" class="mep-button" [disabled]="store.saving()">
              {{ store.saving() ? 'Đang lưu…' : 'Lưu' }}
            </button>
            <button
              type="button"
              class="mep-button mep-button-secondary"
              [disabled]="store.saving()"
              (click)="cancel()"
            >
              Hủy bỏ
            </button>
          </div>
        } @else if (canUpdate()) {
          <div class="mep-form-actions">
            <button type="button" class="mep-button" [disabled]="!store.idle()" (click)="edit()">
              {{ layout.declared ? 'Sửa mẫu' : 'Khai mẫu' }}
            </button>
          </div>
        }
      </form>
    } @else if (store.error(); as error) {
      <p role="alert">
        Không mở được mẫu tệp. {{ error.detail }}
        <button type="button" class="mep-link-button" (click)="store.reload()">Thử lại</button>
      </p>
    } @else {
      <p role="status">Đang tải…</p>
    }
  `,
})
export class StatementLayoutTab extends LayoutTab<StatementLayout, StatementLayoutWriteRequest> {
  protected readonly store = inject(StatementLayoutStore);
  protected readonly dateFormats = optionsOf(DATE_FORMAT);
  protected readonly thousands = optionsOf(THOUSANDS);
  protected readonly delimiters = optionsOf(DELIMITER);
  protected readonly moneyModes = optionsOf(MONEY);
  protected readonly maxNames = MAX_NAMES;
  protected readonly nameColumns: readonly MepLineColumn[] = [
    { field: 'name', header: 'Tiêu đề cột trên tệp', kind: 'text', maxLength: 200, required: true },
  ];
  protected readonly names = new FormArray<NameLine>([]);
  protected readonly form = new FormGroup({
    dateColumn: title(true),
    dateFormat: new FormControl<DateFormat | null>(null, Validators.required),
    money: new FormControl<Money | null>('TWO', Validators.required),
    debitColumn: title(true),
    creditColumn: title(true),
    amountColumn: title(true),
    thousandsSeparator: new FormControl<ThousandsSeparator | null>(null, Validators.required),
    refColumn: title(false),
    balanceColumn: title(false),
    csvDelimiter: new FormControl<CsvDelimiter | null>(null, Validators.required),
    descriptionColumns: this.names,
  });
  private readonly money = signal<Money | null>('TWO');
  protected readonly twoColumns = computed(() => this.money() !== 'ONE');
  protected readonly nameCount = signal(0);
  protected readonly layoutError = signal<string | null>(null);
  protected readonly createName = (): NameLine => nameLine(null);

  constructor() {
    super();
    this.form.controls.money.valueChanges.pipe(takeUntilDestroyed()).subscribe((mode) => this.money.set(mode));
    this.names.valueChanges.pipe(takeUntilDestroyed()).subscribe(() => {
      this.nameCount.set(this.names.length);
      this.layoutError.set(null);
    });
  }

  protected fill(layout: StatementLayout): void {
    this.names.clear();
    for (const name of layout.descriptionColumns.length === 0 ? [null] : layout.descriptionColumns) {
      this.names.push(nameLine(name));
    }
    this.form.reset({
      ...layout,
      money: layout.amountColumn === null ? 'TWO' : 'ONE',
      descriptionColumns: this.names.getRawValue(),
    });
  }

  protected override complete(): boolean {
    // Cách ghi tiền không dùng tới thì ô của nó không được chặn lưu.
    const { debitColumn, creditColumn, amountColumn } = this.form.controls;
    const [used, unused] = this.twoColumns()
      ? [[debitColumn, creditColumn], [amountColumn]]
      : [[amountColumn], [debitColumn, creditColumn]];
    used.forEach((control) => control.enable({ emitEvent: false }));
    unused.forEach((control) => control.disable({ emitEvent: false }));
    if (this.names.length === 0) {
      this.layoutError.set('Cần ít nhất một cột diễn giải.');
      return false;
    }
    return super.complete();
  }

  protected toBody(): StatementLayoutWriteRequest {
    const value = this.form.getRawValue();
    const two = this.twoColumns();
    return {
      dateColumn: value.dateColumn?.trim() ?? '',
      dateFormat: value.dateFormat ?? 'DMY_SLASH',
      descriptionColumns: value.descriptionColumns.map(({ name }) => name?.trim() ?? ''),
      refColumn: textOrNull(value.refColumn),
      balanceColumn: textOrNull(value.balanceColumn),
      debitColumn: two ? textOrNull(value.debitColumn) : null,
      creditColumn: two ? textOrNull(value.creditColumn) : null,
      amountColumn: two ? null : textOrNull(value.amountColumn),
      thousandsSeparator: value.thousandsSeparator ?? 'COMMA',
      csvDelimiter: value.csvDelimiter ?? 'COMMA',
    };
  }

  protected override fieldOf(field: string): string {
    return field.replace(/^(descriptionColumns\[\d+\])$/, '$1.name');
  }

  protected override showErrors(error: ApiError): void {
    this.layoutError.set(error.errors.find(({ field }) => field === 'columns')?.message ?? null);
    super.showErrors(error);
  }
}

const nameLine = (name: string | null): NameLine =>
  new FormGroup({ name: new FormControl<string | null>(name, trimmedLength(1, 200)) });
