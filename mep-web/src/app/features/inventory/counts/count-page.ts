import {
  ChangeDetectionStrategy,
  Component,
  computed,
  effect,
  inject,
  signal,
  untracked,
  viewChild,
} from '@angular/core';
import { FormGroup, FormsModule } from '@angular/forms';
import type { StockCountLineView, StockCountUpdateRequest, StockCountView } from '@api/generated';
import { DocumentDesk, DocumentPage } from '@core/approvals';
import { noLine, shownLines } from '@core/documents';
import { UnsavedChanges } from '@core/forms';
import {
  MepDate,
  MepDocumentFrame,
  MepLifecycleCan,
  MepLineColumn,
  MepLineGrid,
  MepLinePager,
  MepMoney,
  MepRef,
  MepSelect,
} from '@ui';
import { CountForm } from './count-form';
import { changedSince, comparisonColumns, isDifferent, PAGE_SIZE, problemsBySpot, spotOf } from './count-lines';
import { CountStore } from './count.store';

type Shown = 'ALL' | 'DIFFERENT' | 'REVIEW';

const STALE = 'MEP-INV-STOCK-COUNT-STALE';

/** Trang của một biên bản kiểm kê: nhập số đếm, lấy lại số hệ thống khi tồn đã đổi, xem chênh lệch, gửi duyệt, duyệt. */
@Component({
  selector: 'mep-count-page',
  imports: [CountForm, FormsModule, MepDate, MepDocumentFrame, MepLineGrid, MepLinePager, MepMoney, MepRef, MepSelect],
  providers: [CountStore, DocumentDesk, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-document-frame
      noun="Biên bản kiểm kê"
      listLink="/inventory/counts"
      listLabel="Kiểm kê kho"
      [store]="store"
      [desk]="desk"
      [can]="can()"
      [editing]="editing()"
      [labels]="{ edit: 'Nhập số đếm' }"
      (edit)="startEditing()"
    >
      <ng-container actions>
        @if (canRecalculate()) {
          <button
            type="button"
            class="mep-button mep-button-secondary"
            [disabled]="!desk.ready()"
            (click)="recalculate()"
          >
            Lấy lại số hệ thống
          </button>
        }
      </ng-container>
      @if (store.doc(); as count) {
        @if (stale()) {
          <p class="mep-note" role="alert" data-testid="count-stale">
            Tồn kho đã đổi sau khi lập biên bản.
            @if (canRecalculate()) {
              Bấm "Lấy lại số hệ thống", rồi đếm lại các dòng được tô bên dưới.
            } @else {
              Trả biên bản về để người lập lấy lại số hệ thống và đếm lại.
            }
          </p>
        } @else if (notes().size > 0) {
          <p class="mep-note" role="alert" data-testid="count-review">
            Có {{ notes().size }} dòng cần xem lại, được tô trong bảng.
          </p>
        }
        @if (editing()) {
          <dl class="mep-facts">
            <div>
              <dt>Kho</dt>
              <dd><mep-ref kind="WAREHOUSE" [id]="count.warehouseId" /></dd>
            </div>
          </dl>
          <mep-count-form
            [count]="count"
            [notes]="notes()"
            [busy]="store.saving()"
            [error]="store.error()"
            (submitted)="saveCounted($event)"
            (cancelled)="stopEditing()"
          />
        } @else {
          @if (count.status === 'DRAFT' && uncounted() > 0) {
            <p class="mep-note" data-testid="count-uncounted">
              Còn {{ uncounted() }}/{{ count.lines.length }} chỗ chưa đếm. Đếm đủ mới gửi duyệt được.
            </p>
          }
          <dl class="mep-facts">
            <div>
              <dt>Kho</dt>
              <dd><mep-ref kind="WAREHOUSE" [id]="count.warehouseId" /></dd>
            </div>
            <div>
              <dt>Ngày kiểm kê</dt>
              <dd><mep-date [value]="count.docDate" /></dd>
            </div>
            <div>
              <dt>Kết quả</dt>
              <dd>{{ result() }}</dd>
            </div>
            @if (count.shortageTotal !== null) {
              <div>
                <dt>Giá trị thiếu</dt>
                <dd><mep-money [value]="count.shortageTotal" /></dd>
              </div>
            }
            @if (count.surplusTotal !== null) {
              <div>
                <dt>Giá trị thừa</dt>
                <dd><mep-money [value]="count.surplusTotal" /></dd>
              </div>
            }
            <div>
              <dt>Ghi chú</dt>
              <dd>{{ count.note ?? '—' }}</dd>
            </div>
          </dl>
          <h2>Hàng đã đếm</h2>
          <p class="mep-count-shown">
            <mep-select
              ariaLabel="Dòng cần xem"
              [options]="choices()"
              [ngModel]="shown()"
              (ngModelChange)="show($event)"
            />
          </p>
          <mep-line-grid
            label="Hàng đã đếm"
            [lines]="lines()"
            [columns]="columns()"
            [createLine]="noLine"
            [readonly]="true"
            [numbers]="numbers()"
            [rowNote]="noteOf()"
          />
          <mep-line-pager
            [page]="page()"
            [size]="pageSize"
            [total]="filtered().length"
            (pageChange)="page.set($event)"
          />
        }
      }
    </mep-document-frame>
  `,
  styles: `
    .mep-count-shown {
      max-width: 18rem;
    }
  `,
})
export class CountPage extends DocumentPage<StockCountView, StockCountUpdateRequest, 'recalculate'> {
  protected readonly store = inject(CountStore);
  protected readonly form = viewChild(CountForm);

  protected readonly pageSize = PAGE_SIZE;
  protected readonly noLine = noLine;
  protected readonly page = signal(0);
  protected readonly shown = signal<Shown>('ALL');
  /** Chỗ có tồn đổi trong lần lưu hoặc lấy lại số hệ thống gần nhất. */
  private readonly changed = signal<ReadonlyMap<string, string>>(new Map());

  private readonly all = computed(() => this.store.doc()?.lines ?? []);
  protected readonly uncounted = computed(() => this.all().filter((line) => line.countedQuantity === null).length);
  private readonly different = computed(() => this.all().filter(isDifferent).length);
  protected readonly stale = computed(() => this.store.error()?.code === STALE);
  /** Dòng cần xem lại: lõi vừa từ chối, hoặc tồn vừa đổi. */
  protected readonly notes = computed(() => {
    const problems = problemsBySpot(this.all(), this.store.error()?.errors ?? []);
    return problems.size > 0 ? problems : this.changed();
  });
  protected readonly noteOf = computed(() => {
    const notes = this.notes();
    return (line: FormGroup): string | null => notes.get(spotOf(line.getRawValue() as StockCountLineView)) ?? null;
  });
  protected readonly result = computed(() => {
    const total = this.all().length;
    const different = this.different();
    return this.uncounted() > 0
      ? `Đã đếm ${String(total - this.uncounted())}/${String(total)} chỗ`
      : different === 0
        ? `${String(total)} chỗ đều khớp`
        : `${String(different)}/${String(total)} chỗ lệch`;
  });

  protected readonly choices = computed(() => [
    { value: 'ALL', label: `Mọi dòng (${String(this.all().length)})` },
    { value: 'DIFFERENT', label: `Dòng lệch (${String(this.different())})` },
    { value: 'REVIEW', label: `Chưa đếm, cần xem lại (${String(this.toReview().length)})` },
  ]);
  private readonly toReview = computed(() =>
    this.all().filter((line) => line.countedQuantity === null || this.notes().has(spotOf(line))),
  );
  protected readonly filtered = computed(() => {
    switch (this.shown()) {
      case 'DIFFERENT':
        return this.all().filter(isDifferent);
      case 'REVIEW':
        return this.toReview();
      default:
        return this.all();
    }
  });
  private readonly visible = computed(() =>
    this.filtered().slice(this.page() * PAGE_SIZE, (this.page() + 1) * PAGE_SIZE),
  );
  protected readonly lines = computed(() => shownLines(this.visible()));
  protected readonly numbers = computed(() => this.visible().map(({ lineNo }) => lineNo));

  protected readonly columns = computed<readonly MepLineColumn[]>(() => {
    const has = (field: 'lotNo' | 'unitCost' | 'amount' | 'note'): boolean =>
      this.all().some((line) => line[field] !== null);
    return [
      { field: 'locationId', header: 'Ô', kind: 'ref', refKind: 'LOCATION', show: 'code' },
      { field: 'itemId', header: 'Mặt hàng', kind: 'ref', refKind: 'ITEM' },
      ...(has('lotNo') ? ([{ field: 'lotNo', header: 'Lô, serial', kind: 'text', maxLength: 100 }] as const) : []),
      { field: 'baseUomId', header: 'ĐVT', kind: 'ref', refKind: 'UOM', show: 'name' },
      { field: 'countedQuantity', header: 'Số đếm', kind: 'decimal', decimal: 'quantity' },
      ...comparisonColumns(() => this.store.doc()?.status !== 'DRAFT'),
      ...(has('unitCost')
        ? ([{ field: 'unitCost', header: 'Đơn giá nhập', kind: 'decimal', decimal: 'unitPrice' }] as const)
        : []),
      ...(has('amount') ? ([{ field: 'amount', header: 'Giá trị', kind: 'decimal', decimal: 'money' }] as const) : []),
      ...(has('note') ? ([{ field: 'note', header: 'Ghi chú', kind: 'text', maxLength: 500 }] as const) : []),
    ];
  });

  protected readonly can = computed<MepLifecycleCan>(() => {
    const create = this.session.can('inventory.stock-count:create');
    return {
      ...this.approvalCan(),
      edit: create,
      submit: create && this.uncounted() === 0 && this.all().length > 0,
      delete: create,
    };
  });
  protected readonly canRecalculate = computed(
    () =>
      this.store.doc()?.status === 'DRAFT' && this.all().length > 0 && this.session.can('inventory.stock-count:create'),
  );

  constructor() {
    super();
    effect(() => {
      this.id();
      untracked(() => {
        this.changed.set(new Map());
        this.show('ALL');
      });
    });
    this.openDesk({
      type: 'STOCK_COUNT',
      noun: 'biên bản kiểm kê',
      list: '/inventory/counts',
      history: (id) => this.store.history(id),
      approveQuestion: () => ({
        message: `${this.result()}. Duyệt đủ cấp thì tồn kho đổi ngay theo số đếm, và biên bản không đảo được: đếm sai thì phải kiểm kê lại.`,
      }),
      returnHint: 'Chỗ nào cần đếm lại thì ghi rõ.',
    });
  }

  protected show(shown: Shown): void {
    this.shown.set(shown);
    this.page.set(0);
  }

  /** Lưu cũng chép lại số hệ thống, nên tồn đổi trong lúc đếm hiện ra ở đây. */
  protected saveCounted(changes: StockCountUpdateRequest): void {
    const before = this.all();
    this.store.save(changes, () => {
      this.form()?.markSaved();
      this.closeForm();
      this.noteChanges(before);
      this.notifier.info({ title: 'Đã lưu số đếm' });
    });
  }

  protected recalculate(): void {
    const before = this.all();
    this.store.transition('recalculate', {}, () => {
      this.noteChanges(before);
      this.notifier.info({
        title: 'Đã lấy lại số hệ thống',
        detail:
          this.changed().size === 0
            ? 'Tồn không đổi ở chỗ nào đã đếm.'
            : `Tồn đã đổi ở ${String(this.changed().size)} chỗ đã đếm.`,
      });
    });
  }

  private noteChanges(before: readonly StockCountLineView[]): void {
    this.changed.set(changedSince(before, this.all()));
  }
}
