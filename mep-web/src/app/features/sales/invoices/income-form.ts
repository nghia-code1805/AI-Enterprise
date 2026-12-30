import { ChangeDetectionStrategy, Component, effect, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormArray, FormGroup, ReactiveFormsModule } from '@angular/forms';
import { MepMoney } from '@ui';
import { totalAmount } from '../common/amounts';
import { IncomeLineForm, incomeLine, IncomeLinesEditor, incomeRequest, isBlankIncome } from './income-lines';
import { headerControls, InvoiceEntry, InvoiceHeader } from './invoice-entry';

/** Hóa đơn thu nhập khác (bán máy cũ, phế liệu không qua kho): dòng ghi tay, không đụng kho và đơn bán (ADR 0069). */
@Component({
  selector: 'mep-income-invoice-form',
  imports: [ReactiveFormsModule, IncomeLinesEditor, InvoiceHeader, MepMoney],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <form [formGroup]="form" novalidate (ngSubmit)="submit()">
      <mep-sales-invoice-header [controls]="form.controls" />
      <h2>Khoản thu</h2>
      <mep-income-lines [lines]="lines" />
      @if (linesError(); as text) {
        <p class="mep-form-error" role="alert">{{ text }}</p>
      }
      <p class="mep-form-total">Cộng tiền, chưa thuế: <mep-money [value]="total()" /></p>
      <p class="mep-form-hint">
        Dùng cho khoản không phải bán hàng: bán máy cũ, vật tư thừa không theo dõi kho. Thuế giá trị gia tăng tính lúc
        lưu.
      </p>
      <div class="mep-form-actions">
        <button type="submit" class="mep-button" [disabled]="busy()">{{ busy() ? 'Đang lưu…' : 'Lưu nháp' }}</button>
        <button type="button" class="mep-button mep-button-secondary" [disabled]="busy()" (click)="cancelled.emit()">
          Hủy bỏ
        </button>
      </div>
    </form>
  `,
})
export class IncomeInvoiceForm extends InvoiceEntry {
  protected override readonly linesField = 'incomeLines';
  protected override readonly lineNoun = 'khoản thu';

  protected readonly lines = new FormArray<IncomeLineForm>([]);
  protected readonly form = new FormGroup({ ...headerControls(), incomeLines: this.lines });

  constructor() {
    super();
    this.lines.valueChanges
      .pipe(takeUntilDestroyed())
      .subscribe(() => this.total.set(totalAmount(this.lines.getRawValue())));
    effect(() => {
      const invoice = this.invoice();
      untracked(() => {
        this.lines.clear();
        this.form.reset(this.headerOf(invoice));
        this.lines.push((invoice?.incomeLines ?? [undefined]).map((line) => incomeLine(line)));
      });
    });
  }

  protected isBlank(line: FormGroup): boolean {
    return isBlankIncome(line as IncomeLineForm);
  }

  protected submit(): void {
    if (this.complete()) {
      this.emit(this.form.getRawValue(), {
        kind: 'OTHER_INCOME',
        lines: null,
        incomeLines: this.lines.controls.map(incomeRequest),
      });
    }
  }
}
