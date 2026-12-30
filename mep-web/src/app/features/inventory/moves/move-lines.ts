import { DestroyRef, inject, Injectable, numberAttribute } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormArray, FormControl, FormGroup, Validators } from '@angular/forms';
import type { PickLineView, StockMoveLineRequest } from '@api/generated';
import { compare, multiply, sum } from '@shared/decimal/decimal';
import { formatQuantity } from '@shared/format';
import { decimalRange, textOrNull, trimmedLength } from '@shared/forms';
import { ItemUnitsStore } from '@shared/lookups';
import { distinctUntilChanged, of, switchMap } from 'rxjs';
import { isDeferred } from './move-types';
import { parsePlace, PickSpots, placeKey } from './pick-spots';

const FIELDS = [
  'sourceLineId',
  'itemId',
  'uomId',
  'remaining',
  'quantity',
  'rejectedQuantity',
  'inspectionNote',
  'lotNo',
  'manufacturedOn',
  'expiryDate',
  'locationId',
  'place',
  'toLocationId',
  'expenseAccountCode',
  'expenseOrgUnitId',
  'allocationMonths',
  'allocationStart',
  'allocationExpenseAccountCode',
] as const;
export type LineField = (typeof FIELDS)[number];
export type LineValue = Record<LineField, string | null>;
/**
 * Một dòng của mọi loại phiếu; mỗi loại chỉ hiện phần của nó. `remaining` để đối chiếu, không gửi đi. Ở phiếu xuất, chỗ lấy nằm ở `place`
 * còn `lotNo` là lô bắt buộc của dòng nguồn (hàng trả nhà cung cấp phải đúng lô đã nhận), thường là trống.
 */
export type MoveLineForm = FormGroup<Record<LineField, FormControl<string | null>>>;

const MAX = '999999999999999';

/**
 * Tạo dòng phiếu kho và điền sẵn chỗ lấy hàng. Cấp ở component của form.
 *
 * Chỗ người dùng đã chọn thì không bao giờ bị thay; chỉ dòng chưa chọn mới được điền chỗ nên lấy mà dòng khác chưa dùng.
 */
@Injectable()
export class MoveLines {
  private readonly spots = inject(PickSpots);
  private readonly units = inject(ItemUnitsStore);
  private readonly destroyRef = inject(DestroyRef);

  readonly lines = new FormArray<MoveLineForm>([]);
  /** Kho lấy hàng; `null` khi là phiếu nhập hoặc chưa chọn kho. */
  private warehouseId: string | null = null;

  create(value: Partial<LineValue> = {}): MoveLineForm {
    const form = new FormGroup(
      Object.fromEntries(
        FIELDS.map((field) => [field, new FormControl<string | null>(value[field] ?? null)]),
      ) as MoveLineForm['controls'],
    );
    const { quantity, rejectedQuantity, inspectionNote, lotNo } = form.controls;
    quantity.addValidators([Validators.required, decimalRange('0.0001', MAX)]);
    rejectedQuantity.addValidators(decimalRange('0', MAX));
    inspectionNote.addValidators(trimmedLength(0, 500));
    lotNo.addValidators(trimmedLength(0, 100));
    quantity.updateValueAndValidity({ emitEvent: false });
    return form;
  }

