import {
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  effect,
  inject,
  input,
  signal,
  untracked,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormArray, FormControl, FormGroup, ReactiveFormsModule } from '@angular/forms';
import { ApiClient, OperationData } from '@api/api-client';
import type { LabelSize, LotView, PageResultLotView } from '@api/generated';
import { isUuid, noLine } from '@core/documents';
import { ErrorPresenter } from '@core/errors';
import { SessionStore } from '@core/session';
import { formatViDate } from '@shared/format';
import { decimalRange } from '@shared/forms';
import { Lookups } from '@shared/lookups';
import {
  MepDecimalInput,
  MepDocumentLink,
  MepDownloadButton,
  MepField,
  MepLineColumn,
  MepLineGrid,
  MepLookup,
  MepPageHeader,
  MepSelect,
} from '@ui';
import { catchError, EMPTY, Observable, of, switchMap } from 'rxjs';

type Target = 'ITEMS' | 'LOTS' | 'MOVE' | 'LOCATIONS';
type ItemLine = FormGroup<{ itemId: FormControl<string | null> }>;
type LotLine = FormGroup<{
  chosen: FormControl<boolean | null>;
  lotId: FormControl<string>;
  lotNo: FormControl<string>;
  expiry: FormControl<string>;
}>;
/** Phần chọn hàng của `GET /api/stock-labels`; lõi nhận đúng một cách. */
type Selection = Record<string, string | string[]>;

/** Lõi nhận tối đa chừng này id một lần. */
const MAX_IDS = 200;
const SIZES: readonly { value: LabelSize; label: string }[] = [
  { value: 'ROLL_50X30', label: 'Cuộn tem 50 × 30 mm' },
  { value: 'A4_24', label: 'Giấy A4, 24 tem một tờ' },
];
const TARGETS: readonly { value: Target; label: string }[] = [
  { value: 'ITEMS', label: 'Mặt hàng' },
  { value: 'LOTS', label: 'Lô, serial của một mặt hàng' },
  { value: 'LOCATIONS', label: 'Ô, kệ của kho' },
];

