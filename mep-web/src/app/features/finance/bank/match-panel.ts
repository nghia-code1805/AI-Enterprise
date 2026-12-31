import { ChangeDetectionStrategy, Component, computed, inject, input, output } from '@angular/core';
import { RouterLink } from '@angular/router';
import type {
  AutoMatchReason,
  BankMatchDocType,
  BankMatchSuggestionView,
  BankStatementLineView,
  BankStatementView,
} from '@api/generated';
import { SessionStore } from '@core/session';
import { relatedData, RowCommands } from '@core/state';
import { formatViDate } from '@shared/format';
import { askThen } from '@shared/notify/ask-then';
import { Notifier } from '@shared/notify/notifier';
import { MepDate, MepMoney, MepRef } from '@ui';
import { of } from 'rxjs';
import { CashAccounts } from '../common/cash-accounts';
import { AUTO_MATCH_REASON, MATCH_DOC } from '../common/names';
import { BankStatements } from './bank-statement.store';
import { signedAmount } from './transaction';

const RECEIPT_ENTRY = ['finance.receipt:create', 'finance.bank-receipt:create'];

/** Phần bên phải của trang đối chiếu: giao dịch đang chọn, các phiếu khớp được, và việc làm được với giao dịch đó. */
@Component({
  selector: 'mep-match-panel',
  imports: [MepDate, MepMoney, MepRef, RouterLink],
  providers: [RowCommands],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @let shown = line();
    <h2>{{ amount() }}</h2>
    <dl class="mep-facts">
      <div>
        <dt>Ngày giao dịch</dt>
        <dd><mep-date [value]="shown.txDate" /></dd>
      </div>
      <div>
        <dt>Số tham chiếu</dt>
        <dd>{{ shown.bankRef ?? '—' }}</dd>
      </div>
      <div>
        <dt>Nội dung</dt>
        <dd>{{ shown.description }}</dd>
      </div>
      @if (matched(); as found) {
        <div>
          <dt>Khớp với</dt>
          <dd>
            @if (found.link !== null) {
              <a [routerLink]="found.link">{{ found.text }}</a>
            } @else {
              {{ found.text }}
            }
          </dd>
        </div>
      }
      @if (shown.ignoreReason !== null) {
        <div>
          <dt>Lý do bỏ qua</dt>
          <dd>{{ shown.ignoreReason }}</dd>
        </div>
      }
      @if (shown.matchedBy !== null && shown.matchedAt !== null) {
        <div>
          <dt>{{ shown.matchMethod === 'AUTO' ? 'Tự khớp, người bấm' : 'Người làm' }}</dt>
          <dd>
            <mep-ref kind="USER" [id]="shown.matchedBy" />, <mep-date [value]="shown.matchedAt" mode="datetime" />
          </dd>
        </div>
      }
    </dl>
    @if (shown.matchStatus === 'UNMATCHED') {
      @if (reasonText(); as text) {
        <p class="mep-form-hint" data-testid="auto-reason">Chưa tự khớp được: {{ text }}</p>
      }
      <h3>Phiếu có thể khớp</h3>
      @if (!readable()) {
        <p class="mep-form-hint">Bạn không có quyền xem phiếu ứng với giao dịch này.</p>
      } @else if (suggestions.failed()) {
        <p class="mep-note" role="alert">
          Chưa tìm được phiếu.
          <button type="button" class="mep-link-button" (click)="suggestions.reload()">Thử lại</button>
        </p>
      } @else if (suggestions.data() === null) {
        <p role="status">Đang tìm…</p>
      } @else {
        <ul class="mep-match-list">
          @for (document of suggestions.data(); track document.docId) {
            <li>
              <div>
                <a [routerLink]="linkOf(document.docType, document.docId)">{{
                  nameOf(document.docType, document.docNo)
                }}</a>
                <span class="mep-form-hint">
                  <mep-date [value]="document.docDate" />, <mep-money [value]="document.amount" />
                </span>
                <span>{{ document.description }}</span>
                @if (document.reversed) {
                  <span class="mep-form-hint">Phiếu này đã có phiếu đảo.</span>
                }
              </div>
              @if (canUpdate()) {
                <button type="button" class="mep-button" [disabled]="commands.busy()" (click)="match(document)">
                  Khớp
                </button>
              }
            </li>
          } @empty {
            <li>Không có phiếu nào đã duyệt, cùng số tiền và chưa khớp.</li>
          }
        </ul>
      }
      @if (canUpdate()) {
        <div class="mep-form-actions">
          @if (receiptStart(); as query) {
            <a class="mep-button mep-button-secondary" routerLink="/finance/receipts/new" [queryParams]="query">
              Lập phiếu thu
            </a>
          }
          @if (voucherStart(); as query) {
            <a
              class="mep-button mep-button-secondary"
              routerLink="/accounting/journal-vouchers/new"
              [queryParams]="query"
            >
              Lập phiếu kế toán
            </a>
          }
          <button type="button" class="mep-button mep-button-secondary" [disabled]="commands.busy()" (click)="ignore()">
            Bỏ qua
          </button>
        </div>
        <p class="mep-form-hint">
          @if (receiptStart() !== null) {
            Phiếu thu được duyệt xong thì quay lại đây để khớp.
          }
          Phí, lãi ngân hàng không có phiếu thu, phiếu chi: ghi sổ bằng phiếu kế toán rồi bỏ qua giao dịch này.
        </p>
      }
    } @else if (canUpdate()) {
      <div class="mep-form-actions">
        <button type="button" class="mep-button mep-button-secondary" [disabled]="commands.busy()" (click)="reset()">
          {{ shown.matchStatus === 'MATCHED' ? 'Bỏ khớp' : 'Đưa về chưa xử lý' }}
        </button>
      </div>
    }
  `,
  styles: `
    h2 {
      margin-top: 0;
      font-variant-numeric: tabular-nums;
    }
    .mep-match-list {
      margin: 0;
      padding: 0;
      list-style: none;
    }
    .mep-match-list li {
      display: flex;
      align-items: flex-start;
      justify-content: space-between;
      gap: 1rem;
      padding: 0.5rem 0;
      border-bottom: 1px solid var(--p-content-border-color, #e2e8f0);
    }
    .mep-match-list li > div {
      display: grid;
      gap: 0.125rem;
      min-width: 0;
      overflow-wrap: anywhere;
    }
  `,
})
export class MatchPanel {
  readonly line = input.required<BankStatementLineView>();
  readonly statement = input.required<BankStatementView>();
  /** Vì sao lần tự khớp vừa rồi bỏ lại giao dịch này. */
  readonly reason = input<AutoMatchReason | null>(null);
  /** Giao dịch vừa được khớp, bỏ qua hay đưa về chưa xử lý. */
  readonly done = output();

  protected readonly commands = inject(RowCommands);
  private readonly api = inject(BankStatements);
  private readonly session = inject(SessionStore);
  private readonly accounts = inject(CashAccounts);
  private readonly notifier = inject(Notifier);

  protected readonly amount = computed(() => `${signedAmount(this.line())} đồng`);
  protected readonly canUpdate = computed(() => this.session.can('finance.bank-statement:update'));
  protected readonly reasonText = computed(() => {
    const reason = this.reason();
    return reason === null ? null : AUTO_MATCH_REASON[reason];
  });
  /** Phiếu thu cho tiền vào, phiếu chi cho tiền ra; phiếu đảo thì ngược lại, nên có một trong hai quyền là tìm được. */
  protected readonly readable = computed(
    () => this.session.can('finance.receipt:read') || this.session.can('finance.payment:read'),
  );
  protected readonly suggestions = relatedData<BankStatementLineView, BankMatchSuggestionView[] | null>(
    this.line,
    ['fin.receipt', 'fin.payment', 'fin.transfer_order'],
    null,
    (line) => (line.matchStatus === 'UNMATCHED' && this.readable() ? this.api.suggestions(line) : of([])),
  );
  protected readonly matched = computed(() => {
    const { matchedDocType: type, matchedDocId: id, matchedDocNo: docNo } = this.line();
    return type === null || id === null
      ? null
      : { text: nameOf(type, docNo), link: this.session.can(MATCH_DOC[type].permission) ? linkOf(type, id) : null };
  });
  /** Điều đã biết của phiếu thu sắp lập; `null` khi đây là tiền ra hoặc người xem không lập được phiếu thu. */
  protected readonly receiptStart = computed(() => {
    const { direction, txDate, amount, bankRef, description } = this.line();
    return direction === 'IN' && RECEIPT_ENTRY.some((code) => this.session.can(code))
      ? { cashAccountId: this.statement().cashAccountId, docDate: txDate, amount, bankRef, description }
      : null;
  });
  /** Phí, lãi ngân hàng: phiếu kế toán có sẵn dòng của tài khoản ngân hàng, người lập chỉ chọn tài khoản đối ứng. */
  protected readonly voucherStart = computed(() => {
    const { direction, txDate, amount, description } = this.line();
    const account = this.accounts.find(this.statement().cashAccountId);
    return account !== null && this.session.can('accounting.journal:create')
      ? {
          orgUnitId: account.orgUnitId,
          docDate: txDate,
          description,
          accountCode: account.ledgerAccountCode,
          amount,
          direction,
        }
      : null;
  });
  protected readonly nameOf = nameOf;
  protected readonly linkOf = linkOf;

  protected match(document: BankMatchSuggestionView): void {
    const line = this.line();
    this.commands.add((key) => this.api.match(line, document.docId, key), this.finish('Đã khớp'));
  }

  protected ignore(): void {
    this.ask(
      {
        title: 'Bỏ qua giao dịch này?',
        message: `${signedAmount(this.line())} đồng ngày ${formatViDate(this.line().txDate)}. Bỏ qua không ghi sổ gì: nếu là phí hay lãi, hãy lập phiếu kế toán riêng.`,
        acceptLabel: 'Bỏ qua',
        comment: { label: 'Lý do', required: true, minLength: 10 },
      },
      (line, reason, key) => this.api.ignore(line, reason, key),
      'Đã bỏ qua giao dịch',
    );
  }

  protected reset(): void {
    this.ask(
      {
        title: this.line().matchStatus === 'MATCHED' ? 'Bỏ khớp giao dịch này?' : 'Đưa giao dịch về chưa xử lý?',
        message: 'Phiếu và sổ sách giữ nguyên; giao dịch trở lại danh sách chưa khớp.',
        acceptLabel: this.line().matchStatus === 'MATCHED' ? 'Bỏ khớp' : 'Đưa về chưa xử lý',
      },
      (line, _reason, key) => this.api.reset(line, key),
      'Giao dịch đã về danh sách chưa khớp',
    );
  }

  private ask(
    question: Parameters<Notifier['ask']>[0],
    send: (line: BankStatementLineView, reason: string, key: string) => ReturnType<BankStatements['reset']>,
    title: string,
  ): void {
    const line = this.line();
    askThen(
      this.notifier,
      question,
      computed(() => `${this.line().id} ${this.line().matchStatus}`),
      () => !this.commands.busy(),
      ({ comment }) => this.commands.add((key) => send(line, comment ?? '', key), this.finish(title)),
    );
  }

  private finish(title: string): () => void {
    return () => {
      this.notifier.info({ title });
      this.done.emit();
    };
  }
}

const nameOf = (type: BankMatchDocType, docNo: string | null): string =>
  `${MATCH_DOC[type].label} ${docNo ?? '(chưa có số)'}`;
const linkOf = (type: BankMatchDocType, id: string): string => `${MATCH_DOC[type].path}/${id}`;
