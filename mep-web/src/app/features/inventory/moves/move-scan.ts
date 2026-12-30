import { computed, inject, Injectable, signal } from '@angular/core';
import type {
  ItemView,
  PickLineView,
  ScanMatch,
  StockMoveSourceDraftView,
  StockMoveSourceLineView,
} from '@api/generated';
import { compare, sum } from '@shared/decimal/decimal';
import { formatQuantity } from '@shared/format';
import { catchError, forkJoin, map, Observable, of } from 'rxjs';
import { accepted, refused, ScanAnswer, scanName } from '../common/scan-box';
import { convert, Factors, UnitFactors } from '../common/unit-factors';
import { isBlankLine, LineValue, MoveLineForm, MoveLines } from './move-lines';
import { PickSpots, placeKey } from './pick-spots';

/** Phần của form phiếu kho mà việc quét cần. */
export interface MoveScanForm {
  readonly draft: StockMoveSourceDraftView | null;
  /** Sửa phiếu đã lưu: số trên phiếu là số đã đếm, không phải số điền sẵn. */
  readonly saved: boolean;
  readonly warehouseId: string | null;
  readonly toWarehouseId: string | null;
  /** Vì sao phiếu lập tay không nhận mặt hàng này; `null` là nhận. Cùng luật với ô chọn mặt hàng và hộp dán. */
  refuse(item: ItemView): string | null;
  /** Thêm một dòng của chứng từ nguồn. */
  addSource(source: StockMoveSourceLineView, value: Partial<LineValue>): MoveLineForm;
  /** Thêm một dòng của phiếu lập tay. */
  addManual(value: Partial<LineValue>): MoveLineForm;
}

interface Bin {
  id: string;
  name: string;
}

/**
 * Đưa mã vừa quét vào phiếu kho. Cấp ở component của form.
 *
 * Mỗi lần quét là một đơn vị tính của mã đó. Phiếu mới lập từ đơn được điền sẵn cả phần còn lại; lần quét hàng đầu tiên bỏ các số điền sẵn
 * chưa ai sửa để phiếu chỉ ghi số đã đếm, và phần chưa quét hiện ở "Chưa có trên phiếu này". Quét tem ô thì các lần quét sau lấy ở ô đó
 * (phiếu nhập: cất vào ô đó); phiếu chuyển kho nhận cả ô của kho đi lẫn ô của kho đến.
 */
@Injectable()
export class MoveScan {
  private readonly moveLines = inject(MoveLines);
  private readonly spots = inject(PickSpots);
  private readonly factors = inject(UnitFactors);

  private readonly bin = signal<Bin | null>(null);
  private readonly toBin = signal<Bin | null>(null);
  private counting = false;

  /** Các ô đang dùng, dạng chữ. */
  readonly place = computed(() => {
    const names = [this.bin(), this.toBin()].flatMap((bin) => bin?.name ?? []);
    return names.length === 0 ? null : names.join(' → ');
  });

  clearPlace(): void {
    this.bin.set(null);
    this.toBin.set(null);
  }

  /** Form vừa nạp phiếu khác, hoặc đổi kho. */
  reset(): void {
    this.clearPlace();
    this.counting = false;
  }

  /** Mã có thể thuộc phiếu này: phiếu từ đơn chỉ nhận hàng của đơn, ô phải thuộc kho của phiếu. */
  fits(form: MoveScanForm, { kind, itemId, warehouseId }: ScanMatch): boolean {
    return kind === 'LOCATION'
      ? warehouseId === form.warehouseId || warehouseId === form.toWarehouseId
      : form.draft === null || form.draft.lines.some((line) => line.itemId === itemId);
  }

