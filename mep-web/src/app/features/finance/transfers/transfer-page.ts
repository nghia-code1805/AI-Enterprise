import {
  ChangeDetectionStrategy,
  Component,
  computed,
  DOCUMENT,
  effect,
  inject,
  input,
  signal,
  untracked,
} from '@angular/core';
import { RouterLink } from '@angular/router';
import type { TransferExportView, TransferOrderLineView } from '@api/generated';
import { ErrorPresenter } from '@core/errors';
import { MfaGate, SessionStore } from '@core/session';
import { RowCommands } from '@core/state';
import { saveFile } from '@shared/files';
import { formatVnd } from '@shared/format';
import { askThen } from '@shared/notify/ask-then';
import { Notifier, Question } from '@shared/notify/notifier';
import { MepDate, MepDownloadButton, MepMoney, MepPageHeader, MepProblemNote, MepRef, MepTag } from '@ui';
import { CashAccounts } from '../common/cash-accounts';
import { TRANSFER_KIND, TRANSFER_LINE_STATUS, TRANSFER_STATUS } from '../common/names';
import { TransferOrders, TransferOrderStore } from './transfer-order.store';

/** Bằng thời hạn tải tệp của lõi. */
const DOWNLOAD_MS = 15 * 60_000;
const EXPORT = 'finance.transfer-order:export';
const CANCEL = 'finance.transfer-order:cancel';
const REASON = { label: 'Lý do', required: true, minLength: 10 };