  /** Dòng của phiếu lập tay (chuyển kho, xuất dùng chung): chọn mặt hàng thì điền đơn vị cơ sở và chỗ nên lấy. */
  createManual(value: Partial<LineValue> = {}): MoveLineForm {
    const form = this.create(value);
    const { itemId, uomId } = form.controls;
    itemId.addValidators(Validators.required);
    uomId.addValidators(Validators.required);
    form.updateValueAndValidity({ emitEvent: false });
    if (itemId.value !== null) {
      this.units.load(itemId.value).pipe(takeUntilDestroyed(this.destroyRef)).subscribe();
      this.fillPlace(form);
    }
    itemId.valueChanges
      .pipe(
        distinctUntilChanged(),
        switchMap((id) => (id === null ? of(null) : this.units.load(id))),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe((units) => {
        uomId.reset(units?.baseUomId ?? null);
        form.controls.place.reset(null);
        this.fillPlace(form);
      });
    return form;
  }

  /** Đổi kho lấy hàng: chỗ lấy của kho cũ không còn đúng. */
  setWarehouse(warehouseId: string | null, keepPlaces = false): void {
    this.warehouseId = warehouseId;
    if (!keepPlaces) {
      for (const line of this.lines.controls) {
        line.controls.place.reset(null);
        this.fillPlace(line);
      }
    }
  }

  /** Các chỗ còn hàng cho một dòng. */
  spotsOf(line: MoveLineForm): readonly PickLineView[] | undefined {
    return this.spots.of(this.warehouseId, line.controls.itemId.value);
  }

  /** Tải các chỗ còn hàng; dòng chưa có chỗ thì điền chỗ đầu tiên chưa dòng nào dùng. */
  fillPlace(line: MoveLineForm): void {
    const warehouse = this.warehouseId;
    const item = line.controls.itemId.value;
    this.spots
      .load(warehouse, item)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((spots) => {
        const { place, itemId } = line.controls;
        // Người dùng đổi kho hoặc mặt hàng trong lúc chờ thì kết quả này không còn dùng được.
        if (place.value !== null || place.dirty || itemId.value !== item || this.warehouseId !== warehouse) {
          return;
        }
        const taken = new Set(
          this.lines.controls.filter((other) => other.value.itemId === item).map((other) => other.value.place),
        );
        const required = this.warehouseId === null ? null : line.controls.lotNo.value;
        const next = spots.find((spot) => !taken.has(placeKey(spot)) && (required === null || spot.lotNo === required));
        if (next !== undefined) {
          place.reset(placeKey(next));
        }
      });
  }

  /** Thêm một dòng cùng mặt hàng ngay dưới, để lấy từ lô khác hoặc cất vào ô khác; số lượng là phần chưa có trên phiếu. */
  split(row: number, requiredLot: string | null): void {
    const from = this.lines.at(row).getRawValue();
    const keep = {
      sourceLineId: from.sourceLineId,
      itemId: from.itemId,
      uomId: from.uomId,
      remaining: from.remaining,
      lotNo: requiredLot,
      expenseAccountCode: from.expenseAccountCode,
      expenseOrgUnitId: from.expenseOrgUnitId,
      allocationMonths: from.allocationMonths,
      allocationStart: from.allocationStart,
      allocationExpenseAccountCode: from.allocationExpenseAccountCode,
    };
    const left = from.sourceLineId === null ? null : this.leftOf(from.sourceLineId, from.remaining);
    const quantity = left !== null && compare(left, '0') > 0 ? left : null;
    const line =
      from.sourceLineId === null ? this.createManual({ ...keep, quantity }) : this.create({ ...keep, quantity });
    this.lines.insert(row + 1, line);
    this.lines.markAsDirty();
    this.fillPlace(line);
  }

  /** Phần của một dòng nguồn chưa có trên phiếu; âm là phiếu ghi quá. */
  leftOf(sourceLineId: string, remaining: string | null): string {
    const entered = this.lines.controls
      .filter(({ value }) => value.sourceLineId === sourceLineId)
      .flatMap(({ value }) => [value.quantity, value.rejectedQuantity])
      .filter((value): value is string => value !== null && value !== undefined);
    return sum([remaining ?? '0', multiply(sum(entered), '-1')]);
  }

  /** Nhắc khi lấy lô nhập sau mà lô phải lấy trước còn hàng. Chỉ nhắc, không chặn (TK-267). */
  lotWarning(line: MoveLineForm): string | null {
    const { place, itemId } = line.getRawValue();
    const spots = this.spotsOf(line) ?? [];
    const { lotNo } = parsePlace(place);
    if (lotNo === null || spots.length === 0) {
      return null;
    }
    if (!spots.some((spot) => spot.lotNo === lotNo)) {
      return 'Lô này không còn hàng để lấy, hoặc đã hết hạn dùng.';
    }
    const earlier = new Map<string, string>();
    for (const spot of spots) {
      if (spot.lotNo === lotNo) {
        break;
      }
      if (spot.lotNo !== null) {
        earlier.set(spot.lotNo, sum([earlier.get(spot.lotNo) ?? '0', spot.quantity]));
      }
    }
    const baseUomId = spots[0]?.uomId;
    for (const [lot, free] of earlier) {
      const using = this.lines.getRawValue().filter((l) => l.itemId === itemId && parsePlace(l.place).lotNo === lot);
      // Dòng theo đơn vị khác thì không quy đổi được ở đây: coi như đã lấy hết, thà không nhắc còn hơn nhắc sai.
      const known = using.every((l) => l.uomId === baseUomId);
      if (known && compare(sum(using.map((l) => l.quantity ?? '0')), free) < 0) {
        return `Nên lấy lô ${lot} trước, còn ${formatQuantity(free)}.`;
      }
    }
    return null;
  }

  /** Nhắc khi một dòng lấy nhiều hơn số đang có ở chỗ đã chọn. */
  quantityWarning(line: MoveLineForm): string | null {
    const { place, quantity, uomId } = line.getRawValue();
    const spot = (this.spotsOf(line) ?? []).find((one) => placeKey(one) === place);
    return spot !== undefined && quantity !== null && uomId === spot.uomId && compare(quantity, spot.quantity) > 0
      ? `Chỗ này chỉ còn ${formatQuantity(spot.quantity)}.`
      : null;
  }
}

/** Dòng người dùng chưa điền gì (thường là dòng cuối, do `Enter` thêm ra). */
export function isBlankLine({ value }: MoveLineForm): boolean {
  return !value.sourceLineId && !value.itemId && !value.quantity;
}

const EMPTY: Omit<StockMoveLineRequest, 'quantity'> = {
  allocationExpenseAccountCode: null,
  allocationMonths: null,
  allocationStart: null,
  amount: null,
  expenseAccountCode: null,
  expenseOrgUnitId: null,
  expiryDate: null,
  inspectionNote: null,
  itemId: null,
  locationId: null,
  lotNo: null,
  manufacturedOn: null,
  rejectedQuantity: null,
  sourceLineId: null,
  toLocationId: null,
  unitCost: null,
  uomId: null,
};

/** Dòng phiếu nhập từ nguồn: mặt hàng, đơn vị tính, đơn giá do nguồn quyết định nên không gửi. */
export function receiptRequest(line: MoveLineForm): StockMoveLineRequest {
  const value = line.getRawValue();
  return {
    ...EMPTY,
    sourceLineId: value.sourceLineId,
    quantity: value.quantity ?? '',
    rejectedQuantity: value.rejectedQuantity,
    inspectionNote: textOrNull(value.inspectionNote),
    lotNo: textOrNull(value.lotNo),
    manufacturedOn: value.manufacturedOn,
    expiryDate: value.expiryDate,
    locationId: value.locationId,
  };
}

/** Dòng phiếu xuất, theo đơn vị cơ sở khi lập từ nguồn. Mặt hàng chỉ gửi ở phiếu lập tay: ở phiếu từ nguồn thì nguồn quyết định. */
export function issueRequest(line: MoveLineForm): StockMoveLineRequest {
  const value = line.getRawValue();
  const deferred = isDeferred(value.expenseAccountCode);
  return {
    ...EMPTY,
    ...parsePlace(value.place),
    sourceLineId: value.sourceLineId,
    itemId: value.sourceLineId === null ? value.itemId : null,
    uomId: value.uomId,
    quantity: value.quantity ?? '',
    expenseAccountCode: value.expenseAccountCode,
    expenseOrgUnitId: value.expenseOrgUnitId,
    // Đổi từ 242 sang tài khoản chi phí thì lịch phân bổ đã nhập không còn nghĩa.
    allocationMonths: deferred && value.allocationMonths !== null ? numberAttribute(value.allocationMonths) : null,
    allocationStart: deferred ? value.allocationStart : null,
    allocationExpenseAccountCode: deferred ? value.allocationExpenseAccountCode : null,
  };
}

export function transferRequest(line: MoveLineForm): StockMoveLineRequest {
  const value = line.getRawValue();
  return {
    ...EMPTY,
    ...parsePlace(value.place),
    itemId: value.itemId,
    uomId: value.uomId,
    quantity: value.quantity ?? '',
    toLocationId: value.toLocationId,
  };
}