  take(form: MoveScanForm, match: ScanMatch): ScanAnswer | Observable<ScanAnswer> {
    if (match.kind === 'LOCATION') {
      return this.takeBin(form, match);
    }
    if (match.itemId === null || match.uomId === null) {
      return refused('Mã này không chỉ ra mặt hàng nào.');
    }
    if (form.warehouseId === null) {
      return refused('Chọn kho trước rồi quét lại.');
    }
    if (!this.fits(form, match)) {
      return refused(`${scanName(match)} không có trong phần còn lại của đơn.`);
    }
    const receiving = form.draft?.direction === 'RECEIPT';
    return forkJoin([
      this.factors.known(match.itemId),
      receiving ? of([]) : this.spots.load(form.warehouseId, match.itemId),
    ]).pipe(
      map(([{ item, factors }, spots]) => {
        const { draft } = form;
        if (draft === null) {
          const problem = form.refuse(item);
          if (problem !== null) {
            return refused(`${scanName(match)}: ${problem}`);
          }
          return this.scanManual(form, match, factors, spots);
        }
        this.startCounting(form);
        const sources = draft.lines.filter(({ itemId }) => itemId === match.itemId);
        return receiving
          ? this.scanReceipt(form, match, factors, sources)
          : this.scanIssue(form, match, factors, sources, spots);
      }),
      catchError(() => of(refused(`Chưa tra được đơn vị tính của ${scanName(match)}. Quét lại.`))),
    );
  }

  private takeBin(form: MoveScanForm, match: ScanMatch): ScanAnswer {
    const { active, locationId, locationCode, warehouseId, warehouseCode } = match;
    if (locationId === null || !active) {
      return refused(`${scanName(match)} đã ngừng dùng.`);
    }
    const bin = { id: locationId, name: `Ô ${locationCode ?? ''}` };
    if (warehouseId === form.warehouseId) {
      this.bin.set(bin);
      return accepted(
        `Các lần quét sau ${form.draft?.direction === 'RECEIPT' ? 'cất vào' : 'lấy ở'} ô ${locationCode ?? ''}.`,
      );
    }
    if (form.toWarehouseId !== null && warehouseId === form.toWarehouseId) {
      this.toBin.set(bin);
      return accepted(`Các lần quét sau cất vào ô ${locationCode ?? ''} của kho đến.`);
    }
    return refused(`Ô ${locationCode ?? ''} thuộc kho ${warehouseCode ?? ''}, không phải kho của phiếu.`);
  }

  private startCounting({ saved }: MoveScanForm): void {
    if (this.counting || saved) {
      return;
    }
    this.counting = true;
    const { lines } = this.moveLines;
    for (let row = lines.length - 1; row >= 0; row--) {
      if (lines.at(row).controls.quantity.pristine) {
        lines.removeAt(row);
      }
    }
  }

  private scanReceipt(
    form: MoveScanForm,
    match: ScanMatch,
    factors: Factors,
    sources: readonly StockMoveSourceLineView[],
  ): ScanAnswer {
    if (sources.some(({ tracking, lotNo }) => tracking === 'SERIAL' && lotNo === null)) {
      return refused(`${scanName(match)} theo dõi theo serial: quét từng số vào khung “Số serial” của mặt hàng.`);
    }
    const found = this.roomFor(match, factors, sources, (source) => [source.uomId, source.quantity]);
    if ('ok' in found) {
      return found;
    }
    const { source, step } = found;
    const bin = this.bin();
    const line = this.moveLines.lines.controls
      .filter(
        ({ value }) =>
          value.sourceLineId === source.sourceLineId &&
          (match.lotNo === null || value.lotNo === match.lotNo) &&
          (bin === null || value.locationId === bin.id),
      )
      .at(-1);
    const target =
      line ??
      form.addSource(source, {
        lotNo: match.lotNo ?? source.lotNo,
        expiryDate: match.expiryDate,
        locationId: bin?.id ?? source.locationId,
      });
    return this.count(target, step, match);
  }

  private scanIssue(
    form: MoveScanForm,
    match: ScanMatch,
    factors: Factors,
    sources: readonly StockMoveSourceLineView[],
    spots: readonly PickLineView[],
  ): ScanAnswer {
    const usable = match.lotNo === null ? sources : sources.filter((s) => s.lotNo === null || s.lotNo === match.lotNo);
    if (usable.length === 0) {
      return refused(`Phiếu phải lấy đúng lô ${sources[0]?.lotNo ?? ''}, không phải lô ${match.lotNo ?? ''}.`);
    }
    const found = this.roomFor(match, factors, usable, (source) => [source.baseUomId, source.baseQuantity]);
    if ('ok' in found) {
      return found;
    }
    const { source, step } = found;
    const spot = this.spotFor(match, match.lotNo ?? source.lotNo, step, spots, factors);
    if ('ok' in spot) {
      return spot;
    }
    const place = placeKey(spot);
    const line = this.moveLines.lines.controls.find(
      ({ value }) => value.sourceLineId === source.sourceLineId && value.place === place,
    );
    return this.count(line ?? form.addSource(source, { place }), step, match);
  }

