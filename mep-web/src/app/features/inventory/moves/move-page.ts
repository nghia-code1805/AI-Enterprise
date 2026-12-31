import {
  ChangeDetectionStrategy,
  Component,
  computed,
  effect,
  inject,
  input,
  signal,
  untracked,
  viewChild,
} from '@angular/core';
import { toObservable, toSignal } from '@angular/core/rxjs-interop';
import { Router, RouterLink } from '@angular/router';
import { ApiClient } from '@api/api-client';
import type { StockMoveDetailView, StockMoveSourceDraftView } from '@api/generated';
import { DocumentDesk } from '@core/approvals';
import { noLine, printout, shownLines } from '@core/documents';
import { ErrorPresenter } from '@core/errors';
import { TracksUnsavedChanges, UnsavedChanges } from '@core/forms';
import { SessionStore } from '@core/session';
import { toStoreError } from '@core/state';
import { sum } from '@shared/decimal/decimal';
import { formatQuantity } from '@shared/format';
import { LabelKind, LabelStore } from '@shared/labels';
import { askThen } from '@shared/notify/ask-then';
import { Notifier } from '@shared/notify/notifier';
import {
  MepApprovalHistory,
  MepApprovalNote,
  MepDate,
  MepDocumentEntries,
  MepDocumentLink,
  MepDocumentStatus,
  MepDownloadButton,
  MepLifecycleActions,
  MepLifecycleCan,
  MepLineColumn,
  MepLineGrid,
  MepPageHeader,
  MepRef,
} from '@ui';
import { catchError, map, of, startWith, switchMap } from 'rxjs';
import { MoveForm, MoveFormValue } from './move-form';
import { isDeferred, isEditableType, KINDS, lotIssueText, MOVE_TYPES, PARTNERS, sourcePermission } from './move-types';
import { MoveStore } from './move.store';

type Line = StockMoveDetailView['lines'][number];

/** Chỉ hiện cột có số liệu: phần lớn phiếu không có lô, hạn dùng hay số không đạt. */
function columnsOf({ direction, lines }: StockMoveDetailView, values: boolean): MepLineColumn[] {
  const has = (field: keyof Line): boolean => lines.some((line) => line[field] !== null);
  const column = (field: keyof Line, header: string, kind: 'text' | 'date'): MepLineColumn[] =>
    has(field) ? [kind === 'date' ? { field, header, kind } : { field, header, kind, maxLength: 500 }] : [];
  const quantity = (field: keyof Line, header: string): MepLineColumn[] =>
    has(field) ? [{ field, header, kind: 'decimal', decimal: 'quantity' }] : [];
  const location = (field: keyof Line, header: string): MepLineColumn[] =>
    has(field) ? [{ field, header, kind: 'ref', refKind: 'LOCATION', show: 'code' }] : [];
  return [
    { field: 'itemId', header: 'Mặt hàng', kind: 'ref', refKind: 'ITEM' },
    { field: 'uomId', header: 'ĐVT', kind: 'ref', refKind: 'UOM', show: 'name' },
    ...column('lotNo', 'Số lô, serial', 'text'),
    ...column('manufacturedOn', 'Ngày sản xuất', 'date'),
    ...column('expiryDate', 'Hạn dùng', 'date'),
    ...location('locationId', direction === 'RECEIPT' ? 'Cất vào ô' : 'Lấy ở ô'),
    ...location('toLocationId', 'Cất vào ô'),
    ...quantity('quantity', has('rejectedQuantity') ? 'Số đạt' : 'Số lượng'),
    ...quantity('rejectedQuantity', 'Không đạt'),
    ...column('inspectionNote', 'Ghi chú kiểm', 'text'),
    ...(has('overhead')
      ? ([
          { field: 'expenseAccount', header: 'Ghi vào tài khoản', kind: 'text', maxLength: 20 },
          { field: 'expenseOrgUnitId', header: 'Bộ phận dùng', kind: 'ref', refKind: 'ORG_UNIT' },
        ] satisfies MepLineColumn[])
      : []),
    ...(lines.some(({ overhead }) => isDeferred(overhead?.expenseAccount))
      ? ([
          { field: 'schedule', header: 'Phân bổ', kind: 'display', text: ({ schedule }) => String(schedule) },
        ] satisfies MepLineColumn[])
      : []),
    ...(values
      ? ([
          { field: 'unitCost', header: 'Đơn giá', kind: 'decimal', decimal: 'unitPrice' },
          { field: 'amount', header: 'Giá trị', kind: 'decimal', decimal: 'money' },
        ] satisfies MepLineColumn[])
      : []),
  ];
}

