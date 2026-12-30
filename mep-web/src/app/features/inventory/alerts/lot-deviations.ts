import { ChangeDetectionStrategy, Component, DestroyRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { ApiClient, OperationData } from '@api/api-client';
import type { CursorPageLotDeviationView, LotDeviationView } from '@api/generated';
import { toStoreError } from '@core/state';
import { recentRange } from '@shared/dates';
import { MepColumn, MepDataTable, MepDateInput } from '@ui';
import { Subscription } from 'rxjs';
import { WarehouseFilter } from '../common/warehouse-filter';
import { lotIssueText } from '../moves/move-types';

type Row = LotDeviationView & { id: string; reason: string };

const SIZE = 50;

const capitalized = (text: string): string => text.charAt(0).toUpperCase() + text.slice(1);

/** Các dòng xuất đã lấy lô khác lô phải lấy trước. Chỉ để đối chiếu, không phải lỗi phải sửa. */
@Component({
  selector: 'mep-lot-deviations',
  imports: [FormsModule, MepDataTable, MepDateInput, WarehouseFilter],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="mep-deviation-filter" role="search" aria-label="Lọc danh sách">
      <mep-date-input ariaLabel="Từ ngày" [ngModel]="range().from" (ngModelChange)="setRange('from', $event)" />
      <mep-date-input ariaLabel="Đến ngày" [ngModel]="range().to" (ngModelChange)="setRange('to', $event)" />
      <mep-warehouse-filter [value]="warehouseId()" (valueChange)="setWarehouse($event)" />
    </div>
    <mep-data-table
      label="Lần xuất khác lô gợi ý"
      emptyText="Không có lần xuất nào lấy khác lô phải lấy trước."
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
    .mep-deviation-filter {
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
export class LotDeviations {
  private readonly api = inject(ApiClient);
  private readonly destroyRef = inject(DestroyRef);

  protected readonly range = signal(recentRange());
  protected readonly warehouseId = signal<string | null>(null);
  protected readonly rows = signal<readonly Row[]>([]);
  protected readonly cursor = signal<string | null>(null);
  protected readonly loading = signal(false);
  protected readonly error = signal<string | null>(null);
  private request: Subscription | null = null;

  protected readonly columns: readonly MepColumn<Row>[] = [
    { field: 'docNo', header: 'Phiếu', emptyText: 'Chưa có số' },
    { field: 'docDate', header: 'Ngày', type: 'date' },
    { field: 'itemId', header: 'Mặt hàng', type: 'ref', refKind: 'ITEM' },
    { field: 'lotNo', header: 'Lô đã lấy' },
    { field: 'quantity', header: 'Số lượng', type: 'quantity' },
    { field: 'baseUomId', header: 'ĐVT', type: 'ref', refKind: 'UOM' },
    { field: 'reason', header: 'Vì sao ghi nhận' },
    { field: 'createdBy', header: 'Người lập phiếu', type: 'ref', refKind: 'USER' },
  ];
  protected readonly linkOf = (row: Row): string => `/inventory/moves/${row.stockMoveId}`;

  constructor() {
    this.load();
  }

  /** Tải lại từ đầu. */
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

  protected setWarehouse(warehouseId: string | null): void {
    if (warehouseId !== this.warehouseId()) {
      this.warehouseId.set(warehouseId);
      this.load();
    }
  }

  private fetch(cursor: string | null): void {
    const { from, to } = this.range();
    const warehouseId = this.warehouseId();
    this.request?.unsubscribe();
    this.loading.set(true);
    this.error.set(null);
    this.request = this.api
      .get<OperationData, { 200: CursorPageLotDeviationView }>({
        url: '/api/lot-deviations',
        query: {
          from,
          to,
          size: SIZE,
          ...(warehouseId === null ? {} : { warehouseId }),
          ...(cursor === null ? {} : { cursor }),
        },
      })
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: ({ items, nextCursor }) => {
          const added = items.map((item) => ({
            ...item,
            id: item.lineId,
            reason: capitalized(lotIssueText(item.lotIssue, item.skippedLotNo)),
          }));
          this.rows.update((rows) => (cursor === null ? added : [...rows, ...added]));
          this.cursor.set(nextCursor);
          this.loading.set(false);
        },
        error: (failure: unknown) => {
          this.error.set(toStoreError(failure).detail);
          this.loading.set(false);
        },
      });
  }
}
