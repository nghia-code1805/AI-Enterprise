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
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import type { PriceListCreateRequest } from '@api/generated';
import { noLine, SHOWN_ITEM_COLUMNS, shownLines } from '@core/documents';
import { TracksUnsavedChanges, UnsavedChanges } from '@core/forms';
import { SessionStore } from '@core/session';
import { LabelStore } from '@shared/labels';
import { askThen } from '@shared/notify/ask-then';
import { Notifier } from '@shared/notify/notifier';
import { matchesText } from '@shared/text';
import { MepDate, MepFilterBar, MepLineColumn, MepLineGrid, MepPageHeader, MepProblemNote, MepRef, MepTag } from '@ui';
import { PRICE_LIST_STATUS } from '../common/names';
import { PriceListForm } from './price-list-form';
import { PriceListStore } from './price-list.store';

const LINES: readonly MepLineColumn[] = [
  ...SHOWN_ITEM_COLUMNS.filter(({ field }) => field !== 'quantity'),
  { field: 'unitPrice', header: 'Đơn giá', kind: 'decimal', decimal: 'unitPrice' },
];
/** Bảng ngắn hơn thế này thì nhìn là thấy, không cần ô tìm. */
const SEARCH_FROM = 20;

/** Trang của một bảng giá: xem, sửa, ngừng dùng, lập bảng mới từ bảng này. */
@Component({
  selector: 'mep-price-list-page',
  imports: [
    FormsModule,
    MepDate,
    MepFilterBar,
    MepLineGrid,
    MepPageHeader,
    MepProblemNote,
    MepRef,
    MepTag,
    PriceListForm,
    RouterLink,
  ],
  providers: [PriceListStore, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @let priceList = store.doc();
    <mep-page-header
      backLink="/sales/price-lists"
      backLabel="Bảng giá"
      [title]="priceList === null ? 'Bảng giá' : priceList.code + ' · ' + priceList.name"
    >
      @if (priceList !== null) {
        <mep-tag status [label]="statuses[priceList.status].label" [tone]="statuses[priceList.status].tone" />
      }
      <ng-container actions>
        @if (priceList !== null && !editing()) {
          @if (canUpdate()) {
            <button type="button" class="mep-button" [disabled]="!store.idle()" (click)="startEditing()">Sửa</button>
          }
          @if (canCreate()) {
            <a
              class="mep-button mep-button-secondary"
              routerLink="/sales/price-lists/new"
              [queryParams]="{ from: priceList.id }"
              >Chép thành bảng mới</a
            >
          }
          @if (canUpdate()) {
            <button
              type="button"
              class="mep-button mep-button-secondary"
              [disabled]="!store.idle()"
              (click)="toggle(priceList.status === 'ACTIVE')"
            >
              {{ priceList.status === 'ACTIVE' ? 'Ngừng dùng' : 'Dùng lại' }}
            </button>
          }
        }
      </ng-container>
      <mep-problem-note [error]="store.error()" [shownFields]="shownFields()" />
    </mep-page-header>
    @if (priceList !== null) {
      @if (editing()) {
        <mep-price-list-form
          [priceList]="priceList"
          [busy]="store.saving()"
          [error]="store.error()"
          (submitted)="save($event)"
          (cancelled)="stopEditing()"
        />
      } @else {
        <dl class="mep-facts">
          <div>
            <dt>Áp dụng cho</dt>
            <dd>
              @if (priceList.customerId !== null) {
                <mep-ref kind="CUSTOMER" [id]="priceList.customerId" />
              } @else {
                Mọi khách hàng
              }
            </dd>
          </div>
          <div>
            <dt>Hiệu lực từ</dt>
            <dd><mep-date [value]="priceList.validFrom" /></dd>
          </div>
          <div>
            <dt>Hiệu lực đến</dt>
            <dd>
              @if (priceList.validTo !== null) {
                <mep-date [value]="priceList.validTo" />
              } @else {
                Chưa định
              }
            </dd>
          </div>
        </dl>
        <h2>Giá bán, chưa thuế</h2>
        @if (priceList.lines.length > searchFrom) {
          <mep-filter-bar
            placeholder="Tìm mặt hàng trong bảng"
            [search]="query()"
            [active]="query() !== null"
            (searchChange)="query.set($event)"
            (cleared)="query.set(null)"
          />
        }
        @if (lines().length > 0) {
          <mep-line-grid
            label="Giá bán"
            [lines]="lines()"
            [columns]="columns"
            [createLine]="noLine"
            [readonly]="true"
          />
        } @else {
          <p>Không có mặt hàng nào khớp.</p>
        }
      }
    } @else if (store.error()) {
      <p>
        Không mở được bảng giá này.
        <button type="button" class="mep-link-button" (click)="store.reload()">Thử lại</button>
      </p>
    } @else {
      <p role="status">Đang tải…</p>
    }
  `,
})
export class PriceListPage implements TracksUnsavedChanges {
  /** Từ đường dẫn `:id`. */
  readonly id = input.required<string>();

  readonly unsaved = inject(UnsavedChanges);
  protected readonly store = inject(PriceListStore);
  private readonly session = inject(SessionStore);
  private readonly notifier = inject(Notifier);
  private readonly names = inject(LabelStore);
  private readonly form = viewChild(PriceListForm);

  protected readonly statuses = PRICE_LIST_STATUS;
  protected readonly columns = LINES;
  protected readonly noLine = noLine;
  protected readonly searchFrom = SEARCH_FROM;
  protected readonly editing = signal(false);
  protected readonly query = signal<string | null>(null);
  protected readonly canCreate = computed(() => this.session.can('sales.price-list:create'));
  protected readonly canUpdate = computed(() => this.session.can('sales.price-list:update'));
  /** Lỗi ở các ô này đã hiện ngay tại ô. */
  protected readonly shownFields = computed(() =>
    this.editing() ? ['name', 'customerId', 'validFrom', 'validTo', 'lines'] : [],
  );
  protected readonly lines = computed(() => {
    const lines = this.store.doc()?.lines ?? [];
    const query = this.query();
    return shownLines(
      query === null
        ? lines
        : lines.filter(({ itemId }) => {
            const label = this.names.label('ITEM', itemId)();
            return label !== null && label !== undefined && matchesText(`${label.code ?? ''} ${label.name}`, query);
          }),
    );
  });

  constructor() {
    effect(() => {
      const id = this.id();
      untracked(() => {
        this.editing.set(false);
        this.query.set(null);
        this.store.load(id);
      });
    });
    // Tên của mọi mặt hàng, để tìm được cả dòng đang bị lọc.
    effect(() => {
      for (const { itemId } of this.store.doc()?.lines ?? []) {
        this.names.request('ITEM', itemId);
      }
    });
  }

  protected startEditing(): void {
    this.store.beginEdit();
    this.editing.set(true);
  }

  protected async stopEditing(): Promise<void> {
    if (await this.unsaved.confirmDiscard()) {
      this.closeForm();
    }
  }

  protected save({ name, customerId, validFrom, validTo, lines }: PriceListCreateRequest): void {
    this.store.save({ name, customerId, validFrom, validTo, lines }, () => {
      this.form()?.markSaved();
      this.closeForm();
      this.notifier.info({ title: 'Đã lưu bảng giá', detail: 'Báo giá và đơn bán đã lập giữ nguyên giá cũ.' });
    });
  }

  protected toggle(active: boolean): void {
    askThen(
      this.notifier,
      active
        ? {
            title: 'Ngừng dùng bảng giá?',
            message: 'Báo giá và đơn bán lập sau này không lấy giá ở bảng này nữa. Chứng từ đã lập giữ nguyên giá.',
            acceptLabel: 'Ngừng dùng',
          }
        : { title: 'Dùng lại bảng giá?', acceptLabel: 'Dùng lại' },
      this.store.doc,
      () => this.store.idle() && !this.editing(),
      () => {
        this.store.transition(active ? 'deactivate' : 'reactivate', {}, () =>
          this.notifier.info({ title: active ? 'Đã ngừng dùng bảng giá' : 'Đã dùng lại bảng giá' }),
        );
      },
    );
  }

  private closeForm(): void {
    this.editing.set(false);
    this.store.endEdit();
  }
}
