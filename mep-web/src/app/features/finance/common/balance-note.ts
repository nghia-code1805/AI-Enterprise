import { ChangeDetectionStrategy, Component, computed, inject, input, signal } from '@angular/core';
import { ApiClient } from '@api/api-client';
import type { CashBalanceView } from '@api/generated';
import { SessionStore } from '@core/session';
import { relatedData } from '@core/state';
import { compare } from '@shared/decimal/decimal';
import { formatVnd } from '@shared/format';
import { of } from 'rxjs';
import { cashBalances } from './cash-accounts';

/**
 * Số dư theo sổ của quỹ đang chọn, và lời nhắc khi số chi lớn hơn. Chỉ nhắc, không chặn: sổ có thể ghi chậm hơn tiền thật (TK-291). Không xem
 * được số dư thì không hiện gì.
 */
@Component({
  selector: 'mep-balance-note',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (balance(); as found) {
      <p [class]="short() ? 'mep-note' : 'mep-form-hint'" role="status" data-testid="cash-balance">
        {{ short() ? 'Quỹ chỉ còn' : 'Quỹ còn' }} {{ format(found.amount) }} đồng theo sổ{{ found.shared }}.
        @if (short()) {
          Sổ có thể ghi chậm hơn tiền thật, nên vẫn lập được phiếu.
        }
      </p>
    }
  `,
})
export class BalanceNote {
  readonly cashAccountId = input.required<string | null>();
  /** Số tiền sắp chi. */
  readonly amount = input<string | null>(null);

  private readonly api = inject(ApiClient);
  private readonly allowed = inject(SessionStore).can('finance.cash-account:read');
  protected readonly format = formatVnd;

  /** Không thuộc bản ghi nào: một bản ghi giữ chỗ, tải lại khi có phiếu ghi sổ. */
  private readonly balances = relatedData<{ id: string }, readonly CashBalanceView[]>(
    signal({ id: 'balances' }),
    ['fin.receipt', 'fin.payment'],
    [],
    () => (this.allowed ? cashBalances(this.api) : of([])),
  );
  protected readonly balance = computed(() => {
    const found = this.balances.data().find(({ cashAccountId }) => cashAccountId === this.cashAccountId());
    return found === undefined || found.balance === null
      ? null
      : {
          amount: found.balance,
          shared: found.sharedWith.length === 0 ? '' : ` (số dư chung với quỹ ${found.sharedWith.join(', ')})`,
        };
  });
  protected readonly short = computed(() => {
    const amount = this.amount();
    const balance = this.balance();
    return amount !== null && balance !== null && compare(amount, balance.amount) > 0;
  });
}
