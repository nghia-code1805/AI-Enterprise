import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  effect,
  inject,
  input,
  signal,
  untracked,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { ApiClient } from '@api/api-client';
import type { CashLedgerEntryView, CashLedgerView } from '@api/generated';
import { toStoreError } from '@core/state';
import { monthStart, vietnamToday } from '@shared/dates';
import { workLink, workTypeLabel } from '@shared/document';
import { MepColumn, MepDataTable, MepDateInput, MepMoney } from '@ui';
import type { Subscription } from 'rxjs';
import { cashLedger } from './cash-account.store';

type Row = CashLedgerEntryView & { docText: string };

const SIZE = 50;

/** Sổ quỹ lấy từ sổ cái: số đầu kỳ, từng lần thu chi với số dư sau đó, số cuối kỳ. */
@Component({
  selector: 'mep-cash-ledger',
  imports: [FormsModule, MepDataTable, MepDateInput, MepMoney],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="mep-ledger-filter" role="search" aria-label="Khoảng ngày của sổ quỹ">
      <mep-date-input ariaLabel="Từ ngày" [ngModel]="range().from" (ngModelChange)="setRange('from', $event)" />
      <mep-date-input ariaLabel="Đến ngày" [ngModel]="range().to" (ngModelChange)="setRange('to', $event)" />
    </div>
    @if (totals(); as sums) {
      @if (sums.sharedWith.length > 0) {
        <p class="mep-note">
          Quỹ này dùng chung tài khoản sổ cái với quỹ {{ sums.sharedWith.join(', ') }}, nên sổ dưới đây gồm cả hai.
        </p>
      }
      <dl class="mep-totals" data-testid="ledger-totals">
        <div>
          <dt>Số dư đầu kỳ</dt>
          <dd><mep-money [value]="sums.opening" /></dd>
        </div>
        <div>
          <dt>Thu trong kỳ</dt>
          <dd><mep-money [value]="sums.received" /></dd>
        </div>
        <div>
          <dt>Chi trong kỳ</dt>
          <dd><mep-money [value]="sums.paid" /></dd>
        </div>
        <div>
          <dt>Số dư cuối kỳ</dt>
          <dd><mep-money [value]="sums.closing" /></dd>
        </div>
      </dl>
    }
    <mep-data-table
      label="Sổ quỹ"
      emptyText="Không có thu chi nào trong khoảng ngày này."
      [columns]="columns"
      [rows]="rows()"
      [loading]="loading()"
      [error]="error()"
      [rowLink]="linkOf"
      (retry)="load()"
    />
    @if (cursor() !== null) {
      <p>
        <button type="button" class="mep-button mep-button-secondary" [disabled]="loading()" (click)="more()">
          Xem thêm
        </button>
      </p>
    }
  `,
  styles: `
    .mep-ledger-filter {
      display: flex;
      flex-wrap: wrap;
      gap: 0.5rem 0.75rem;
      margin-bottom: 0.75rem;
    }
    mep-date-input {
      flex: 0 0 11rem;
    }
  `,
})
export class CashLedger {
  readonly accountId = input.required<string>();

  private readonly api = inject(ApiClient);
  private readonly destroyRef = inject(DestroyRef);

  protected readonly range = signal({ from: monthStart(vietnamToday()), to: vietnamToday() });
  protected readonly totals = signal<CashLedgerView | null>(null);
  protected readonly rows = signal<readonly Row[]>([]);
  protected readonly cursor = signal<string | null>(null);
  protected readonly loading = signal(false);
  protected readonly error = signal<string | null>(null);
  private request: Subscription | null = null;

  protected readonly columns: readonly MepColumn<Row>[] = [
    { field: 'entryDate', header: 'Ngày', type: 'date' },
    { field: 'docText', header: 'Chứng từ' },
    { field: 'description', header: 'Diễn giải' },
    { field: 'received', header: 'Thu', type: 'money' },
    { field: 'paid', header: 'Chi', type: 'money' },
    { field: 'balance', header: 'Còn lại', type: 'money' },
  ];
  protected readonly linkOf = ({ docType, docId }: Row): string | null =>
    workLink({ type: docType, id: docId, party: null })?.path ?? null;

  constructor() {
    effect(() => {
      this.accountId();
      untracked(() => this.load());
    });
  }

  protected load(): void {
    this.fetch(null);
  }

  protected more(): void {
    this.fetch(this.cursor());
  }

  protected setRange(end: 'from' | 'to', value: string | null): void {
    if (value !== null && value !== this.range()[end]) {
      this.range.update((range) => ({ ...range, [end]: value }));
      this.load();
    }
  }

  private fetch(cursor: string | null): void {
    this.request?.unsubscribe();
    this.loading.set(true);
    this.error.set(null);
    this.request = cashLedger(this.api, this.accountId(), {
      ...this.range(),
      size: SIZE,
      ...(cursor === null ? {} : { cursor }),
    })
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (book) => {
          const added = book.entries.items.map((entry) => ({
            ...entry,
            docText: `${workTypeLabel(entry.docType)} ${entry.docNo ?? ''}`.trim(),
          }));
          this.totals.set(book);
          this.rows.update((rows) => (cursor === null ? added : [...rows, ...added]));
          this.cursor.set(book.entries.nextCursor);
          this.loading.set(false);
        },
        error: (failure: unknown) => {
          const { detail, errors } = toStoreError(failure);
          this.error.set(errors[0]?.message ?? detail);
          this.loading.set(false);
        },
      });
  }
}