/** Một lệnh chuyển tiền: các phiếu trong lệnh, xuất tệp, và việc cần làm khi ngân hàng không trả được. */
@Component({
  selector: 'mep-transfer-page',
  imports: [MepDate, MepDownloadButton, MepMoney, MepPageHeader, MepProblemNote, MepRef, MepTag, RouterLink],
  providers: [TransferOrderStore, CashAccounts, RowCommands],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @let order = store.doc();
    <mep-page-header
      backLink="/finance/transfer-orders"
      backLabel="Lệnh chuyển tiền"
      [title]="order === null ? 'Lệnh chuyển tiền' : 'Lệnh ' + order.code"
    >
      @if (order !== null) {
        <mep-tag status [label]="statuses[order.status].label" [tone]="statuses[order.status].tone" />
      }
      <ng-container actions>
        @if (canExport()) {
          <button type="button" class="mep-button" [disabled]="busy()" (click)="exportFile()">
            {{ order?.status === 'EXPORTED' ? 'Xuất lại tệp' : 'Xuất tệp' }}
          </button>
        }
        @if (canCancel()) {
          <button type="button" class="mep-button mep-button-danger" [disabled]="busy()" (click)="cancelOrder()">
            Hủy lệnh
          </button>
        }
      </ng-container>
      <mep-problem-note [error]="store.error() ?? commands.error()" />
    </mep-page-header>
    @if (order !== null) {
      @for (reason of blocked(); track reason) {
        <p class="mep-note" data-testid="transfer-blocked">{{ reason }}</p>
      }
      @if (changed().length > 0) {
        <p class="mep-note" role="alert" data-testid="changed-accounts">
          Tài khoản nhận của phiếu {{ changed().join(', ') }} đã đổi trong danh mục sau khi duyệt. Tệp vẫn theo số trên
          phiếu đã duyệt: hãy hỏi lại bên nhận trước khi nạp tệp lên ngân hàng.
        </p>
      }
      @if (order.cancelReason !== null) {
        <p class="mep-note">Lệnh đã hủy. Lý do: {{ order.cancelReason }}</p>
      }
      <dl class="mep-facts">
        <div>
          <dt>Tài khoản chi</dt>
          <dd>{{ accounts.nameOf(order.cashAccountId) }}</dd>
        </div>
        <div>
          <dt>Ngày lập</dt>
          <dd><mep-date [value]="order.orderDate" /></dd>
        </div>
        <div>
          <dt>Trả cho</dt>
          <dd>{{ kinds[order.kind] }}</dd>
        </div>
        <div>
          <dt>Tổng tiền còn hiệu lực</dt>
          <dd><mep-money [value]="order.total" /></dd>
        </div>
      </dl>
      <h2>Phiếu chi trong lệnh</h2>
      <div class="mep-transfer-table">
        <table aria-label="Phiếu chi trong lệnh">
          <thead>
            <tr>
              <th scope="col">Phiếu chi</th>
              <th scope="col">Người nhận</th>
              <th scope="col" class="mep-transfer-number">Số tiền</th>
              <th scope="col">Ghi chú</th>
            </tr>
          </thead>
          <tbody>
            @for (line of order.lines; track line.id) {
              <tr>
                <td>
                  @if (seesPayments()) {
                    <a [routerLink]="'/finance/payments/' + line.paymentId">{{ line.paymentNo ?? 'Phiếu chi' }}</a>
                  } @else {
                    {{ line.paymentNo }}
                  }
                </td>
                <td>{{ line.payeeName }}</td>
                <td class="mep-transfer-number"><mep-money [value]="line.amount" /></td>
                <td>
                  {{ lineStatuses[line.status] }}
                  @if (line.failReason !== null) {
                    <span class="mep-form-hint">{{ line.failReason }}</span>
                  }
                  @if (canFail() && line.status === 'ACTIVE') {
                    <button type="button" class="mep-link-button" [disabled]="busy()" (click)="fail(line)">
                      Ghi là chưa trả
                    </button>
                  }
                </td>
              </tr>
            }
          </tbody>
        </table>
      </div>
      <h2>Các lần xuất tệp</h2>
      <ul class="mep-row-list" aria-label="Các lần xuất tệp">
        @for (done of order.exports; track done.id) {
          <li>
            <span>
              Lần {{ done.exportNo }}: {{ done.rowCount }} dòng, <mep-money [value]="done.total" /> đồng,
              <mep-date [value]="done.exportedAt" mode="datetime" />, <mep-ref kind="USER" [id]="done.exportedBy" />
            </span>
            @if (downloadable(done)) {
              <mep-download-button label="Tải tệp" [load]="fileOf(done.id)" (failed)="presenter.present($event)" />
            }
          </li>
        } @empty {
          <li>Chưa xuất lần nào.</li>
        }
      </ul>
      @if (order.exports.length > 0) {
        <p class="mep-form-hint">
          Tệp chỉ người xuất tải được, trong 15 phút sau khi xuất. Ngân hàng trả xong thì nạp sao kê để khớp với lệnh
          này.
        </p>
      }
    } @else if (store.error()) {
      <p>
        Không mở được lệnh này.
        <button type="button" class="mep-link-button" (click)="store.reload()">Thử lại</button>
      </p>
    } @else {
      <p role="status">Đang tải…</p>
    }
  `,
  styles: `
    .mep-transfer-table {
      overflow-x: auto;
    }
    table {
      width: 100%;
      max-width: 60rem;
      border-collapse: collapse;
    }
    th,
    td {
      padding: 0.375rem 0.75rem;
      border-bottom: 1px solid var(--p-content-border-color, #e2e8f0);
      text-align: left;
      vertical-align: top;
    }
    td span {
      display: block;
    }
    .mep-transfer-number {
      text-align: right;
    }
  `,
})
export class TransferPage {
  /** Từ đường dẫn `:id`. */
  readonly id = input.required<string>();

  protected readonly store = inject(TransferOrderStore);
  protected readonly accounts = inject(CashAccounts);
  protected readonly commands = inject(RowCommands);
  protected readonly presenter = inject(ErrorPresenter);
  private readonly api = inject(TransferOrders);
  private readonly session = inject(SessionStore);
  private readonly mfa = inject(MfaGate);
  private readonly notifier = inject(Notifier);
  private readonly document = inject(DOCUMENT);

  protected readonly statuses = TRANSFER_STATUS;
  protected readonly lineStatuses = TRANSFER_LINE_STATUS;
  protected readonly kinds = TRANSFER_KIND;
  /** Phiếu chi có tài khoản nhận đã đổi sau khi duyệt, theo lần xuất vừa rồi. */
  protected readonly changed = signal<readonly string[]>([]);

  protected readonly busy = computed(() => !this.store.idle() || this.commands.busy());
  protected readonly seesPayments = computed(() => this.session.can('finance.payment:read'));
  private readonly mayExport = computed(() => this.inForce() && this.session.can(EXPORT));
  private readonly mayCancel = computed(
    () =>
      this.inForce() &&
      this.session.can(this.store.doc()?.status === 'EXPORTED' ? CANCEL : 'finance.transfer-order:create'),
  );
  private readonly mayFail = computed(() => this.store.doc()?.status === 'EXPORTED' && this.session.can(CANCEL));
  protected readonly canExport = computed(() => this.mayExport() && this.store.doc()?.exportBlockedReason === null);
  protected readonly canCancel = computed(() => this.mayCancel() && this.store.doc()?.cancelBlockedReason === null);
  protected readonly canFail = computed(() => this.mayFail() && this.store.doc()?.failBlockedReason === null);
  /** Những việc người xem có quyền mà lúc này không làm được; các việc chung một lý do gộp thành một câu. */
  protected readonly blocked = computed(() => {
    const order = this.store.doc();
    const reasons = new Map<string, string[]>();
    const add = (action: string, reason: string | null | undefined): void => {
      if (typeof reason === 'string') {
        reasons.set(reason, [...(reasons.get(reason) ?? []), action]);
      }
    };
    add('xuất tệp', this.mayExport() ? order?.exportBlockedReason : null);
    add('hủy lệnh', this.mayCancel() ? order?.cancelBlockedReason : null);
    add('ghi phiếu ngân hàng chưa trả', this.mayFail() ? order?.failBlockedReason : null);
    return Array.from(reasons, ([reason, actions]) => `Bạn chưa ${actions.join(', ')} được: ${reason}`);
  });

  constructor() {
    effect(() => {
      const id = this.id();
      untracked(() => {
        this.changed.set([]);
        this.store.load(id);
      });
    });
  }

  protected readonly fileOf = (exportId: string) => () => this.api.file(this.id(), exportId);

  protected downloadable({ exportedBy, exportedAt }: TransferExportView): boolean {
    return (
      this.store.doc()?.status === 'EXPORTED' &&
      this.session.can(EXPORT) &&
      exportedBy === this.session.me()?.userId &&
      Date.now() < Date.parse(exportedAt) + DOWNLOAD_MS
    );
  }

  protected exportFile(): Promise<void> {
    const times = this.store.doc()?.exports.length ?? 0;
    return this.confirm(
      EXPORT,
      {
        title: times === 0 ? 'Xuất tệp chuyển tiền?' : 'Xuất lại tệp chuyển tiền?',
        message:
          times === 0
            ? 'Ngân hàng trả tiền theo đúng tệp này. Tải xong thì nạp lên trang của ngân hàng.'
            : `Lệnh này đã xuất ${String(times)} lần. Nạp hai tệp của cùng một lệnh lên ngân hàng là trả tiền hai lần.`,
        acceptLabel: 'Xuất tệp',
        danger: times > 0,
      },
      () => {
        const id = this.id();
        const etag = this.store.etag() ?? '';
        this.commands.add(
          (key) => this.api.export(id, etag, key),
          (result) => {
            this.changed.set(result.changedAccounts);
            this.store.reload();
            this.download(id, result.id);
          },
        );
      },
    );
  }

  protected cancelOrder(): Promise<void> {
    const exported = this.store.doc()?.status === 'EXPORTED';
    return this.confirm(
      exported ? CANCEL : null,
      {
        title: 'Hủy lệnh chuyển tiền?',
        message: exported
          ? 'Chỉ hủy khi chắc chắn tệp chưa được nạp, hoặc ngân hàng đã từ chối cả tệp. Các phiếu chi được nhả ra để đưa vào lệnh khác.'
          : 'Các phiếu chi được nhả ra để đưa vào lệnh khác.',
        acceptLabel: 'Hủy lệnh',
        danger: true,
        comment: exported ? REASON : { label: 'Lý do' },
      },
      (comment) =>
        this.store.transition('cancel', { comment }, () => this.notifier.info({ title: 'Đã hủy lệnh chuyển tiền' })),
    );
  }

  protected fail({ id, payeeName, amount }: TransferOrderLineView): Promise<void> {
    return this.confirm(
      CANCEL,
      {
        title: 'Ngân hàng chưa trả phiếu này?',
        message: `${payeeName}, ${formatVnd(amount)} đồng. Phiếu rời khỏi lệnh này và đưa vào lệnh khác được. Không trả nữa thì lập phiếu đảo cho phiếu chi.`,
        acceptLabel: 'Ghi chưa trả',
        danger: true,
        comment: REASON,
      },
      (comment) =>
        this.store.transition('fail', { comment, data: id }, () =>
          this.notifier.info({ title: 'Đã ghi phiếu chưa trả' }),
        ),
    );
  }

  private inForce(): boolean {
    const status = this.store.doc()?.status;
    return status === 'OPEN' || status === 'EXPORTED';
  }

  private async confirm(
    permission: string | null,
    question: Question,
    run: (comment: string | null) => void,
  ): Promise<void> {
    if (permission === null || (await this.mfa.ensure(permission))) {
      askThen(
        this.notifier,
        question,
        this.store.doc,
        () => !this.busy(),
        ({ comment }) => run(comment),
      );
    }
  }

  /** Lần xuất đã được ghi nhận: tải hỏng thì còn nút "Tải tệp" ở dòng của nó. */
  private download(id: string, exportId: string): void {
    this.api.file(id, exportId).subscribe({
      next: (file) => saveFile(this.document, file, 'lenh-chuyen-tien'),
      error: (failure: unknown) => this.presenter.present(failure),
    });
  }
}
