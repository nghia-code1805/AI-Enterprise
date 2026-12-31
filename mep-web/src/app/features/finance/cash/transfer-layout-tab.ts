import { ChangeDetectionStrategy, Component, inject, numberAttribute, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormArray, FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import type { FileFormat, TransferField, TransferLayoutBody } from '@api/generated';
import type { ApiError } from '@core/errors';
import { decimalRange, trimmedLength } from '@shared/forms';
import { optionsOf } from '@shared/records';
import { MepDecimalInput, MepField, MepLineColumn, MepLineGrid, MepSelect } from '@ui';
import { TransferLayout, TransferLayoutStore } from './cash-account.store';
import { LayoutTab } from './layout-tab';

const FIELD: Readonly<Record<TransferField, string>> = {
  STT: 'Số thứ tự',
  ACCOUNT_NO: 'Số tài khoản nhận',
  ACCOUNT_HOLDER: 'Chủ tài khoản',
  BANK_NAME: 'Tên ngân hàng nhận',
  BANK_CODE: 'Mã ngân hàng nhận',
  AMOUNT: 'Số tiền',
  CONTENT: 'Nội dung chuyển khoản',
};
/** Thiếu một trong các cột này thì ngân hàng không trả được, hoặc sao kê về không tự khớp được. */
const REQUIRED: readonly TransferField[] = ['ACCOUNT_NO', 'ACCOUNT_HOLDER', 'AMOUNT', 'CONTENT'];
const FORMAT: Readonly<Record<FileFormat, string>> = { XLSX: 'Excel (.xlsx)', CSV: 'CSV' };

type ColumnLine = FormGroup<{ title: FormControl<string | null>; field: FormControl<TransferField | null> }>;
type CodeLine = FormGroup<{ bankName: FormControl<string | null>; code: FormControl<string | null> }>;

/** Mẫu tệp chuyển tiền để tải lên ngân hàng: thứ tự các cột, giới hạn của tệp, bảng mã ngân hàng. */
@Component({
  selector: 'mep-transfer-layout-tab',
  imports: [ReactiveFormsModule, MepDecimalInput, MepField, MepLineGrid, MepSelect],
  providers: [TransferLayoutStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (store.doc(); as layout) {
      <p class="mep-form-hint">
        {{ layout.declared ? '' : 'Quỹ này chưa khai mẫu, đang dùng mẫu chung.' }} Khai theo tệp mẫu của ngân hàng: đúng
        tiêu đề, đúng thứ tự cột.
      </p>
      <form [formGroup]="form" novalidate (ngSubmit)="save()">
        <div class="mep-form-grid">
          <mep-field label="Loại tệp" required [control]="form.controls.fileFormat">
            <mep-select [formControl]="form.controls.fileFormat" [options]="formats" />
          </mep-field>
          <mep-field
            label="Nội dung dài nhất (ký tự)"
            required
            [control]="form.controls.contentMaxLength"
            hint="Từ 20 đến 500, theo hướng dẫn của ngân hàng."
          >
            <mep-decimal-input [formControl]="form.controls.contentMaxLength" kind="integer" />
          </mep-field>
          <mep-field label="Số dòng nhiều nhất một tệp" required [control]="form.controls.maxRows">
            <mep-decimal-input [formControl]="form.controls.maxRows" kind="integer" />
          </mep-field>
        </div>
        <h2>Các cột, từ trái sang</h2>
        <mep-line-grid
          label="Các cột của tệp"
          [lines]="columns"
          [columns]="columnColumns"
          [createLine]="createColumn"
          [readonly]="!editing()"
          [canAdd]="columnCount() < 20"
        />
        @if (columnsError(); as text) {
          <p class="mep-form-error" role="alert">{{ text }}</p>
        }
        @if (needsCodes()) {
          <h2>Mã ngân hàng nhận</h2>
          <p class="mep-form-hint">
            Tên ghi đúng như ở tài khoản của nhà cung cấp, khách hàng, nhân viên; mã theo bảng mã của ngân hàng chuyển.
          </p>
          <mep-line-grid
            label="Mã ngân hàng nhận"
            [lines]="codes"
            [columns]="codeColumns"
            [createLine]="createCode"
            [readonly]="!editing()"
          />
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
export class TransferLayoutTab extends LayoutTab<TransferLayout, TransferLayoutBody> {
  protected readonly store = inject(TransferLayoutStore);
  protected readonly formats = optionsOf(FORMAT);
  protected readonly columnColumns: readonly MepLineColumn[] = [
    { field: 'title', header: 'Tiêu đề cột', kind: 'text', maxLength: 200, required: true },
    { field: 'field', header: 'Nội dung', kind: 'select', options: optionsOf(FIELD), required: true },
  ];
  protected readonly codeColumns: readonly MepLineColumn[] = [
    { field: 'bankName', header: 'Tên ngân hàng', kind: 'text', maxLength: 200, required: true },
    { field: 'code', header: 'Mã', kind: 'text', maxLength: 50, required: true },
  ];
  protected readonly columns = new FormArray<ColumnLine>([]);
  protected readonly codes = new FormArray<CodeLine>([]);
  protected readonly form = new FormGroup({
    fileFormat: new FormControl<FileFormat | null>(null, Validators.required),
    contentMaxLength: new FormControl<string | null>(null, [Validators.required, decimalRange('20', '500')]),
    maxRows: new FormControl<string | null>(null, [Validators.required, decimalRange('1', '5000')]),
    columns: this.columns,
    bankCodes: this.codes,
  });
  protected readonly columnCount = signal(0);
  protected readonly needsCodes = signal(false);
  protected readonly columnsError = signal<string | null>(null);
  protected readonly createColumn = (): ColumnLine => columnLine(null, null);
  protected readonly createCode = (): CodeLine => codeLine(null, null);

  constructor() {
    super();
    this.columns.valueChanges.pipe(takeUntilDestroyed()).subscribe(() => {
      this.columnCount.set(this.columns.length);
      this.needsCodes.set(this.columns.getRawValue().some(({ field }) => field === 'BANK_CODE'));
      this.columnsError.set(null);
    });
  }

  protected fill(layout: TransferLayout): void {
    this.columns.clear();
    this.codes.clear();
    layout.columns.forEach(({ title, field }) => this.columns.push(columnLine(title, field)));
    layout.bankCodes.forEach(({ bankName, code }) => this.codes.push(codeLine(bankName, code)));
    const { fileFormat, contentMaxLength, maxRows } = this.form.controls;
    fileFormat.reset(layout.fileFormat);
    contentMaxLength.reset(String(layout.contentMaxLength));
    maxRows.reset(String(layout.maxRows));
    this.form.markAsPristine();
  }

  protected override complete(): boolean {
    const fields = this.columns.getRawValue().map(({ field }) => field);
    const missing = REQUIRED.filter((field) => !fields.includes(field));
    const twice = fields.find((field, index) => field !== null && fields.indexOf(field) !== index);
    this.columnsError.set(
      missing.length > 0
        ? `Thiếu cột: ${missing.map((field) => FIELD[field].toLowerCase()).join(', ')}.`
        : twice != null
          ? `Hai cột cùng là "${FIELD[twice].toLowerCase()}".`
          : null,
    );
    return super.complete() && this.columnsError() === null;
  }

  protected toBody(): TransferLayoutBody {
    const { fileFormat, contentMaxLength, maxRows, columns, bankCodes } = this.form.getRawValue();
    return {
      fileFormat: fileFormat ?? 'XLSX',
      contentMaxLength: numberAttribute(contentMaxLength),
      maxRows: numberAttribute(maxRows),
      columns: columns.map(({ title, field }) => ({ title: title?.trim() ?? '', field: field ?? 'STT' })),
      bankCodes: bankCodes.map(({ bankName, code }) => ({
        bankName: bankName?.trim() ?? '',
        code: code?.trim() ?? '',
      })),
    };
  }

  protected override showErrors(error: ApiError): void {
    this.columnsError.set(error.errors.find(({ field }) => field === 'columns')?.message ?? null);
    super.showErrors(error);
  }
}

const columnLine = (title: string | null, field: TransferField | null): ColumnLine =>
  new FormGroup({
    title: new FormControl<string | null>(title, trimmedLength(1, 200)),
    field: new FormControl<TransferField | null>(field, Validators.required),
  });
const codeLine = (bankName: string | null, code: string | null): CodeLine =>
  new FormGroup({
    bankName: new FormControl<string | null>(bankName, trimmedLength(1, 200)),
    code: new FormControl<string | null>(code, trimmedLength(1, 50)),
  });
