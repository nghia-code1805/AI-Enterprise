import {
  ChangeDetectionStrategy,
  Component,
  computed,
  effect,
  inject,
  input,
  linkedSignal,
  untracked,
} from '@angular/core';
import { Router } from '@angular/router';
import type { BankAutoMatchView, BankMatchStatus, BankStatementView } from '@api/generated';
import { SessionStore } from '@core/session';
import { relatedData, RowCommands } from '@core/state';
import { MepDate, MepLinePager, MepMoney, MepPageHeader, MepTab, MepTabs, MepTag } from '@ui';
import { CashAccounts } from '../common/cash-accounts';
import { isMatchStatus } from '../common/names';
import { BankStatements, handled, STATEMENT_TOPIC, StatementLineStore } from './bank-statement.store';
import { MatchPanel } from './match-panel';
import { signedAmount } from './transaction';

const EMPTY_TEXT: Readonly<Record<BankMatchStatus, string>> = {
  UNMATCHED: 'Mọi giao dịch đã được khớp hoặc bỏ qua.',
  MATCHED: 'Chưa có giao dịch nào được khớp.',
  IGNORED: 'Chưa có giao dịch nào được bỏ qua.',
};

/** Đối chiếu một sao kê: bên trái là giao dịch, bên phải là phiếu khớp được với giao dịch đang chọn. */
@Component({
  selector: 'mep-statement-page',
  imports: [MatchPanel, MepDate, MepLinePager, MepMoney, MepPageHeader, MepTabs, MepTag],
  providers: [StatementLineStore, CashAccounts, RowCommands],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @let statement = loaded.data();
    <mep-page-header
      backLink="/finance/bank-statements"
      backLabel="Sao kê ngân hàng"
      [title]="statement === null ? 'Sao kê' : 'Sao kê ' + statement.statementNo"
    >
      @if (statement !== null) {
        <mep-tag
          status
          [label]="statement.reconciled ? 'Đối chiếu xong' : 'Đã xử lý ' + handled(statement)"
          [tone]="statement.reconciled ? 'good' : 'waiting'"
        />
      }
      <ng-container actions>
        @if (canUpdate() && statement !== null && statement.unmatchedCount > 0) {
          <button type="button" class="mep-button" [disabled]="commands.busy()" (click)="autoMatch()">Tự khớp</button>
        }
      </ng-container>
    </mep-page-header>
    @if (statement !== null) {
      @if (loaded.failed()) {
        <p class="mep-note" role="alert">
          Chưa tải lại được, số liệu dưới đây có thể đã cũ.
          <button type="button" class="mep-link-button" (click)="loaded.reload()">Thử lại</button>
        </p>
      }
      <dl class="mep-facts">
        <div>
          <dt>Tài khoản</dt>
          <dd>{{ accounts.nameOf(statement.cashAccountId) }}</dd>
        </div>
        <div>
          <dt>Kỳ</dt>
          <dd><mep-date [value]="statement.periodFrom" /> – <mep-date [value]="statement.periodTo" /></dd>
        </div>
        <div>
          <dt>Số dư đầu kỳ</dt>
          <dd><mep-money [value]="statement.openingBalance" /></dd>
        </div>
        <div>
          <dt>Số dư cuối kỳ</dt>
          <dd><mep-money [value]="statement.closingBalance" /></dd>
        </div>
      </dl>
      @if (outcome(); as text) {
        <p class="mep-note" role="status" data-testid="auto-outcome">{{ text }}</p>
      }
      <mep-tabs label="Giao dịch" [tabs]="tabs()" [active]="shownStatus()" (activeChange)="show($event)" />
      <section
        role="tabpanel"
        class="mep-reconcile"
        [id]="'panel-' + shownStatus()"
        [attr.aria-labelledby]="'tab-' + shownStatus()"
        [attr.aria-busy]="lines.loading()"
      >
        <div>
          @if (lines.error(); as error) {
            <p class="mep-note" role="alert">
              Chưa tải được giao dịch. {{ error.detail }}
              <button type="button" class="mep-link-button" (click)="lines.reload()">Thử lại</button>
            </p>
          }
          <ul class="mep-tx-list" aria-label="Các giao dịch">
            @for (line of lines.items(); track line.id) {
              <li>
                <button
                  type="button"
                  [class.mep-tx-chosen]="line.id === chosen()?.id"
                  [attr.aria-current]="line.id === chosen()?.id ? 'true' : null"
                  (click)="choose(line.id)"
                >
                  <mep-date [value]="line.txDate" />
                  <strong>{{ signed(line) }}</strong>
                  <span>{{ line.description }}</span>
                </button>
              </li>
            } @empty {
              @if (!lines.loading() && lines.error() === null) {
                <li class="mep-form-hint">{{ emptyText() }}</li>
              }
            }
          </ul>
          <mep-line-pager
            [page]="lines.page()"
            [size]="lines.size()"
            [total]="lines.totalItems()"
            (pageChange)="lines.setPage($event, lines.size())"
          />
        </div>
        @if (chosen(); as line) {
          <mep-match-panel [line]="line" [statement]="statement" [reason]="reason()" (done)="next()" />
        }
      </section>
    } @else if (loaded.failed()) {
      <p>
        Không mở được sao kê này.
        <button type="button" class="mep-link-button" (click)="loaded.reload()">Thử lại</button>
      </p>
    } @else {
      <p role="status">Đang tải…</p>
    }
  `,
  styles: `
    mep-tabs {
      display: block;
      margin-top: 1rem;
    }
    .mep-reconcile {
      display: grid;
      grid-template-columns: minmax(0, 1fr) minmax(0, 1fr);
      align-items: start;
      gap: 1.5rem;
    }
    @media (max-width: 60rem) {
      .mep-reconcile {
        grid-template-columns: minmax(0, 1fr);
      }
    }
    mep-match-panel {
      position: sticky;
      top: 1rem;
    }
    .mep-tx-list {
      margin: 0;
      padding: 0;
      list-style: none;
    }
    .mep-tx-list button {
      display: grid;
      grid-template-columns: 6rem minmax(8rem, auto) minmax(0, 1fr);
      gap: 0.75rem;
      width: 100%;
      padding: 0.5rem;
      border: 0;
      border-bottom: 1px solid var(--p-content-border-color, #e2e8f0);
      border-left: 3px solid transparent;
      background: none;
      color: inherit;
      font: inherit;
      text-align: left;
      cursor: pointer;
    }
    .mep-tx-list strong {
      text-align: right;
      font-variant-numeric: tabular-nums;
    }
    .mep-tx-list span {
      overflow-wrap: anywhere;
    }
    .mep-tx-list button:hover {
      background: var(--p-content-hover-background, #f1f5f9);
    }
    .mep-tx-list .mep-tx-chosen {
      border-left-color: var(--p-primary-color, #1d4ed8);
      background: var(--p-content-hover-background, #f1f5f9);
    }
  `,
})
export class StatementPage {
  /** Từ đường dẫn `:id`. */
  readonly id = input.required<string>();
  /** Từ `?status=` và `?line=`: lập phiếu thu xong bấm Lùi thì về đúng giao dịch đang xem. */
  readonly status = input<string>();
  readonly line = input<string>();

  protected readonly lines = inject(StatementLineStore);
  protected readonly accounts = inject(CashAccounts);
  protected readonly commands = inject(RowCommands);
  private readonly api = inject(BankStatements);
  private readonly router = inject(Router);
  private readonly session = inject(SessionStore);

  private readonly opened = computed(() => ({ id: this.id() }));
  protected readonly loaded = relatedData<{ id: string }, BankStatementView | null>(
    this.opened,
    [STATEMENT_TOPIC],
    null,
    ({ id }) => this.api.get(id),
  );
  protected readonly canUpdate = computed(() => this.session.can('finance.bank-statement:update'));
  protected readonly shownStatus = computed<BankMatchStatus>(() => {
    const status = this.status();
    return isMatchStatus(status) ? status : 'UNMATCHED';
  });
  protected readonly emptyText = computed(() => EMPTY_TEXT[this.shownStatus()]);
  protected readonly tabs = computed<MepTab[]>(() => {
    const { unmatchedCount = 0, matchedCount = 0, ignoredCount = 0 } = this.loaded.data() ?? {};
    return [
      { key: 'UNMATCHED', label: `Chưa xử lý (${String(unmatchedCount)})` },
      { key: 'MATCHED', label: `Đã khớp (${String(matchedCount)})` },
      { key: 'IGNORED', label: `Đã bỏ qua (${String(ignoredCount)})` },
    ];
  });
  protected readonly chosen = computed(() => {
    const items = this.lines.items();
    return items.find(({ id }) => id === this.line()) ?? items[0] ?? null;
  });
  /** Kết quả lần tự khớp vừa rồi trên trang này. */
  private readonly matching = linkedSignal<string, BankAutoMatchView | null>({
    source: this.id,
    computation: () => null,
  });
  protected readonly outcome = computed(() => {
    const result = this.matching();
    if (result === null) {
      return null;
    }
    const left = result.remaining.length;
    return `Tự khớp được ${String(result.matched)} giao dịch. ${
      left === 0
        ? 'Không còn giao dịch nào chưa xử lý.'
        : `Còn ${String(left)} giao dịch cần xem tay; chọn từng giao dịch để biết lý do.`
    }`;
  });
  protected readonly reason = computed(() => {
    const id = this.chosen()?.id;
    return this.matching()?.remaining.find(({ lineId }) => lineId === id)?.reason ?? null;
  });
  protected readonly handled = handled;
  protected readonly signed = signedAmount;

  constructor() {
    effect(() => {
      const filter = { statementId: this.id(), status: this.shownStatus() };
      untracked(() => this.lines.load({ filter, page: 0 }));
    });
  }

  protected show(status: string): void {
    this.navigate({ status, line: null });
  }

  protected choose(line: string): void {
    this.navigate({ line });
  }

  /** Giao dịch vừa xử lý rời danh sách: sang giao dịch đứng sau nó, để làm lần lượt từ trên xuống. */
  protected next(): void {
    const items = this.lines.items();
    const at = items.findIndex(({ id }) => id === this.chosen()?.id);
    this.navigate({ line: (items[at + 1] ?? items[at - 1])?.id ?? null });
    this.refresh();
    if (items.length === 1 && this.lines.page() > 0) {
      this.lines.setPage(this.lines.page() - 1, this.lines.size());
    }
  }

  protected autoMatch(): void {
    const id = this.id();
    this.commands.add(
      (key) => this.api.autoMatch(id, key),
      (result) => {
        this.matching.set(result);
        this.refresh();
      },
    );
  }

  /** Không chờ change feed: người dùng vừa bấm xong phải thấy ngay. */
  private refresh(): void {
    this.lines.reload();
    this.loaded.reload();
  }

  private navigate(queryParams: { status?: string; line: string | null }): void {
    void this.router.navigate([], { queryParams, queryParamsHandling: 'merge', replaceUrl: true });
  }
}
