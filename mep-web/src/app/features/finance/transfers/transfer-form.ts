import { ChangeDetectionStrategy, Component, computed, effect, inject, output, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import type { TransferCandidateView, TransferOrderCreateRequest } from '@api/generated';
import { EntryForm, type Refusal } from '@core/forms';
import { vietnamToday } from '@shared/dates';
import { sum } from '@shared/decimal/decimal';
import { MepDate, MepDateInput, MepField, MepMoney, MepSelect } from '@ui';
import { catchError, of, startWith, Subject, switchMap } from 'rxjs';
import { CashAccounts } from '../common/cash-accounts';
import { PAYMENT_KIND } from '../common/names';
import { TransferOrders } from './transfer-order.store';

const isPayroll = ({ kind }: TransferCandidateView): boolean => kind === 'SALARY' || kind === 'SALARY_ADVANCE';

/** Lập lệnh: chọn tài khoản chi rồi tích các phiếu chi đã duyệt sẽ đi trong một tệp. */
@Component({
  selector: 'mep-transfer-form',
  imports: [MepDate, MepDateInput, MepField, MepMoney, MepSelect, ReactiveFormsModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <form [formGroup]="form" novalidate (ngSubmit)="submit()">
      <div class="mep-form-grid">
        <mep-field label="Tài khoản chi" required [control]="form.controls.cashAccountId">
          <mep-select [formControl]="form.controls.cashAccountId" [options]="banks()" />
        </mep-field>
        <mep-field label="Ngày lập" required [control]="form.controls.orderDate">
          <mep-date-input [formControl]="form.controls.orderDate" />
        </mep-field>
      </div>
      <h2>Phiếu chi</h2>
      @if (failed()) {
        <p class="mep-note" role="alert">
          Chưa tải được các phiếu chi.
          <button type="button" class="mep-link-button" (click)="again.next()">Thử lại</button>
        </p>
      } @else if (form.controls.cashAccountId.value === null) {
        <p class="mep-form-hint">Chọn tài khoản chi để thấy các phiếu chi đã duyệt mà chưa trả.</p>
      } @else if (candidates() === null) {
        <p role="status">Đang tải…</p>
      } @else if (candidates()?.length === 0) {
        <p class="mep-form-hint" data-testid="no-candidates">
          Tài khoản này không còn phiếu chi nào chờ chuyển. Chỉ phiếu đã duyệt, chưa ở lệnh khác và chưa khớp sao kê mới
          hiện ở đây; phiếu nộp thuế, bảo hiểm không đi bằng lệnh.
        </p>
      } @else {
        <div class="mep-candidates">
          <table aria-label="Phiếu chi chờ chuyển">
            <thead>
              <tr>
                <th scope="col">
                  <input
                    type="checkbox"
                    aria-label="Chọn mọi phiếu trả nhà cung cấp, khách hàng"
                    [checked]="allPicked()"
                    (change)="pickAll()"
                  />
                </th>
                <th scope="col">Phiếu chi</th>
                <th scope="col">Ngày</th>
                <th scope="col">Người nhận</th>
                <th scope="col">Loại</th>
                <th scope="col">Diễn giải</th>
                <th scope="col" class="mep-candidates-number">Số tiền</th>
              </tr>
            </thead>
            <tbody>
              @for (payment of candidates(); track payment.paymentId) {
                <tr>
                  <td>
                    <input
                      type="checkbox"
                      [attr.aria-label]="'Chọn phiếu ' + payment.docNo"
                      [checked]="picked().has(payment.paymentId)"
                      (change)="toggle(payment.paymentId)"
                    />
                  </td>
                  <td>{{ payment.docNo }}</td>
                  <td><mep-date [value]="payment.docDate" /></td>
                  <td>{{ payment.payeeName }}</td>
                  <td>{{ kinds[payment.kind] }}</td>
                  <td>{{ payment.description }}</td>
                  <td class="mep-candidates-number"><mep-money [value]="payment.amount" /></td>
                </tr>
                @if (problems()[payment.paymentId]; as problem) {
                  <tr>
                    <td></td>
                    <td colspan="6" class="mep-form-error">{{ problem }}</td>
                  </tr>
                }
              }
            </tbody>
          </table>
        </div>
        <p role="status" data-testid="picked">
          Đã chọn {{ chosen().length }} phiếu, tổng <mep-money [value]="total()" /> đồng.
        </p>
      }
      @if (mixed()) {
        <p class="mep-form-error" role="alert">
          Phiếu chi lương hoặc tạm ứng phải đứng riêng, mỗi lệnh một phiếu. Bỏ chọn các phiếu còn lại.
        </p>
      } @else if (nothing()) {
        <p class="mep-form-error" role="alert">Chọn ít nhất một phiếu chi.</p>
      }
      <div class="mep-form-actions">
        <button type="submit" class="mep-button" [disabled]="busy()">{{ busy() ? 'Đang lập…' : 'Lập lệnh' }}</button>
        <button type="button" class="mep-button mep-button-secondary" [disabled]="busy()" (click)="cancelled.emit()">
          Hủy bỏ
        </button>
      </div>
    </form>
  `,
  styles: `
    .mep-candidates {
      overflow-x: auto;
    }
    table {
      width: 100%;
      border-collapse: collapse;
    }
    th,
    td {
      padding: 0.375rem 0.75rem;
      border-bottom: 1px solid var(--p-content-border-color, #e2e8f0);
      text-align: left;
      vertical-align: top;
    }
    .mep-candidates-number {
      text-align: right;
    }
  `,
})
export class TransferForm extends EntryForm {
  readonly submitted = output<TransferOrderCreateRequest>();

  private readonly accounts = inject(CashAccounts);
  private readonly api = inject(TransferOrders);
  protected readonly form = new FormGroup({
    cashAccountId: new FormControl<string | null>(null, Validators.required),
    orderDate: new FormControl<string | null>(vietnamToday(), Validators.required),
  });
  protected readonly kinds = PAYMENT_KIND;
  protected readonly banks = computed(() => this.accounts.options('BANK'));
  protected readonly candidates = signal<readonly TransferCandidateView[] | null>(null);
  protected readonly failed = signal(false);
  protected readonly again = new Subject<void>();
  protected readonly picked = signal<ReadonlySet<string>>(new Set());
  protected readonly nothing = signal(false);
  /** Vì sao một phiếu không đi được trong lệnh này, theo id phiếu. */
  protected readonly problems = signal<Readonly<Record<string, string>>>({});

  protected readonly chosen = computed(() =>
    (this.candidates() ?? []).filter(({ paymentId }) => this.picked().has(paymentId)),
  );
  protected readonly total = computed(() => sum(this.chosen().map(({ amount }) => amount)));
  protected readonly mixed = computed(() => this.chosen().length > 1 && this.chosen().some(isPayroll));
  private readonly partners = computed(() => (this.candidates() ?? []).filter((payment) => !isPayroll(payment)));
  protected readonly allPicked = computed(
    () => this.partners().length > 0 && this.partners().every(({ paymentId }) => this.picked().has(paymentId)),
  );

  constructor() {
    super();
    const { cashAccountId } = this.form.controls;
    cashAccountId.valueChanges
      .pipe(
        switchMap((id) =>
          this.again.pipe(
            startWith(undefined),
            switchMap(() => {
              this.candidates.set(null);
              this.failed.set(false);
              this.pick([]);
              return id === null
                ? of(null)
                : this.api.candidates(id).pipe(
                    catchError(() => {
                      this.failed.set(true);
                      return of(null);
                    }),
                  );
            }),
          ),
        ),
        takeUntilDestroyed(),
      )
      .subscribe((found) => this.candidates.set(found));
    // Doanh nghiệp chỉ có một tài khoản ngân hàng thì khỏi phải chọn.
    effect(() => {
      const [only, ...others] = this.banks();
      if (only !== undefined && others.length === 0 && cashAccountId.pristine && cashAccountId.value === null) {
        cashAccountId.setValue(only.value);
      }
    });
  }

  protected toggle(id: string): void {
    const picked = new Set(this.picked());
    if (!picked.delete(id)) {
      picked.add(id);
    }
    this.pick([...picked]);
    this.form.markAsDirty();
  }

  protected pickAll(): void {
    this.pick(this.allPicked() ? [] : this.partners().map(({ paymentId }) => paymentId));
    this.form.markAsDirty();
  }

  protected submit(): void {
    const complete = this.complete();
    const paymentIds = this.chosen().map(({ paymentId }) => paymentId);
    this.nothing.set(paymentIds.length === 0);
    const { cashAccountId, orderDate } = this.form.getRawValue();
    if (complete && paymentIds.length > 0 && !this.mixed()) {
      this.submitted.emit({ cashAccountId: cashAccountId ?? '', orderDate: orderDate ?? '', paymentIds });
    }
  }

  /** Lõi báo lỗi theo thứ tự phiếu đã gửi, cùng thứ tự với `chosen`. */
  protected override showErrors(error: Refusal): void {
    const messages = new Map(error.errors.map(({ field, message }) => [field, message]));
    this.problems.set(
      Object.fromEntries(
        this.chosen().map(({ paymentId }, at) => [paymentId, messages.get(`paymentIds[${String(at)}]`) ?? '']),
      ),
    );
    super.showErrors(error);
  }

  private pick(ids: readonly string[]): void {
    this.picked.set(new Set(ids));
    this.nothing.set(false);
    this.problems.set({});
  }
}
