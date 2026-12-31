import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { toObservable, toSignal } from '@angular/core/rxjs-interop';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import { ApiClient, OperationData } from '@api/api-client';
import type { PageResultCustomerBankAccountView, PageResultSupplierBankAccountView } from '@api/generated';
import { SessionStore } from '@core/session';
import { relatedData } from '@core/state';
import { MepField, MepSelect } from '@ui';
import { Observable, of, startWith, switchMap } from 'rxjs';

type Accounts = PageResultSupplierBankAccountView | PageResultCustomerBankAccountView;
export type PayeeKind = 'SUPPLIER' | 'CUSTOMER';

const RECENT_MS = 7 * 24 * 60 * 60_000;
const FIRST = { page: 0, size: 200 };

const accountsOf = (api: ApiClient, kind: PayeeKind, partnerId: string): Observable<Accounts> =>
  kind === 'SUPPLIER'
    ? api.get<OperationData, { 200: PageResultSupplierBankAccountView }>({
        url: '/api/suppliers/{partnerId}/bank-accounts',
        path: { partnerId },
        query: FIRST,
      })
    : api.get<OperationData, { 200: PageResultCustomerBankAccountView }>({
        url: '/api/customers/{partnerId}/bank-accounts',
        path: { partnerId },
        query: FIRST,
      });

/** Ô chọn tài khoản nhận tiền của đối tác, khi chi từ tài khoản ngân hàng. */
@Component({
  selector: 'mep-payee-account',
  imports: [ReactiveFormsModule, MepField, MepSelect],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (!allowed()) {
      <p class="mep-note" role="alert">
        Bạn không có quyền xem tài khoản ngân hàng của đối tác, nên chưa lập được phiếu chuyển khoản.
      </p>
    } @else if (accounts.failed()) {
      <p class="mep-note" role="alert">
        Chưa tải được tài khoản nhận tiền.
        <button type="button" class="mep-link-button" (click)="accounts.reload()">Thử lại</button>
      </p>
    } @else {
      <mep-field label="Tài khoản nhận" required [control]="control()">
        <mep-select [formControl]="control()" [options]="options()" />
      </mep-field>
      @if (none()) {
        <p class="mep-note" role="status">
          Đối tác này chưa có tài khoản ngân hàng nào đang dùng. Khai ở danh mục trước.
        </p>
      }
      @if (recent()) {
        <p class="mep-note" role="status" data-testid="payee-recent">
          Tài khoản này vừa khai hoặc vừa đổi trong 7 ngày qua, nên phiếu cần thêm một người duyệt.
        </p>
      }
    }
  `,
})
export class PayeeAccount {
  readonly control = input.required<FormControl<string | null>>();
  readonly kind = input.required<PayeeKind>();
  readonly partnerId = input.required<string | null>();

  private readonly api = inject(ApiClient);
  private readonly session = inject(SessionStore);
  private readonly openedAt = Date.now();

  protected readonly allowed = computed(() =>
    this.session.can(
      this.kind() === 'SUPPLIER' ? 'masterdata.supplier-bank-account:read' : 'masterdata.customer-bank-account:read',
    ),
  );
  private readonly owner = computed(() => {
    const id = this.partnerId();
    return id === null || !this.allowed() ? null : { id, kind: this.kind() };
  });
  protected readonly accounts = relatedData<{ id: string; kind: PayeeKind }, Accounts['items'] | null>(
    this.owner,
    ['md.supplier_bank_account', 'md.customer_bank_account'],
    null,
    ({ id, kind }) => accountsOf(this.api, kind, id).pipe(switchMap(({ items }) => of(items))),
  );
  private readonly chosen = toSignal(
    toObservable(this.control).pipe(switchMap((control) => control.valueChanges.pipe(startWith(control.value)))),
    { initialValue: null },
  );
  /** Các tài khoản đang dùng; bản nháp đang trỏ tài khoản đã ngừng thì vẫn hiện để người sửa thấy mà đổi. */
  protected readonly options = computed(() => {
    const chosen = this.chosen();
    const options = (this.accounts.data() ?? [])
      .filter(({ id, status }) => status === 'ACTIVE' || id === chosen)
      .map(({ id, bankName, accountNo, accountHolder, status }) => ({
        value: id,
        label: `${bankName} · ${accountNo} · ${accountHolder}${status === 'ACTIVE' ? '' : ' (đã ngừng dùng)'}`,
      }));
    return chosen === null || options.some(({ value }) => value === chosen)
      ? options
      : [...options, { value: chosen, label: this.accounts.data() === null ? 'Đang tải…' : 'Tài khoản không còn' }];
  });
  protected readonly none = computed(() => this.accounts.data()?.some(({ status }) => status === 'ACTIVE') === false);
  protected readonly recent = computed(() => {
    const changedAt = (this.accounts.data() ?? []).find(({ id }) => id === this.chosen())?.detailsChangedAt ?? null;
    return changedAt !== null && this.openedAt - new Date(changedAt).getTime() < RECENT_MS;
  });
}
