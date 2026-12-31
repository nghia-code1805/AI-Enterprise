import { ChangeDetectionStrategy, Component, computed, effect, inject, input, untracked } from '@angular/core';
import { toObservable, toSignal } from '@angular/core/rxjs-interop';
import { FormControl, ReactiveFormsModule, Validators } from '@angular/forms';
import type { CashKind } from '@api/generated';
import { trimmedLength } from '@shared/forms';
import { LabelStore } from '@shared/labels';
import { MepDateInput, MepField, MepSelect, MepTextInput } from '@ui';
import { startWith, switchMap } from 'rxjs';
import { CashAccounts } from './cash-accounts';

/** Các ô có ở mọi phiếu thu, phiếu chi. `partyName` là người nộp hoặc người nhận tiền. */
export const moneyControls = () => ({
  cashAccountId: new FormControl<string | null>(null, Validators.required),
  docDate: new FormControl<string | null>(null, Validators.required),
  partyName: new FormControl<string | null>(null, trimmedLength(1, 200)),
  description: new FormControl<string | null>(null, trimmedLength(1, 1000)),
});
export type MoneyControls = ReturnType<typeof moneyControls>;

/** Quỹ, ngày, người nộp hoặc nhận, diễn giải. Đơn vị của phiếu là đơn vị của quỹ nên không có ô riêng. */
@Component({
  selector: 'mep-money-header',
  imports: [ReactiveFormsModule, MepDateInput, MepField, MepSelect, MepTextInput],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @let form = controls();
    <div class="mep-form-grid">
      <ng-content select="[party]" />
      <mep-field label="Quỹ" required [control]="form.cashAccountId" [hint]="unit()">
        <mep-select [formControl]="form.cashAccountId" [options]="options()" />
      </mep-field>
      <mep-field label="Ngày chứng từ" required [control]="form.docDate">
        <mep-date-input [formControl]="form.docDate" />
      </mep-field>
      <mep-field [label]="partyLabel()" required [control]="form.partyName">
        <mep-text-input [formControl]="form.partyName" [maxLength]="200" />
      </mep-field>
      <ng-content />
      <mep-field class="mep-form-wide" label="Diễn giải" required [control]="form.description">
        <mep-text-input [formControl]="form.description" [maxLength]="1000" />
      </mep-field>
    </div>
    @if (accounts.error(); as error) {
      <p class="mep-note" role="alert">
        Chưa tải được danh sách quỹ. {{ error.detail }}
        <button type="button" class="mep-link-button" (click)="accounts.reload()">Thử lại</button>
      </p>
    } @else if (options().length === 0 && !accounts.loading()) {
      <p class="mep-note" role="status">Không có quỹ nào bạn dùng được cho phiếu này.</p>
    }
  `,
})
export class MoneyHeader {
  readonly controls = input.required<MoneyControls>();
  readonly partyLabel = input.required<string>();
  /** Chỉ cho chọn quỹ của loại này; `null` là mọi loại. */
  readonly kind = input<CashKind | null>(null);
  /** Quỹ của bản nháp đang sửa. */
  readonly kept = input<string | null>(null);

  protected readonly accounts = inject(CashAccounts);
  private readonly labels = inject(LabelStore);
  private readonly chosen = toSignal(
    toObservable(this.controls).pipe(
      switchMap(({ cashAccountId }) => cashAccountId.valueChanges.pipe(startWith(cashAccountId.value))),
    ),
    { initialValue: null },
  );

  protected readonly options = computed(() => {
    const options = this.accounts.options(this.kind(), this.kept());
    const chosen = this.chosen();
    // Quỹ đã chọn mà chưa có tên: đang tải, hoặc ngoài phạm vi của người xem. Không để ô hiện id.
    return chosen === null || options.some(({ value }) => value === chosen)
      ? options
      : [...options, { value: chosen, label: this.accounts.loading() ? 'Đang tải…' : 'Quỹ bạn không xem được' }];
  });
  protected readonly unit = computed(() => {
    const account = this.accounts.find(this.chosen());
    const label = account === null ? null : this.labels.label('ORG_UNIT', account.orgUnitId)();
    return label === null || label === undefined ? '' : `Phiếu ghi cho đơn vị ${label.name}`;
  });

  constructor() {
    effect(() => {
      const account = this.accounts.find(this.chosen());
      if (account !== null) {
        this.labels.request('ORG_UNIT', account.orgUnitId);
        const kind = this.kind();
        if (kind !== null && account.kind !== kind) {
          // Vừa chọn khoản phải trả bằng loại quỹ khác.
          untracked(() => this.controls().cashAccountId.setValue(null));
        }
      }
    });
  }
}