/** Lịch phân bổ của một dòng xuất qua 242: "12 tháng từ 01/2027 vào 6273". */
function scheduleText({ overhead }: Line): string {
  const start = overhead?.allocationStart ?? null;
  return overhead === null || start === null
    ? '—'
    : `${String(overhead.allocationMonths)} tháng từ ${start.slice(5, 7)}/${start.slice(0, 4)} vào ${overhead.allocationExpenseAccount ?? ''}`;
}

/** Trang của một phiếu kho: xem, sửa bản nháp, gửi thủ kho, xác nhận, trả về, lập phiếu đảo. */
@Component({
  selector: 'mep-move-page',
  imports: [
    MepApprovalHistory,
    MepApprovalNote,
    MepDate,
    MepDocumentEntries,
    MepDocumentLink,
    MepDocumentStatus,
    MepDownloadButton,
    MepLifecycleActions,
    MepLineGrid,
    MepPageHeader,
    MepRef,
    MoveForm,
    RouterLink,
  ],
  providers: [MoveStore, DocumentDesk, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (store.doc(); as move) {
      <mep-page-header backLink="/inventory/moves" backLabel="Phiếu kho" [title]="title()">
        <mep-document-status status [status]="move.status" />
        <ng-container actions>
          @if (!editing()) {
            <mep-lifecycle-actions
              [status]="move.status"
              [can]="can()"
              [busy]="!desk.ready() || preparing()"
              [labels]="{ approve: 'Xác nhận' }"
              (edit)="startEditing()"
              (submitForApproval)="desk.submit()"
              (approve)="desk.approve()"
              (approveByException)="desk.approveByException()"
              (returnToDraft)="desk.returnToDraft()"
              (delete)="desk.remove()"
            />
            @if (canReverse()) {
              <button
                type="button"
                class="mep-button mep-button-secondary"
                [disabled]="!desk.ready()"
                (click)="reverse()"
              >
                Lập phiếu đảo
              </button>
            }
            @if (hasLabels()) {
              <a
                class="mep-button mep-button-secondary"
                routerLink="/inventory/labels"
                [queryParams]="{ stockMoveId: move.id }"
              >
                In tem lô
              </a>
            }
            <mep-download-button
              label="Tải bản in"
              fallbackName="phieu-kho.pdf"
              [load]="print"
              (failed)="presenter.present($event)"
            />
            @if (move.moveType === 'SALES' && move.reversalOfId === null) {
              <mep-download-button
                label="Biên bản giao hàng"
                fallbackName="bien-ban-giao-hang.pdf"
                [load]="printDelivery"
                (failed)="presenter.present($event)"
              />
            }
          }
        </ng-container>
        <mep-approval-note [approval]="desk.approval()" />
      </mep-page-header>
      @if (desk.failed()) {
        <p class="mep-note" role="alert">
          Chưa tải được trạng thái duyệt và lịch sử của phiếu.
          <button type="button" class="mep-link-button" (click)="desk.reload()">Thử lại</button>
        </p>
      }
      @if (waitsForInspection()) {
        <p class="mep-note" role="alert" data-testid="move-inspection">
          Chờ bộ phận chất lượng kiểm. Mặt hàng có tiêu chuẩn kiểm tra chỉ nhập kho được khi đã có kết luận khớp số đạt
          và số không đạt của phiếu.
        </p>
      }
      @if (hasDeferred() && !editing()) {
        <p class="mep-note" data-testid="move-deferred">
          @if (move.status === 'POSTED') {
            Phiếu đã sinh thẻ chi phí chờ phân bổ nên không lập phiếu đảo được. Sai thì báo kế toán điều chỉnh.
          } @else {
            Xác nhận xong, mỗi dòng ghi vào 242 thành một thẻ chi phí chờ phân bổ và phiếu không đảo được nữa.
          }
        </p>
      }
      @if (lotNotes().length > 0) {
        <div class="mep-note" data-testid="move-lots">
          Phiếu lấy khác lô nên lấy trước:
          <ul>
            @for (note of lotNotes(); track note) {
              <li>{{ note }}</li>
            }
          </ul>
        </div>
      }
      <dl class="mep-facts">
        <div>
          <dt>Loại phiếu</dt>
          <dd>{{ typeText() }}</dd>
        </div>
        @if (move.sourceDocType !== null && move.sourceDocId !== null) {
          <div>
            <dt>Theo chứng từ</dt>
            <dd>
              <mep-document-link
                [type]="move.sourceDocType"
                [id]="move.sourceDocId"
                [canOpen]="canOpen(move.sourceDocType)"
              />
            </dd>
          </div>
        }
        @if (move.partnerType; as partner) {
          <div>
            <dt>{{ partners[partner] }}</dt>
            <dd><mep-ref [kind]="partner" [id]="move.partnerId" /></dd>
          </div>
        }
        @if (!editing() || move.sourceDocId !== null) {
          <div>
            <dt>{{ kind().warehouse }}</dt>
            <dd><mep-ref kind="WAREHOUSE" [id]="move.warehouseId" /></dd>
          </div>
          @if (move.toWarehouseId !== null) {
            <div>
              <dt>Kho đến</dt>
              <dd><mep-ref kind="WAREHOUSE" [id]="move.toWarehouseId" /></dd>
            </div>
          }
        }
        @if (move.reversalOfId !== null) {
          <div>
            <dt>Đảo của phiếu</dt>
            <dd><mep-document-link [type]="move.documentType" [id]="move.reversalOfId" /></dd>
          </div>
        }
        @if (move.reversedById !== null) {
          <div>
            <dt>Phiếu đảo</dt>
            <dd><mep-document-link [type]="move.documentType" [id]="move.reversedById" /></dd>
          </div>
        }
        @if (!editing()) {
          <div>
            <dt>Ngày phiếu</dt>
            <dd><mep-date [value]="move.docDate" /></dd>
          </div>
          <div>
            <dt>Ghi chú</dt>
            <dd>{{ move.note ?? '—' }}</dd>
          </div>
        }
      </dl>
      @if (editing()) {
        <mep-move-form
          [draft]="draft()"
          [manualType]="move.moveType === 'OVERHEAD' ? 'OVERHEAD' : 'TRANSFER'"
          [move]="move"
          [busy]="store.saving()"
          [error]="store.error()"
          (submitted)="save($event)"
          (cancelled)="stopEditing()"
        />
      } @else {
        <h2>Hàng của phiếu</h2>
        <mep-line-grid
          label="Hàng của phiếu"
          [lines]="lines()"
          [columns]="columns()"
          [createLine]="noLine"
          [readonly]="true"
        />
        <mep-document-entries [entries]="desk.entries()" (retry)="desk.reloadEntries()" />
        <h2>Lịch sử</h2>
        <mep-approval-history [entries]="desk.history()" />
      }
    } @else if (store.error(); as error) {
      <mep-page-header title="Phiếu kho" backLink="/inventory/moves" backLabel="Phiếu kho" />
      <p role="alert">
        Không mở được phiếu kho. {{ error.detail }}
        <button type="button" class="mep-link-button" (click)="store.reload()">Thử lại</button>
      </p>
    } @else {
      <p role="status">Đang tải…</p>
    }
  `,
  styles: `
    ul {
      margin: 0.25rem 0 0;
    }
  `,
})
export class MovePage implements TracksUnsavedChanges {
  /** Từ đường dẫn `:id`. */
  readonly id = input.required<string>();

  readonly unsaved = inject(UnsavedChanges);
  protected readonly store = inject(MoveStore);
  protected readonly desk = inject<DocumentDesk<StockMoveDetailView, 'reverse'>>(DocumentDesk);
  private readonly session = inject(SessionStore);
  private readonly labels = inject(LabelStore);
  private readonly client = inject(ApiClient);
  protected readonly presenter = inject(ErrorPresenter);
  protected readonly print = () => printout(this.client, 'stock-move', this.id(), 'VOUCHER');
  protected readonly printDelivery = () => printout(this.client, 'stock-move', this.id(), 'DELIVERY_NOTE');
  private readonly notifier = inject(Notifier);
  private readonly router = inject(Router);
  private readonly form = viewChild(MoveForm);

  protected readonly partners = PARTNERS;
  protected readonly editing = signal(false);
  /** Đang hỏi phần còn lại của chứng từ nguồn trước khi mở form. */
  protected readonly preparing = signal(false);
  protected readonly draft = signal<StockMoveSourceDraftView | null>(null);

  protected readonly kind = computed(() => KINDS[this.store.doc()?.direction ?? 'RECEIPT']);
  protected readonly title = computed(() => {
    const number = this.store.doc()?.docNo ?? null;
    return `${this.kind().title} ${number ?? 'chưa có số'}`;
  });
  protected readonly typeText = computed(() => {
    const move = this.store.doc();
    return move === null ? '' : `${MOVE_TYPES[move.moveType]}${move.reversalOfId === null ? '' : ' (phiếu đảo)'}`;
  });

  protected readonly can = computed<MepLifecycleCan>(() => {
    const move = this.store.doc();
    const create = this.session.can('inventory.stock-move:create');
    const approval = this.desk.approval();
    return {
      edit:
        move !== null &&
        move.reversalOfId === null &&
        isEditableType(move.moveType) &&
        this.session.can('inventory.stock-move:update'),
      submit: create,
      delete: create,
      approve: approval?.canApprove === true,
      approveByException: approval?.canApprove === false && approval.exceptionAllowed,
      returnToDraft: approval?.canReturn === true,
    };
  });
  protected readonly canReverse = computed(() => {
    const move = this.store.doc();
    return (
      move?.status === 'POSTED' &&
      move.reversalOfId === null &&
      move.reversedById === null &&
      !this.hasDeferred() &&
      this.session.can('inventory.stock-move:create')
    );
  });
  /** Có dòng qua 242: xác nhận xong là sinh thẻ chi phí chờ phân bổ, lõi không cho đảo. */
  protected readonly hasDeferred = computed(
    () => this.store.doc()?.lines.some(({ overhead }) => isDeferred(overhead?.expenseAccount)) === true,
  );
  /** Tem lô in được ngay khi phiếu còn chờ thủ kho, để dán lúc nhận hàng. */
  protected readonly hasLabels = computed(() => {
    const move = this.store.doc();
    return (
      move?.direction === 'RECEIPT' &&
      move.lines.some(({ lotId }) => lotId !== null) &&
      this.session.can('inventory.stock-balance:read')
    );
  });
  /** Lần thao tác gần nhất bị chặn vì chưa có kết luận kiểm tra. */
  protected readonly waitsForInspection = computed(() => this.store.error()?.code === 'MEP-QMS-INSPECTION-REQUIRED');

  protected readonly columns = computed(() => {
    const move = this.store.doc();
    return move === null ? [] : columnsOf(move, this.session.can('inventory.cost:read'));
  });
  protected readonly lines = computed(() =>
    shownLines(
      (this.store.doc()?.lines ?? []).map((line) => ({
        ...line,
        expenseAccount: line.overhead?.expenseAccount ?? null,
        expenseOrgUnitId: line.overhead?.orgUnitId ?? null,
        schedule: scheduleText(line),
      })),
    ),
  );
  protected readonly noLine = noLine;

  /** Cảnh báo cho người xác nhận; tải lỗi thì thôi, lõi không chặn theo cảnh báo này. */
  protected readonly lotNotes = toSignal(
    toObservable(this.store.doc).pipe(
      switchMap((move) =>
        move === null || move.direction === 'RECEIPT' || move.reversalOfId !== null
          ? of([])
          : this.store.lotChecks(move.id).pipe(
              map((checks) =>
                checks.map(
                  ({ lineNo, lotIssue, skippedLotNo }) =>
                    `Dòng ${String(lineNo)}: ${lotIssueText(lotIssue, skippedLotNo)}.`,
                ),
              ),
              catchError(() => of([])),
              startWith([]),
            ),
      ),
    ),
    { initialValue: [] as string[] },
  );

  constructor() {
    effect(() => {
      const id = this.id();
      untracked(() => {
        this.editing.set(false);
        this.store.load(id);
      });
    });
    // Loại chứng từ của bàn duyệt theo hướng của phiếu, chỉ biết sau khi tải.
    this.desk.open({
      type: () => this.kind().documentType,
      noun: () => this.kind().noun,
      store: this.store,
      history: (id) => this.store.history(id),
      removed: () => void this.router.navigate(['/inventory/moves']),
      approveQuestion: () => ({
        title: `Xác nhận ${this.kind().noun}?`,
        message: this.effectText(),
        acceptLabel: 'Xác nhận',
      }),
      returnHint: 'Số thực tế khác trên phiếu thì ghi rõ số thực tế.',
    });
  }

  protected canOpen(type: string): boolean {
    const permission = sourcePermission(type);
    return permission !== null && this.session.can(permission);
  }

  protected startEditing(): void {
    const move = this.store.doc();
    if (move === null) {
      return;
    }
    if (move.sourceDocType === null || move.sourceDocId === null) {
      this.openForm(null);
      return;
    }
    this.preparing.set(true);
    this.store.sourceDraft(move.sourceDocType, move.sourceDocId, move.moveType).subscribe({
      next: (draft) => {
        this.preparing.set(false);
        if (this.store.doc()?.id === move.id) {
          this.openForm(draft);
        }
      },
      error: (error: unknown) => {
        this.preparing.set(false);
        this.notifier.error({ title: 'Chưa sửa được phiếu', detail: toStoreError(error).detail });
      },
    });
  }

  protected async stopEditing(): Promise<void> {
    if (await this.unsaved.confirmDiscard()) {
      this.closeForm();
    }
  }

  protected save({ docDate, note, warehouseId, toWarehouseId, lines }: MoveFormValue): void {
    this.store.save({ docDate, note, warehouseId, toWarehouseId, lines }, () => {
      this.form()?.markSaved();
      this.closeForm();
      this.notifier.info({ title: 'Đã lưu nháp' });
    });
  }

  protected reverse(): void {
    const { noun } = this.kind();
    askThen(
      this.notifier,
      {
        title: `Lập phiếu đảo cho ${noun}?`,
        message:
          'Phiếu đảo hoàn lại đúng số lượng và giá trị của phiếu này. Đó là bản nháp mới, phải gửi và được thủ kho xác nhận mới có hiệu lực.',
        acceptLabel: 'Lập phiếu đảo',
        comment: { label: 'Lý do', required: true },
      },
      this.store.doc,
      () => this.desk.ready(),
      ({ comment }) =>
        this.store.transition('reverse', { comment, exceptionReason: null }, ({ body }) => {
          this.notifier.info({ title: 'Đã lập phiếu đảo', detail: 'Xem lại rồi gửi thủ kho xác nhận.' });
          void this.router.navigate(['/inventory/moves', body.id]);
        }),
    );
  }

  private openForm(draft: StockMoveSourceDraftView | null): void {
    this.draft.set(draft);
    this.store.beginEdit();
    this.editing.set(true);
  }

  private closeForm(): void {
    this.editing.set(false);
    this.store.endEdit();
  }

  /** Câu nói rõ kho sắp đổi thế nào: "Nhập 1.000 Cái Ghế gỗ vào Kho thành phẩm". */
  private effectText(): string {
    const move = this.store.doc();
    if (move === null) {
      return '';
    }
    const name = (kind: LabelKind, id: string | null): string =>
      (id === null ? null : this.labels.label(kind, id)()?.name) ?? '…';
    const items = new Set(move.lines.map((line) => line.itemId));
    const units = new Set(move.lines.map((line) => line.uomId));
    const [item = null] = items;
    const [unit = null] = units;
    const what =
      items.size === 1 && units.size === 1
        ? `${formatQuantity(sum(move.lines.map((line) => line.quantity)))} ${name('UOM', unit)} ${name('ITEM', item)}`
        : `${String(items.size)} mặt hàng`;
    const warehouse = name('WAREHOUSE', move.warehouseId);
    // Phiếu đảo đi ngược chiều phiếu gốc.
    const receiving = (move.direction === 'RECEIPT') === (move.reversalOfId === null);
    const action =
      move.direction === 'TRANSFER'
        ? move.reversalOfId === null
          ? `Chuyển ${what} từ ${warehouse} sang ${name('WAREHOUSE', move.toWarehouseId)}`
          : `Chuyển trả ${what} từ ${name('WAREHOUSE', move.toWarehouseId)} về ${warehouse}`
        : receiving
          ? `Nhập ${what} vào ${warehouse}`
          : `Xuất ${what} khỏi ${warehouse}`;
    return `${action}. Tồn kho đổi ngay sau khi xác nhận.`;
  }
}
