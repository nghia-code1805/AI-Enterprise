import { ChangeDetectionStrategy, Component, computed, DestroyRef, effect, inject, input } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Params, Router, RouterLink } from '@angular/router';
import type { DocumentStatus, StockWorkItemView } from '@api/generated';
import { vietnamToday } from '@shared/dates';
import { documentStatusLabel } from '@shared/document';
import { Lookups } from '@shared/lookups';
import { MepDate, MepLookup, MepPageHeader, MepRef, MepTag } from '@ui';
import { isEditableType, MOVE_TYPES } from '../moves/move-types';
import { isUuid } from '../moves/move.store';
import { WorkStore } from './work.store';

const DAY_MS = 24 * 60 * 60_000;

/** Số ngày đã trễ hẹn; 0 khi chưa trễ hoặc không hẹn. */
export function daysLate(dueOn: string | null, today: string): number {
  return dueOn === null || dueOn >= today
    ? 0
    : Math.round((Date.parse(`${today}T00:00:00Z`) - Date.parse(`${dueOn}T00:00:00Z`)) / DAY_MS);
}

interface Block {
  title: string;
  empty: string;
  action: string;
  items: readonly StockWorkItemView[];
}

/** Trang làm việc hằng ngày của kho: phiếu chờ xác nhận, chứng từ chờ nhập, chờ giao. Không hiện giá. */
@Component({
  selector: 'mep-work-page',
  imports: [FormsModule, RouterLink, MepDate, MepLookup, MepPageHeader, MepRef, MepTag],
  providers: [WorkStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Việc của kho">
      <mep-lookup
        actions
        class="mep-work-warehouse"
        ariaLabel="Kho"
        placeholder="Mọi kho"
        [compact]="true"
        [search]="lookups.warehouses"
        [resolve]="resolveWarehouse"
        [ngModel]="warehouse()"
        (ngModelChange)="choose($event)"
      />
    </mep-page-header>
    @if (store.error(); as error) {
      <p class="mep-note" role="alert">
        Chưa tải được việc của kho. {{ error.detail }}
        <button type="button" class="mep-link-button" (click)="reload()">Thử lại</button>
      </p>
    }
    @if (store.work(); as work) {
      <section aria-labelledby="work-waiting">
        <h2 id="work-waiting">Chờ xác nhận ({{ store.waitingTotal() }})</h2>
        @if (store.waiting().length === 0) {
          <p class="mep-work-empty">Không có phiếu nào chờ xác nhận.</p>
        } @else {
          <table class="mep-work">
            <tbody>
              @for (move of store.waiting(); track move.id) {
                <tr>
                  <td class="mep-work-main">
                    <a [routerLink]="['/inventory/moves', move.id]">{{ move.summary ?? types[move.moveType] }}</a>
                    <small>{{ types[move.moveType] }}</small>
                  </td>
                  <td>
                    @if (move.partnerType; as partner) {
                      <mep-ref [kind]="partner" [id]="move.partnerId" />
                    }
                  </td>
                  <td><mep-ref kind="WAREHOUSE" [id]="move.warehouseId" show="name" /></td>
                  <td><mep-date [value]="move.docDate" /></td>
                  <td>Người lập: <mep-ref kind="USER" [id]="move.createdBy" /></td>
                </tr>
              }
            </tbody>
          </table>
          @if (store.waitingTotal() > store.waiting().length) {
            <p><a routerLink="/inventory/moves" [queryParams]="allWaiting()">Xem tất cả phiếu chờ xác nhận</a></p>
          }
        }
      </section>
      @for (block of blocks(); track block.title) {
        <section [attr.aria-label]="block.title">
          <h2>{{ block.title }} ({{ block.items.length }})</h2>
          @if (block.items.length === 0) {
            <p class="mep-work-empty">{{ block.empty }}</p>
          } @else {
            <table class="mep-work">
              <tbody>
                @for (item of block.items; track item.sourceDocId + item.moveType + item.warehouseId) {
                  <tr>
                    <td class="mep-work-main">
                      {{ item.sourceDocNo }}
                      <small>{{ types[item.moveType] }}</small>
                    </td>
                    <td>
                      @if (item.partnerType; as partner) {
                        <mep-ref [kind]="partner" [id]="item.partnerId" />
                      }
                    </td>
                    <td><mep-ref kind="WAREHOUSE" [id]="item.warehouseId" show="name" /></td>
                    <td>
                      @if (late(item); as days) {
                        <mep-tag tone="bad" [label]="'Trễ ' + days + ' ngày'" />
                      } @else if (item.dueOn !== null) {
                        hẹn <mep-date [value]="item.dueOn" />
                      }
                    </td>
                    <td>{{ item.openLines }} mặt hàng</td>
                    <td class="mep-work-action">
                      @if (item.moves.length > 0) {
                        @for (move of item.moves; track move.id) {
                          <div>
                            <a [routerLink]="['/inventory/moves', move.id]">Phiếu {{ statusOf(move.status) }}</a> của
                            <mep-ref kind="USER" [id]="move.createdBy" />
                          </div>
                        }
                      }
                      @if (supported(item)) {
                        <a [routerLink]="['/inventory/moves/new']" [queryParams]="sourceOf(item)">{{
                          item.moves.length > 0 ? 'Lập thêm' : block.action
                        }}</a>
                      }
                    </td>
                  </tr>
                }
              </tbody>
            </table>
          }
        </section>
      }
      @if (work.more) {
        <p class="mep-note">Còn chứng từ khác đang chờ, chưa hiện hết ở đây. Chọn một kho để thu hẹp.</p>
      }
    } @else if (store.loading()) {
      <p role="status">Đang tải…</p>
    }
  `,
  styles: `
    .mep-work-warehouse {
      width: 16rem;
    }
    .mep-work {
      width: 100%;
      border-collapse: collapse;
    }
    .mep-work td {
      padding: 0.5rem 0.75rem 0.5rem 0;
      border-bottom: 1px solid var(--p-content-border-color, #e2e8f0);
      vertical-align: top;
    }
    .mep-work-main {
      font-weight: 600;
    }
    .mep-work-main small {
      display: block;
      color: var(--p-text-muted-color, #64748b);
      font-weight: 400;
    }
    .mep-work-action {
      text-align: right;
    }
    .mep-work-empty {
      color: var(--p-text-muted-color, #64748b);
    }
  `,
})
export class WorkPage {
  /** Từ `?warehouseId=`. */
  readonly warehouseId = input<string>();

  protected readonly store = inject(WorkStore);
  protected readonly lookups = inject(Lookups);
  private readonly router = inject(Router);

  protected readonly types = MOVE_TYPES;
  protected readonly resolveWarehouse = this.lookups.resolve('WAREHOUSE');
  protected readonly warehouse = computed(() => {
    const id = this.warehouseId();
    return isUuid(id) ? id : null;
  });
  protected readonly blocks = computed<Block[]>(() => {
    const items = this.store.work()?.items ?? [];
    return [
      {
        title: 'Chờ nhận',
        empty: 'Không có hàng nào đang chờ nhập.',
        action: 'Lập phiếu nhập',
        items: items.filter(({ direction }) => direction === 'RECEIPT'),
      },
      {
        title: 'Chờ giao',
        empty: 'Không có hàng nào đang chờ xuất.',
        action: 'Lập phiếu xuất',
        items: items.filter(({ direction }) => direction === 'ISSUE'),
      },
    ];
  });
  protected readonly allWaiting = computed<Params>(() => ({
    status: 'PENDING_APPROVAL',
    ...(this.warehouse() === null ? {} : { warehouseId: this.warehouse() }),
  }));

  constructor() {
    effect(() => this.store.load(this.warehouse()));
    inject(DestroyRef).onDestroy(this.store.follow(() => this.reload()));
  }

  protected reload(): void {
    this.store.load(this.warehouse());
  }

  protected late(item: StockWorkItemView): number {
    return daysLate(item.dueOn, vietnamToday());
  }

  protected supported(item: StockWorkItemView): boolean {
    return isEditableType(item.moveType);
  }

  protected sourceOf({ sourceDocType, sourceDocId, moveType }: StockWorkItemView): Params {
    return { sourceDocType, sourceDocId, moveType };
  }

  protected statusOf(status: DocumentStatus): string {
    return documentStatusLabel(status).toLowerCase();
  }

  protected choose(warehouseId: string | null): void {
    void this.router.navigate([], { queryParams: { warehouseId }, replaceUrl: true });
  }
}
