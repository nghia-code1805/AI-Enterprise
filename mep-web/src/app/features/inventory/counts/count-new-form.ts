import { ChangeDetectionStrategy, Component, inject, output, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormArray, FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import type { StockCountCreateRequest } from '@api/generated';
import type { ApiError } from '@core/errors';
import { EntryForm } from '@core/forms';
import { vietnamToday } from '@shared/dates';
import { textOrNull, trimmedLength } from '@shared/forms';
import { Lookups } from '@shared/lookups';
import { MepDateInput, MepField, MepLineColumn, MepLineGrid, MepLookup, MepSelect, MepTextInput } from '@ui';
import { of, switchMap } from 'rxjs';

type ItemForm = FormGroup<{ itemId: FormControl<string | null> }>;

const SCOPES = [
  { value: 'ALL', label: 'Cả kho' },
  { value: 'ITEMS', label: 'Một số mặt hàng' },
];
/** Lõi nhận tối đa chừng này mặt hàng. */
const MAX_ITEMS = 1000;

/** Form lập biên bản kiểm kê: kho, ngày, và đếm cả kho hay chỉ vài mặt hàng. */
@Component({
  selector: 'mep-count-new-form',
  imports: [ReactiveFormsModule, MepDateInput, MepField, MepLineGrid, MepLookup, MepSelect, MepTextInput],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <form [formGroup]="form" novalidate (ngSubmit)="submit()">
      <div class="mep-form-grid">
        <mep-field label="Kho" required [control]="form.controls.warehouseId">
          <mep-lookup
            formControlName="warehouseId"
            placeholder="Gõ mã hoặc tên kho"
            [search]="lookups.warehouses"
            [resolve]="resolveWarehouse"
          />
        </mep-field>
        <mep-field label="Ngày kiểm kê" required [control]="form.controls.docDate">
          <mep-date-input formControlName="docDate" />
        </mep-field>
        <mep-field label="Đếm" required [control]="form.controls.scope">
          <mep-select formControlName="scope" [options]="scopes" />
        </mep-field>
        <mep-field class="mep-form-wide" label="Ghi chú" [control]="form.controls.note">
          <mep-text-input formControlName="note" [maxLength]="500" />
        </mep-field>
      </div>
      @if (form.controls.scope.value === 'ITEMS') {
        <h2>Mặt hàng cần đếm</h2>
        <mep-line-grid label="Mặt hàng cần đếm" [lines]="items" [columns]="columns" [createLine]="newItem" />
      }
      @if (itemsError(); as text) {
        <p class="mep-form-error" role="alert">{{ text }}</p>
      }
      <p class="mep-form-hint">
        Hệ thống chép danh sách chỗ đang có hàng, xếp theo đường đi trong kho. Nên đếm khi kho không nhập, xuất.
      </p>
      <div class="mep-form-actions">
        <button type="submit" class="mep-button" [disabled]="busy()">
          {{ busy() ? 'Đang lập…' : 'Lập biên bản' }}
        </button>
        <button type="button" class="mep-button mep-button-secondary" [disabled]="busy()" (click)="cancelled.emit()">
          Hủy bỏ
        </button>
      </div>
    </form>
  `,
})
export class CountNewForm extends EntryForm {
  readonly submitted = output<StockCountCreateRequest>();

  protected readonly lookups = inject(Lookups);
  protected readonly resolveWarehouse = this.lookups.resolve('WAREHOUSE');
  protected readonly scopes = SCOPES;
  protected readonly newItem = (): ItemForm => new FormGroup({ itemId: new FormControl<string | null>(null) });
  protected readonly items = new FormArray<ItemForm>([this.newItem()]);
  protected readonly itemsError = signal<string | null>(null);
  protected readonly form = new FormGroup({
    warehouseId: new FormControl<string | null>(null, Validators.required),
    docDate: new FormControl<string | null>(vietnamToday(), Validators.required),
    scope: new FormControl<string | null>('ALL', Validators.required),
    note: new FormControl<string | null>(null, trimmedLength(0, 500)),
    items: this.items,
  });
  protected readonly columns: readonly MepLineColumn[] = [
    {
      field: 'itemId',
      header: 'Mặt hàng',
      kind: 'lookup',
      required: true,
      refKind: 'ITEM',
      search: this.lookups.stockedItems,
      resolve: this.lookups.resolve('ITEM'),
    },
  ];

  constructor() {
    super();
    // Ghi chú là thứ duy nhất phân biệt các biên bản ở hàng chờ duyệt và trang chủ, nên điền sẵn tên kho.
    const { warehouseId, note } = this.form.controls;
    warehouseId.valueChanges
      .pipe(
        switchMap((id) => (id === null ? of(null) : this.resolveWarehouse(id))),
        takeUntilDestroyed(),
      )
      .subscribe((warehouse) => {
        if (note.pristine) {
          note.reset(warehouse === null ? null : `Kiểm kê ${warehouse.label}`);
        }
      });
  }

  protected submit(): void {
    const { warehouseId, docDate, scope, note, items } = this.form.getRawValue();
    const chosen = [...new Set(items.flatMap(({ itemId }) => itemId ?? []))];
    this.itemsError.set(
      scope === 'ALL'
        ? null
        : chosen.length === 0
          ? 'Chọn ít nhất một mặt hàng.'
          : chosen.length > MAX_ITEMS
            ? `Tối đa ${String(MAX_ITEMS)} mặt hàng.`
            : null,
    );
    if (!this.complete() || this.itemsError() !== null) {
      return;
    }
    this.submitted.emit({
      warehouseId: warehouseId ?? '',
      docDate: docDate ?? '',
      note: textOrNull(note),
      itemIds: scope === 'ALL' ? null : chosen,
    });
  }

  /** Lõi báo phạm vi quá rộng ở `itemIds`, không phải ở một ô của form. */
  protected override showErrors(error: ApiError): void {
    this.itemsError.set(error.errors.find(({ field }) => field === 'itemIds')?.message ?? null);
    super.showErrors(error);
  }
}
