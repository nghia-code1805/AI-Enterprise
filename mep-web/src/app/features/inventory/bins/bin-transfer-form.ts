import { ChangeDetectionStrategy, Component, DestroyRef, inject, output } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormArray, FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import type { BinTransferCreateRequest, StockLocationBalanceView } from '@api/generated';
import { itemColumns, MAX_NUMBER } from '@core/documents';
import { LinesForm } from '@core/forms';
import { compare } from '@shared/decimal/decimal';
import { formatQuantity, formatViDate } from '@shared/format';
import { decimalRange, textOrNull, trimmedLength } from '@shared/forms';
import { LabelStore } from '@shared/labels';
import { ItemUnitsStore, Lookups } from '@shared/lookups';
import { MepField, MepLineColumn, MepLineGrid, MepLookup, MepOption, MepTextInput } from '@ui';
import { parsePlace, placeKey } from '../moves/pick-spots';
import { BinPlaces } from './bin-places';

type LineForm = FormGroup<
  Record<'itemId' | 'uomId' | 'place' | 'quantity' | 'toLocationId', FormControl<string | null>>
>;

/** Chuyển hàng giữa các ô của một kho. Có hiệu lực ngay, không qua duyệt, không đổi tồn hay giá trị của kho. */
@Component({
  selector: 'mep-bin-transfer-form',
  imports: [ReactiveFormsModule, MepField, MepLineGrid, MepLookup, MepTextInput],
  providers: [BinPlaces, ItemUnitsStore],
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
        <mep-field class="mep-form-wide" label="Ghi chú" [control]="form.controls.note">
          <mep-text-input formControlName="note" [maxLength]="500" />
        </mep-field>
      </div>
      <h2>Hàng cần chuyển</h2>
      <mep-line-grid label="Hàng cần chuyển" [lines]="lines" [columns]="columns" [createLine]="newLine" />
      @if (linesError(); as text) {
        <p class="mep-form-error" role="alert">{{ text }}</p>
      }
      <p class="mep-form-hint">
        Chuyển xong có hiệu lực ngay, không cần người khác xác nhận. Chuyển nhầm thì chuyển ngược lại.
      </p>
      <div class="mep-form-actions">
        <button type="submit" class="mep-button" [disabled]="busy()">{{ busy() ? 'Đang chuyển…' : 'Chuyển ô' }}</button>
        <button type="button" class="mep-button mep-button-secondary" [disabled]="busy()" (click)="cancelled.emit()">
          Hủy bỏ
        </button>
      </div>
    </form>
  `,
})
export class BinTransferForm extends LinesForm {
  readonly submitted = output<BinTransferCreateRequest>();

  protected readonly lookups = inject(Lookups);
  private readonly units = inject(ItemUnitsStore);
  private readonly places = inject(BinPlaces);
  private readonly labels = inject(LabelStore);
  private readonly destroyRef = inject(DestroyRef);

  protected readonly resolveWarehouse = this.lookups.resolve('WAREHOUSE');
  protected readonly newLine = (): LineForm => this.line();
  protected readonly lines = new FormArray<LineForm>([]);
  protected readonly form = new FormGroup({
    warehouseId: new FormControl<string | null>(null, Validators.required),
    note: new FormControl<string | null>(null, trimmedLength(0, 500)),
    lines: this.lines,
  });

  protected readonly columns: readonly MepLineColumn[] = this.buildColumns();

  constructor() {
    super();
    this.lines.push(this.line());
    this.form.controls.warehouseId.valueChanges.pipe(takeUntilDestroyed()).subscribe(() => {
      for (const line of this.lines.controls) {
        line.controls.toLocationId.reset(null);
        this.loadPlaces(line);
      }
    });
  }

  protected isBlank({ value }: FormGroup): boolean {
    const line = value as LineForm['value'];
    return !line.itemId && !line.quantity;
  }

  protected submit(): void {
    for (const { controls } of this.lines.controls) {
      controls.toLocationId.updateValueAndValidity();
      if (
        controls.place.value !== null &&
        parsePlace(controls.place.value).locationId === controls.toLocationId.value
      ) {
        controls.toLocationId.setErrors({ server: 'Chọn ô khác với chỗ hàng đang nằm.' });
      }
    }
    if (!this.complete()) {
      return;
    }
    const { warehouseId, note } = this.form.getRawValue();
    this.submitted.emit({
      warehouseId: warehouseId ?? '',
      note: textOrNull(note),
      lines: this.lines.getRawValue().map(({ itemId, uomId, place, quantity, toLocationId }) => {
        const { locationId, lotNo } = parsePlace(place);
        return {
          itemId: itemId ?? '',
          uomId,
          lotNo,
          fromLocationId: locationId,
          toLocationId,
          quantity: quantity ?? '',
        };
      }),
    });
  }

  /** Ô đi và số lô nằm chung ở một ô chọn. */
  protected override fieldOf(field: string): string {
    return field.replace(/\.(fromLocationId|lotNo)$/, '.place');
  }

  private buildColumns(): readonly MepLineColumn[] {
    const [item, unit, quantity] = itemColumns(this.lookups, this.units);
    if (item === undefined || unit === undefined || quantity === undefined) {
      throw new Error('itemColumns phải có ba cột.');
    }
    return [
      item,
      {
        field: 'place',
        header: 'Đang ở',
        kind: 'select',
        required: true,
        width: '16rem',
        options: (line) => this.placeOptions(line as LineForm),
        warning: (line) => this.emptyWarning(line as LineForm),
      },
      { ...quantity, warning: (line) => this.quantityWarning(line as LineForm) },
      unit,
      {
        field: 'toLocationId',
        header: 'Chuyển sang ô',
        kind: 'lookup',
        width: '14rem',
        search: this.lookups.locations(() => this.form.controls.warehouseId.value),
        resolve: this.lookups.resolve('LOCATION'),
        warning: (line) => this.binHint(line as LineForm),
      },
    ];
  }

  private line(): LineForm {
    const form: LineForm = new FormGroup({
      itemId: new FormControl<string | null>(null, Validators.required),
      uomId: new FormControl<string | null>(null, Validators.required),
      place: new FormControl<string | null>(null, Validators.required),
      quantity: new FormControl<string | null>(null, [Validators.required, decimalRange('0.0001', MAX_NUMBER)]),
      toLocationId: new FormControl<string | null>(null),
    });
    this.units.follow(form.controls.itemId, form.controls.uomId);
    form.controls.itemId.valueChanges.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(() => this.loadPlaces(form));
    form.controls.place.valueChanges.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(() => this.followPlace(form));
    return form;
  }

  /** Tải các chỗ đang để; chỉ có một chỗ thì chọn luôn. */
  private loadPlaces({ controls }: LineForm): void {
    controls.place.reset(null);
    const warehouseId = this.form.controls.warehouseId.value;
    const itemId = controls.itemId.value;
    if (warehouseId === null || itemId === null) {
      return;
    }
    this.places
      .loadPlaces(warehouseId, itemId)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((found) => {
        for (const { locationId } of found) {
          if (locationId !== null) {
            this.labels.request('LOCATION', locationId);
          }
        }
        const [only] = found;
        const same = this.form.controls.warehouseId.value === warehouseId && controls.itemId.value === itemId;
        if (same && only !== undefined && found.length === 1 && controls.place.value === null) {
          controls.place.reset(placeKey(only));
        }
      });
  }

  /** Chọn chỗ thì điền cả số đang có ở đó (người dùng chưa gõ số), và hỏi ô nên cất. */
  private followPlace({ controls }: LineForm): void {
    const place = this.placeOf(controls);
    const warehouseId = this.form.controls.warehouseId.value;
    if (controls.quantity.pristine) {
      controls.quantity.reset(place?.quantity ?? null);
    }
    if (place !== undefined && warehouseId !== null) {
      this.places
        .loadBins(warehouseId, place.itemId, place.lotNo)
        .pipe(takeUntilDestroyed(this.destroyRef))
        .subscribe();
    }
  }

  private placeOf(controls: LineForm['controls']): StockLocationBalanceView | undefined {
    return this.places
      .placesOf(this.form.controls.warehouseId.value, controls.itemId.value)
      ?.find((place) => placeKey(place) === controls.place.value);
  }

  private placeOptions({ controls }: LineForm): readonly MepOption[] {
    const places = this.places.placesOf(this.form.controls.warehouseId.value, controls.itemId.value) ?? [];
    return places.map((place) => ({
      value: placeKey(place),
      label: [
        this.binName(place.locationId),
        ...(place.lotNo === null ? [] : [`lô ${place.lotNo}`]),
        ...(place.expiryDate === null ? [] : [`HSD ${formatViDate(place.expiryDate)}`]),
        `có ${formatQuantity(place.quantity)}`,
      ].join(' · '),
    }));
  }

  private binName(locationId: string | null): string {
    if (locationId === null) {
      return 'Chưa xếp ô';
    }
    return this.labels.label('LOCATION', locationId)()?.code ?? '…';
  }

  private emptyWarning({ controls }: LineForm): string | null {
    const { warehouseId } = this.form.controls;
    if (controls.itemId.value !== null && warehouseId.value === null) {
      return 'Chọn kho trước.';
    }
    return this.places.placesOf(warehouseId.value, controls.itemId.value)?.length === 0
      ? 'Kho không còn mặt hàng này.'
      : null;
  }

  private quantityWarning({ controls }: LineForm): string | null {
    const place = this.placeOf(controls);
    const { quantity, uomId } = controls;
    return place !== undefined &&
      quantity.value !== null &&
      uomId.value === place.baseUomId &&
      compare(quantity.value, place.quantity) > 0
      ? `Chỗ này chỉ có ${formatQuantity(place.quantity)}.`
      : null;
  }

  private binHint({ controls }: LineForm): string | null {
    const place = this.placeOf(controls);
    if (place === undefined || controls.toLocationId.value !== null) {
      return null;
    }
    const suggested = this.places.suggestion(
      this.form.controls.warehouseId.value,
      place.itemId,
      place.lotNo,
      place.locationId,
    );
    return suggested ?? (place.locationId === null ? null : 'Để trống là đưa về “chưa xếp ô”.');
  }
}