  private scanManual(
    form: MoveScanForm,
    match: ScanMatch,
    factors: Factors,
    spots: readonly PickLineView[],
  ): ScanAnswer {
    const { itemId, uomId } = match;
    const base = spots[0]?.uomId;
    const step = base === undefined || uomId === null ? null : convert(factors, '1', uomId, base);
    if (step === null) {
      return refused(`Kho không còn ${scanName(match)} để lấy.`);
    }
    const spot = this.spotFor(match, match.lotNo, step, spots, factors);
    if ('ok' in spot) {
      return spot;
    }
    const place = placeKey(spot);
    const toLocationId = this.toBin()?.id ?? null;
    const { lines } = this.moveLines;
    const line = lines.controls.find(
      ({ value }) =>
        value.itemId === itemId &&
        value.uomId === uomId &&
        value.place === place &&
        (toLocationId === null || value.toLocationId === toLocationId),
    );
    if (line !== undefined) {
      return this.count(line, '1', match);
    }
    for (let row = lines.length - 1; row >= 0; row--) {
      if (isBlankLine(lines.at(row))) {
        lines.removeAt(row);
      }
    }
    return this.count(form.addManual({ itemId, uomId, place, toLocationId }), '1', match);
  }

  /** Dòng nguồn đầu tiên còn chỗ cho một đơn vị vừa quét, và số đó tính theo đơn vị của dòng. */
  private roomFor(
    match: ScanMatch,
    factors: Factors,
    sources: readonly StockMoveSourceLineView[],
    measure: (source: StockMoveSourceLineView) => [uomId: string, remaining: string],
  ): { source: StockMoveSourceLineView; step: string } | ScanAnswer {
    let exact = false;
    for (const source of sources) {
      const [uomId, remaining] = measure(source);
      const step = convert(factors, '1', match.uomId ?? '', uomId);
      exact ||= step !== null;
      if (step !== null && compare(this.moveLines.leftOf(source.sourceLineId, remaining), step) >= 0) {
        return { source, step };
      }
    }
    return refused(
      exact
        ? `${scanName(match)}: đã đủ số còn lại của đơn.`
        : `Đơn tính ${scanName(match)} theo đơn vị khác, không cộng được một ${match.uomName ?? 'đơn vị'}. Nhập số bằng tay.`,
    );
  }

  /** Chỗ nên lấy đầu tiên còn đủ hàng, trong ô và lô vừa quét. `step` theo đơn vị cơ sở. */
  private spotFor(
    match: ScanMatch,
    lotNo: string | null,
    step: string,
    spots: readonly PickLineView[],
    factors: Factors,
  ): PickLineView | ScanAnswer {
    const bin = this.bin();
    const here = spots.filter(
      (spot) => (bin === null || spot.locationId === bin.id) && (lotNo === null || spot.lotNo === lotNo),
    );
    if (here.length === 0) {
      return refused(`${bin?.name ?? 'Kho'} không còn ${scanName(match)} để lấy.`);
    }
    return (
      here.find((spot) => compare(sum([this.usedAt(spot, factors), step]), spot.quantity) <= 0) ??
      refused(
        `${scanName(match)}: đã lấy hết ${formatQuantity(sum(here.map(({ quantity }) => quantity)))} ở ${bin === null ? 'kho này' : `ô này`}.`,
      )
    );
  }

  /** Phần của một chỗ đã nằm trên phiếu, theo đơn vị cơ sở. */
  private usedAt(spot: PickLineView, factors: Factors): string {
    const place = placeKey(spot);
    return sum(
      this.moveLines.lines.controls.flatMap(({ value }) =>
        value.itemId === spot.itemId && value.place === place && value.quantity && value.uomId
          ? (convert(factors, value.quantity, value.uomId, spot.uomId) ?? value.quantity)
          : [],
      ),
    );
  }

  private count({ controls }: MoveLineForm, step: string, match: ScanMatch): ScanAnswer {
    const total = sum([controls.quantity.value ?? '0', step]);
    controls.quantity.setValue(total);
    controls.quantity.markAsDirty();
    return accepted(`${scanName(match)}: ${formatQuantity(total)}.`);
  }
}
