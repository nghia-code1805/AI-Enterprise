import { ChangeDetectionStrategy, Component, DestroyRef, inject, output, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormArray, FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import type { BinTransferCreateRequest, ScanMatch, StockLocationBalanceView } from '@api/generated';
import { itemColumns, MAX_NUMBER } from '@core/documents';
import { LinesForm } from '@core/forms';
import { compare, sum } from '@shared/decimal/decimal';
import { formatQuantity, formatViDate } from '@shared/format';
import { decimalRange, textOrNull, trimmedLength } from '@shared/forms';
import { LabelStore } from '@shared/labels';
import { ItemUnitsStore, Lookups } from '@shared/lookups';
import { MepField, MepLineColumn, MepLineGrid, MepLookup, MepOption, MepTextInput } from '@ui';
import { forkJoin, map, Observable } from 'rxjs';
import { accepted, refused, ScanAnswer, ScanBox, scanName } from '../common/scan-box';
import { parsePlace, placeKey } from '../moves/pick-spots';
import { BinPlaces } from './bin-places';

type LineForm = FormGroup<
  Record<'itemId' | 'uomId' | 'place' | 'quantity' | 'toLocationId', FormControl<string | null>>
>;

/** Chuyển hàng giữa các ô của một kho. Có hiệu lực ngay, không qua duyệt, không đổi tồn hay giá trị của kho. */
@Component({
  selector: 'mep-bin-transfer-form',
  imports: [ReactiveFormsModule, MepField, MepLineGrid, MepLookup, MepTextInput, ScanBox],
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
      <mep-scan-box
        hint="Quét tem của ô sẽ cất hàng trước, rồi quét hàng hoặc lô."
        [take]="scanned"
        [fits]="scanFits"
        [place]="bin()?.name ?? null"
        (placeCleared)="bin.set(null)"
      />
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
  /** Ô mà các lần quét sau cất vào. */
  protected readonly bin = signal<{ id: string; name: string } | null>(null);

  constructor() {
    super();
    this.lines.push(this.line());
    this.form.controls.warehouseId.valueChanges.pipe(takeUntilDestroyed()).subscribe(() => {
      this.bin.set(null);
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

  /**
   * Quét tem ô là chọn nơi cất cho các lần quét sau (chưa chọn kho thì chọn luôn kho của ô); quét hàng, lô thì cộng một đơn vị. Hàng nằm ở
   * nhiều chỗ thì người dùng tự chọn "Đang ở".
   */
  protected readonly scanned = (match: ScanMatch): ScanAnswer | Observable<ScanAnswer> => {
    const { warehouseId } = this.form.controls;
    const { itemId, uomId, locationId } = match;
    if (match.kind === 'LOCATION') {
      return this.takeBin(match, locationId);
    }
    if (itemId === null || uomId === null) {
      return refused('Mã này không chỉ ra mặt hàng nào.');
    }
    if (warehouseId.value === null) {
      return refused('Quét tem ô hoặc chọn kho trước.');
    }
    // Tra xong chỗ để và đơn vị tính rồi mới thêm dòng: các ô tự điền theo mặt hàng chạy ngay, không đè lên số vừa quét.
    return forkJoin([this.places.loadPlaces(warehouseId.value, itemId), this.units.load(itemId)]).pipe(
      map(([places]) => this.addScanned(match, itemId, uomId, places)),
    );
  };
  protected readonly scanFits = ({ kind, warehouseId }: ScanMatch): boolean => {
    const chosen = this.form.controls.warehouseId.value;
    return kind !== 'LOCATION' || chosen === null || chosen === warehouseId;
  };

  private takeBin(match: ScanMatch, locationId: string | null): ScanAnswer {
    const { warehouseId } = this.form.controls;
    const code = match.locationCode ?? '';
    if (locationId === null || !match.active) {
      return refused(`Ô ${code} đã ngừng dùng.`);
    }
    if (warehouseId.value === null) {
      warehouseId.setValue(match.warehouseId);
      warehouseId.markAsDirty();
    } else if (warehouseId.value !== match.warehouseId) {
      return refused(`Ô ${code} thuộc kho ${match.warehouseCode ?? ''}, không phải kho đang chuyển.`);
    }
    this.bin.set({ id: locationId, name: `Cất vào ô ${code}` });
    return accepted(`Các lần quét sau cất vào ô ${code}.`);
  }

  private addScanned(
    match: ScanMatch,
    itemId: string,
    uomId: string,
    places: readonly StockLocationBalanceView[],
  ): ScanAnswer {
    const bin = this.bin()?.id ?? null;
    const from = places.filter(
      (place) => place.locationId !== bin && (match.lotNo === null || place.lotNo === match.lotNo),
    );
    const [only] = from;
    if (only === undefined) {
      return refused(`Kho không có ${scanName(match)} ở ô khác để chuyển.`);
    }
    let line = this.lines.controls.find(
      ({ value }) =>
        value.itemId === itemId &&
        value.uomId === uomId &&
        value.toLocationId === bin &&
        (match.lotNo === null || parsePlace(value.place ?? null).lotNo === match.lotNo),
    );
    if (line === undefined) {
      line = this.line();
      const { controls } = line;
      // Đánh dấu trước: chọn chỗ để thì ô số lượng chưa ai sửa sẽ bị điền cả số đang có.
      controls.quantity.markAsDirty();
      controls.itemId.setValue(itemId);
      controls.uomId.setValue(uomId);
      controls.toLocationId.setValue(bin);
      controls.place.setValue(from.length === 1 ? placeKey(only) : null);
      for (let row = this.lines.length - 1; row >= 0; row--) {
        if (this.isBlank(this.lines.at(row))) {
          this.lines.removeAt(row);
        }
      }
      this.lines.push(line);
      this.lines.markAsDirty();
    }
    const { quantity, place } = line.controls;
    quantity.setValue(sum([quantity.value ?? '0', '1']));
    return accepted(
      `${scanName(match)}: ${formatQuantity(quantity.value ?? '0')}.${place.value === null ? ' Chọn hàng đang ở chỗ nào.' : ''}`,
    );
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