/** In tem QR cho mặt hàng, lô và ô. Mở từ phiếu nhập thì in tem mọi lô của phiếu đó. */
@Component({
  selector: 'mep-labels-page',
  imports: [
    ReactiveFormsModule,
    MepDecimalInput,
    MepDocumentLink,
    MepDownloadButton,
    MepField,
    MepLineGrid,
    MepLookup,
    MepPageHeader,
    MepSelect,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="In tem" />
    <form [formGroup]="form" novalidate>
      <div class="mep-form-grid">
        <mep-field label="In tem cho" [control]="form.controls.target">
          <mep-select formControlName="target" [options]="targets()" />
        </mep-field>
        <mep-field label="Khổ tem" [control]="form.controls.size">
          <mep-select formControlName="size" [options]="sizes" />
        </mep-field>
        <mep-field label="Số bản mỗi tem" [control]="form.controls.copies">
          <mep-decimal-input formControlName="copies" kind="integer" />
        </mep-field>
      </div>
      @switch (target()) {
        @case ('ITEMS') {
          <mep-line-grid label="Mặt hàng cần in" [lines]="items" [columns]="itemColumns" [createLine]="newItem" />
        }
        @case ('LOTS') {
          <div class="mep-form-grid">
            <mep-field label="Mặt hàng" [control]="form.controls.lotItemId">
              <mep-lookup
                formControlName="lotItemId"
                placeholder="Gõ mã hoặc tên mặt hàng"
                [search]="lookups.stockedItems"
                [resolve]="resolveItem"
              />
            </mep-field>
          </div>
          @if (lotCount() === 0) {
            <p>Mặt hàng này chưa có lô nào.</p>
          } @else if (lotCount() !== null) {
            <mep-line-grid
              label="Lô cần in"
              [lines]="lots"
              [columns]="lotColumns"
              [createLine]="noLine"
              [canAdd]="false"
              [canRemove]="false"
            />
            @if (moreLots()) {
              <p class="mep-form-hint">Chỉ hiện 200 lô mới nhất.</p>
            }
          }
        }
        @case ('MOVE') {
          <p>
            In cho mọi lô, serial của
            <mep-document-link type="STOCK_RECEIPT" [id]="moveId()" [canOpen]="canOpenMove()" />.
          </p>
        }
        @case ('LOCATIONS') {
          <div class="mep-form-grid">
            <mep-field label="Kho" [control]="form.controls.warehouseId">
              <mep-lookup
                formControlName="warehouseId"
                placeholder="Gõ mã hoặc tên kho"
                [search]="lookups.warehouses"
                [resolve]="resolveWarehouse"
              />
            </mep-field>
            <mep-field label="Khu, kệ" [control]="form.controls.underLocationId" hint="Để trống là in cho cả kho.">
              <mep-lookup
                formControlName="underLocationId"
                placeholder="Gõ mã khu, kệ"
                [search]="locations"
                [resolve]="resolveLocation"
              />
            </mep-field>
          </div>
        }
      }
      @if (problem(); as text) {
        <p class="mep-form-error" role="alert">{{ text }}</p>
      }
      <p class="mep-form-hint">
        Mỗi lần in tối đa 500 tem, tính cả số bản. In thử một tem và quét lại trước khi in nhiều.
      </p>
      <mep-download-button
        label="Tải tem (PDF)"
        fallbackName="tem-kho.pdf"
        [load]="load"
        (failed)="presenter.present($event)"
      />
    </form>
  `,
  styles: `
    .mep-form-grid {
      margin-bottom: 1rem;
    }
  `,
})
export class LabelsPage {
  /** Từ `?stockMoveId=`: phiếu nhập cần in tem lô. */
  readonly stockMoveId = input<string>();

  protected readonly lookups = inject(Lookups);
  protected readonly presenter = inject(ErrorPresenter);
  private readonly api = inject(ApiClient);
  private readonly session = inject(SessionStore);

  protected readonly noLine = noLine;
  protected readonly sizes = SIZES;
  protected readonly resolveItem = this.lookups.resolve('ITEM');
  protected readonly resolveWarehouse = this.lookups.resolve('WAREHOUSE');
  protected readonly resolveLocation = this.lookups.resolve('LOCATION');

  protected readonly newItem = (): ItemLine => new FormGroup({ itemId: new FormControl<string | null>(null) });
  protected readonly items = new FormArray<ItemLine>([this.newItem()]);
  protected readonly lots = new FormArray<LotLine>([]);
  protected readonly form = new FormGroup({
    target: new FormControl<Target>('ITEMS', { nonNullable: true }),
    size: new FormControl<LabelSize>('ROLL_50X30', { nonNullable: true }),
    copies: new FormControl<string | null>('1', decimalRange('1', '100')),
    lotItemId: new FormControl<string | null>(null),
    warehouseId: new FormControl<string | null>(null),
    underLocationId: new FormControl<string | null>(null),
  });
  protected readonly locations = this.lookups.locations(() => this.form.controls.warehouseId.value);

  protected readonly target = signal<Target>('ITEMS');
  protected readonly moveId = signal('');
  protected readonly canOpenMove = computed(() => this.session.can('inventory.stock-move:read'));
  protected readonly targets = signal(TARGETS);
  /** `null` khi chưa chọn mặt hàng hoặc đang tải. */
  protected readonly lotCount = signal<number | null>(null);
  protected readonly moreLots = signal(false);
  protected readonly problem = signal<string | null>(null);

  protected readonly itemColumns: readonly MepLineColumn[] = [
    {
      field: 'itemId',
      header: 'Mặt hàng',
      kind: 'lookup',
      refKind: 'ITEM',
      search: this.lookups.stockedItems,
      resolve: this.resolveItem,
    },
  ];
  protected readonly lotColumns: readonly MepLineColumn[] = [
    { field: 'chosen', header: 'In', kind: 'check', width: '4rem' },
    { field: 'lotNo', header: 'Lô, serial', kind: 'display', text: ({ lotNo }) => String(lotNo) },
    { field: 'expiry', header: 'Hạn dùng', kind: 'display', text: ({ expiry }) => String(expiry) },
  ];

  /** Nút tải gọi hàm này; chọn chưa đủ thì nói thiếu gì và không gửi. */
  protected readonly load = () => {
    const query = this.query();
    return query === null ? EMPTY : this.api.download<OperationData>({ url: '/api/stock-labels', query });
  };

  constructor() {
    const destroyRef = inject(DestroyRef);
    const { target, lotItemId, warehouseId } = this.form.controls;
    target.valueChanges.pipe(takeUntilDestroyed(destroyRef)).subscribe((value) => {
      this.target.set(value);
      this.problem.set(null);
    });
    warehouseId.valueChanges
      .pipe(takeUntilDestroyed(destroyRef))
      .subscribe(() => this.form.controls.underLocationId.reset(null));
    lotItemId.valueChanges
      .pipe(
        switchMap((itemId) => {
          this.lots.clear();
          this.lotCount.set(null);
          return itemId === null ? of(null) : this.loadLots(itemId);
        }),
        takeUntilDestroyed(destroyRef),
      )
      .subscribe((found) => {
        if (found !== null) {
          this.lots.clear();
          found.items.forEach((lot) => this.lots.push(lotLine(lot)));
          this.lotCount.set(found.totalItems);
          this.moreLots.set(found.totalItems > found.items.length);
        }
      });
    effect(() => {
      const id = this.stockMoveId();
      if (isUuid(id)) {
        untracked(() => {
          this.moveId.set(id);
          this.targets.set([{ value: 'MOVE', label: 'Lô của một phiếu nhập' }, ...TARGETS]);
          target.setValue('MOVE');
        });
      }
    });
  }

  /** Tham số in, hoặc `null` kèm câu báo khi chọn chưa đủ. */
  private query(): Selection | null {
    this.problem.set(null);
    const { size, copies } = this.form.getRawValue();
    if (this.form.controls.copies.invalid || copies === null) {
      this.form.controls.copies.markAsTouched();
      this.problem.set('Số bản từ 1 đến 100.');
      return null;
    }
    const chosen = this.selection();
    if (typeof chosen === 'string') {
      this.problem.set(chosen);
      return null;
    }
    return { ...chosen, size, copies };
  }

  /** Hàng đã chọn, hoặc câu nói còn thiếu gì. */
  private selection(): Selection | string {
    switch (this.target()) {
      case 'ITEMS':
        return ids(
          'itemIds',
          this.items.getRawValue().flatMap(({ itemId }) => itemId ?? []),
          'Chọn ít nhất một mặt hàng.',
        );
      case 'LOTS':
        return ids(
          'lotIds',
          this.lots.getRawValue().flatMap(({ chosen, lotId }) => (chosen === true ? lotId : [])),
          'Chọn mặt hàng rồi tích ít nhất một lô.',
        );
      case 'MOVE':
        return { stockMoveId: this.moveId() };
      case 'LOCATIONS': {
        const { warehouseId, underLocationId } = this.form.getRawValue();
        return warehouseId === null
          ? 'Chọn kho.'
          : { warehouseId, ...(underLocationId === null ? {} : { underLocationId }) };
      }
    }
  }

  private loadLots(itemId: string): Observable<PageResultLotView | null> {
    return this.api
      .get<OperationData, { 200: PageResultLotView }>({
        url: '/api/lots',
        query: { itemId, sort: 'createdAt,desc', page: 0, size: MAX_IDS },
      })
      .pipe(
        catchError((failure: unknown) => {
          this.presenter.present(failure);
          return of(null);
        }),
      );
  }
}

function ids(name: 'itemIds' | 'lotIds', chosen: readonly string[], missing: string): Selection | string {
  const distinct = [...new Set(chosen)];
  return distinct.length === 0
    ? missing
    : distinct.length > MAX_IDS
      ? `Mỗi lần in tối đa ${String(MAX_IDS)} dòng.`
      : { [name]: distinct };
}

const lotLine = ({ id, lotNo, expiryDate }: LotView): LotLine =>
  new FormGroup({
    chosen: new FormControl<boolean | null>(false),
    lotId: new FormControl(id, { nonNullable: true }),
    lotNo: new FormControl(lotNo, { nonNullable: true }),
    expiry: new FormControl(expiryDate === null ? '' : formatViDate(expiryDate), { nonNullable: true }),
  });
