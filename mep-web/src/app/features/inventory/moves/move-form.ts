import {
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  effect,
  ElementRef,
  inject,
  Injector,
  input,
  output,
  signal,
  untracked,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import type {
  PickDemandView,
  PickLineView,
  StockMoveDetailView,
  StockMoveLineRequest,
  StockMoveLineView,
  StockMoveSourceDraftView,
  ItemView,
  ScanMatch,
  StockMoveSourceLineView,
} from '@api/generated';
import { PASTE_QUANTITY } from '@core/documents';
import { ApiError, applyFieldErrors } from '@core/errors';
import { focusFirstError, UnsavedChanges } from '@core/forms';
import { SessionStore } from '@core/session';
import { vietnamToday } from '@shared/dates';
import { compare } from '@shared/decimal/decimal';
import { formatQuantity } from '@shared/format';
import { textOrNull, trimmedLength } from '@shared/forms';
import { LabelStore } from '@shared/labels';
import { ItemUnitsStore, Lookups } from '@shared/lookups';
import type { Observable } from 'rxjs';
import {
  MepDateInput,
  MepField,
  MepLineColumn,
  MepLineGrid,
  MepLookup,
  MepOption,
  MepPastedLine,
  MepPasteLines,
  MepQuantity,
  MepRef,
  MepRowAction,
  MepTextInput,
} from '@ui';
import { ScanAnswer, ScanBox } from '../common/scan-box';
import { UnitFactors } from '../common/unit-factors';
import {
  isBlankLine,
  issueRequest,
  LineValue,
  MoveLineForm,
  MoveLines,
  receiptRequest,
  transferRequest,
} from './move-lines';
import { checkExpenses, DeferredLines } from './deferred-lines';
import { isDeferred, isInspected, ManualMoveType } from './move-types';
import { parsePlace, PickSpots, placeKey, spotOption } from './pick-spots';
import { MoveScan, MoveScanForm } from './move-scan';
import { SerialEntry } from './serial-entry';

/** Lõi nhận tối đa chừng này dòng mỗi phiếu. */
const MAX_LINES = 500;

/** Nội dung form; trang đổi thành thân của lập tay, lập từ nguồn hoặc sửa. */
export interface MoveFormValue {
  docDate: string;
  note: string | null;
  warehouseId: string | null;
  toWarehouseId: string | null;
  lines: StockMoveLineRequest[];
}

const itemColumn: MepLineColumn = { field: 'itemId', header: 'Mặt hàng', kind: 'ref', refKind: 'ITEM' };
const unitColumn: MepLineColumn = { field: 'uomId', header: 'ĐVT', kind: 'ref', refKind: 'UOM', show: 'name' };
const remainingColumn: MepLineColumn = {
  field: 'remaining',
  header: 'Còn lại',
  kind: 'display',
  numeric: true,
  width: '6rem',
  text: ({ remaining }) => (typeof remaining === 'string' ? formatQuantity(remaining) : '—'),
};

/**
 * Form của phiếu kho, dùng cho lập mới và sửa bản nháp: phiếu nhập, phiếu xuất theo chứng từ nguồn (`draft`), và phiếu chuyển kho, phiếu
 * xuất dùng chung lập tay (`draft` là `null`). Phiếu theo nguồn chỉ có mặt hàng của nguồn: không thêm được hàng lạ, bỏ bớt dòng thì được.
 */
@Component({
  selector: 'mep-move-form',
  imports: [
    ReactiveFormsModule,
    DeferredLines,
    MepDateInput,
    MepField,
    MepLineGrid,
    MepLookup,
    MepPasteLines,
    MepQuantity,
    MepRef,
    MepTextInput,
    ScanBox,
    SerialEntry,
  ],
  providers: [ItemUnitsStore, PickSpots, MoveLines, UnitFactors, MoveScan],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <form [formGroup]="form" novalidate (ngSubmit)="submit()">
      <div class="mep-form-grid">
        @if (draft() === null) {
          <mep-field
            [label]="direction() === 'TRANSFER' ? 'Kho đi' : 'Kho xuất'"
            required
            [control]="form.controls.warehouseId"
          >
            <mep-lookup
              formControlName="warehouseId"
              placeholder="Gõ mã hoặc tên kho"
              [search]="lookups.warehouses"
              [resolve]="resolveWarehouse"
            />
          </mep-field>
        }
        @if (direction() === 'TRANSFER') {
          <mep-field label="Kho đến" required [control]="form.controls.toWarehouseId">
            <mep-lookup
              formControlName="toWarehouseId"
              placeholder="Gõ mã hoặc tên kho"
              [search]="lookups.warehouses"
              [resolve]="resolveWarehouse"
            />
          </mep-field>
        }
        <mep-field label="Ngày phiếu" required [control]="form.controls.docDate">
          <mep-date-input formControlName="docDate" />
        </mep-field>
        <mep-field
          class="mep-form-wide"
          label="Ghi chú"
          [control]="form.controls.note"
          [hint]="draft() === null ? undefined : 'Để trống thì hệ thống ghi theo số của chứng từ nguồn.'"
        >
          <mep-text-input formControlName="note" [maxLength]="500" />
        </mep-field>
      </div>
      <h2>Hàng {{ direction() === 'RECEIPT' ? 'nhập' : direction() === 'ISSUE' ? 'xuất' : 'chuyển' }}</h2>
      <mep-scan-box
        [take]="scanned"
        [fits]="scanFits"
        [place]="scan.place()"
        [hint]="
          draft() !== null && move() === null
            ? 'Lần quét hàng đầu tiên bỏ các số điền sẵn, phiếu chỉ ghi số đã quét.'
            : 'Mỗi lần quét cộng thêm một đơn vị tính của mã đó.'
        "
        (placeCleared)="scan.clearPlace()"
      />
      @if (picking()) {
        <p role="status">Đang tìm lô và ô nên lấy…</p>
      }
      @if (pickFailed()) {
        <p class="mep-note" role="alert">Chưa lấy được gợi ý lô và ô. Bạn vẫn lập được phiếu, tự chọn chỗ lấy hàng.</p>
      }
      @if (shortages().length > 0) {
        <div class="mep-note" data-testid="move-shortages">
          Kho không đủ hàng cho phần còn lại của đơn:
          <ul>
            @for (item of shortages(); track $index) {
              <li>
                <mep-ref kind="ITEM" [id]="item.itemId" />: cần <mep-quantity [value]="item.required" />, thiếu
                <mep-quantity [value]="item.shortage" />
                @if (isPositive(item.expiredQuantity)) {
                  (có <mep-quantity [value]="item.expiredQuantity" /> đã hết hạn dùng)
                }
              </li>
            }
          </ul>
        </div>
      }
      @for (entry of serialEntries(); track entry.line.sourceLineId) {
        <mep-serial-entry
          [line]="entry.line"
          [left]="entry.left"
          [used]="entry.used"
          (added)="addSerials(entry.line, $event)"
        />
      }
      @if (draft() === null) {
        <mep-paste-lines [columns]="pasteColumns" [max]="maxLines" [refuse]="refuseItem()" (added)="paste($event)" />
      }
      <mep-line-grid
        label="Hàng của phiếu"
        [lines]="lines"
        [columns]="columns()"
        [createLine]="newLine"
        [canAdd]="draft() === null"
        [rowAction]="splitAction"
        (acted)="split($event)"
      />
      @if (moveType() === 'OVERHEAD') {
        <mep-deferred-lines [lines]="deferredLines()" [docDate]="docDate()" />
      }
      @if (linesError(); as text) {
        <p class="mep-move-error" role="alert">{{ text }}</p>
      }
      @if (missing().length > 0) {
        <div class="mep-note" data-testid="move-missing">
          Chưa có trên phiếu này:
          <ul>
            @for (line of missing(); track line.sourceLineId) {
              <li>
                <mep-ref kind="ITEM" [id]="line.itemId" />, còn <mep-quantity [value]="remainingOf(line)" />&ngsp;
                <mep-ref kind="UOM" show="name" [id]="unitOf(line)" />
                <button type="button" class="mep-link-button" (click)="restore(line)">Thêm lại</button>
              </li>
            }
          </ul>
        </div>
      }
      @if (moveType() === 'OVERHEAD') {
        <p class="mep-move-hint">
          Chỉ xuất dùng chung được nguyên vật liệu và công cụ dụng cụ.
          @if (draft() === null) {
            Công cụ dùng nhiều tháng thì chọn tài khoản 242 rồi khai lịch phân bổ.
          } @else {
            Để trống tài khoản và bộ phận thì ghi theo chứng từ nguồn.
          }
        </p>
      }
      <p class="mep-move-hint">
        Một mặt hàng nằm ở nhiều lô hoặc nhiều ô thì bấm nút tách dòng ở cuối dòng. <kbd>Enter</kbd> xuống dòng,
        <kbd>Ctrl</kbd>+<kbd>Delete</kbd> xóa dòng, <kbd>Esc</kbd> trả ô về số cũ.
      </p>
      <div class="mep-form-actions">
        <button type="submit" class="mep-button" [disabled]="busy() || picking()">
          {{ busy() ? 'Đang lưu…' : 'Lưu nháp' }}
        </button>
        <button type="button" class="mep-button mep-button-secondary" [disabled]="busy()" (click)="cancelled.emit()">
          Hủy bỏ
        </button>
      </div>
    </form>
  `,
  styles: `
    ul {
      margin: 0.25rem 0 0;
    }
    .mep-move-hint {
      color: var(--p-text-muted-color, #64748b);
      font-size: 0.875rem;
    }
    .mep-move-error {
      color: var(--p-red-600, #dc2626);
    }
  `,
})
export class MoveForm {
  /** Phần còn lại của chứng từ nguồn; `null` là phiếu lập tay. */
  readonly draft = input<StockMoveSourceDraftView | null>(null);
  /** Loại của phiếu lập tay. */
  readonly manualType = input<ManualMoveType>('TRANSFER');
  /** Phiếu nháp đang sửa; `null` là lập mới. */
  readonly move = input<StockMoveDetailView | null>(null);
  readonly busy = input(false);
  /** Lỗi của lần lưu gần nhất, để đưa vào từng ô. */
  readonly error = input<ApiError | null>(null);

  readonly submitted = output<MoveFormValue>();
  readonly cancelled = output();

  protected readonly lookups = inject(Lookups);
  private readonly units = inject(ItemUnitsStore);
  private readonly spots = inject(PickSpots);
  private readonly moveLines = inject(MoveLines);
  protected readonly scan = inject(MoveScan);
  private readonly labels = inject(LabelStore);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef).nativeElement;
  private readonly injector = inject(Injector);
  private readonly destroyRef = inject(DestroyRef);

  protected readonly resolveWarehouse = this.lookups.resolve('WAREHOUSE');
  private readonly canSeeLocations = inject(SessionStore).can('masterdata.location:read');
  private readonly resolveLocation = this.lookups.resolve('LOCATION');
  protected readonly splitAction: MepRowAction = { label: 'Tách dòng', icon: 'pi pi-clone' };
  /** Dòng mới của phiếu xuất dùng chung theo tài khoản, bộ phận của dòng trên: một phiếu thường xuất cho một nơi. */
  protected readonly newLine = (): MoveLineForm => {
    const last = this.lines.controls.at(-1)?.getRawValue();
    return this.moveLines.createManual({
      expenseAccountCode: last?.expenseAccountCode ?? null,
      expenseOrgUnitId: last?.expenseOrgUnitId ?? null,
    });
  };

  protected readonly maxLines = MAX_LINES;
  protected readonly pasteColumns = [PASTE_QUANTITY];
  /** Mặt hàng phiếu này không nhận, để báo ngay ở bản xem trước khi dán. */
  protected readonly refuseItem = computed(() =>
    this.moveType() === 'OVERHEAD'
      ? ({ accountingGroup }: ItemView): string | null =>
          accountingGroup === 'RAW_MATERIAL' || accountingGroup === 'TOOLS'
            ? null
            : 'Chỉ xuất dùng chung được nguyên vật liệu và công cụ dụng cụ.'
      : ({ itemType }: ItemView): string | null =>
          itemType === 'SERVICE' ? 'Đây là dịch vụ, không có tồn kho.' : null,
  );

  protected readonly lines = this.moveLines.lines;
  protected readonly form = new FormGroup({
    warehouseId: new FormControl<string | null>(null, Validators.required),
    toWarehouseId: new FormControl<string | null>(null, Validators.required),
    docDate: new FormControl<string | null>(null, Validators.required),
    note: new FormControl<string | null>(null, trimmedLength(0, 500)),
    lines: this.lines,
  });

  protected readonly moveType = computed(() => this.draft()?.moveType ?? this.manualType());
  protected readonly direction = computed(
    () => this.draft()?.direction ?? (this.manualType() === 'OVERHEAD' ? 'ISSUE' : 'TRANSFER'),
  );
  protected readonly picking = signal(false);
  protected readonly pickFailed = signal(false);
  protected readonly shortages = signal<readonly PickDemandView[]>([]);
  protected readonly linesError = signal<string | null>(null);
  /** Nhịp theo form: form không phải tín hiệu. */
  private readonly tick = signal(0);

  private readonly sourceLines = computed(
    () => new Map((this.draft()?.lines ?? []).map((line) => [line.sourceLineId, line])),
  );

  protected readonly deferredLines = computed(() => {
    this.tick();
    return this.lines.controls.filter(({ value }) => isDeferred(value.expenseAccountCode));
  });
  protected readonly docDate = computed(() => {
    this.tick();
    return this.form.controls.docDate.value;
  });

  /** Dòng nguồn chưa có dòng nào trên phiếu. Mặt hàng theo serial của phiếu nhập có khung nhập riêng. */
  protected readonly missing = computed(() => {
    this.tick();
    const present = new Set(this.lines.controls.map(({ value }) => value.sourceLineId));
    return this.picking()
      ? []
      : (this.draft()?.lines ?? []).filter((line) => !present.has(line.sourceLineId) && !this.entersSerials(line));
  });

  protected readonly serialEntries = computed(() => {
    this.tick();
    return (this.draft()?.lines ?? [])
      .filter((line) => this.entersSerials(line))
      .map((line) => ({
        line,
        left: this.moveLines.leftOf(line.sourceLineId, line.quantity),
        used: this.lines.controls
          .filter(({ value }) => value.itemId === line.itemId)
          .flatMap(({ value }) => value.lotNo ?? []),
      }))
      .filter(({ left }) => this.isPositive(left));
  });

  protected readonly columns = computed<readonly MepLineColumn[]>(() => {
    const direction = this.direction();
    if (direction === 'RECEIPT') {
      return this.receiptColumns();
    }
    const quantity: MepLineColumn = {
      field: 'quantity',
      header: 'Số lượng',
      kind: 'decimal',
      decimal: 'quantity',
      required: true,
      width: '8rem',
      warning: (line) => this.moveLines.quantityWarning(line as MoveLineForm),
    };
    const place: MepLineColumn = {
      field: 'place',
      header: 'Lấy ở lô, ô',
      kind: 'select',
      width: '20rem',
      options: (line) => this.placeOptions(line as MoveLineForm),
      // Trả hàng nhà cung cấp phải đúng lô đã nhận: thứ tự nên lấy không áp dụng.
      warning: (line) =>
        this.draft()?.moveType === 'PURCHASE_RETURN' ? null : this.moveLines.lotWarning(line as MoveLineForm),
    };
    const overhead = this.moveType() === 'OVERHEAD';
    if (this.draft() !== null) {
      return [
        itemColumn,
        unitColumn,
        remainingColumn,
        place,
        quantity,
        ...(overhead ? this.expenseColumns(false) : []),
      ];
    }
    const manual: readonly MepLineColumn[] = [
      {
        field: 'itemId',
        header: 'Mặt hàng',
        kind: 'lookup',
        required: true,
        refKind: 'ITEM',
        search: overhead ? this.lookups.consumables : this.lookups.stockedItems,
        resolve: this.lookups.resolve('ITEM'),
      },
      {
        field: 'uomId',
        header: 'ĐVT',
        kind: 'select',
        required: true,
        width: overhead ? '6rem' : '8rem',
        refKind: 'UOM',
        options: (line) => {
          const { itemId, uomId } = (line as MoveLineForm).controls;
          return this.units.options(itemId.value, uomId.value);
        },
      },
      { ...place, width: overhead ? '11rem' : '20rem' },
      quantity,
    ];
    return overhead
      ? [...manual, ...this.expenseColumns(true)]
      : [...manual, this.locationColumn('toLocationId', () => this.form.controls.toWarehouseId.value)];
  });

  constructor() {
    inject(UnsavedChanges).track(() => this.form.dirty, this.destroyRef);
    this.form.events.pipe(takeUntilDestroyed()).subscribe(() => this.tick.update((value) => value + 1));
    this.form.controls.warehouseId.valueChanges.pipe(takeUntilDestroyed()).subscribe((id) => {
      this.scan.clearPlace();
      this.moveLines.setWarehouse(id);
    });
    this.form.controls.toWarehouseId.valueChanges.pipe(takeUntilDestroyed()).subscribe(() => {
      this.scan.clearPlace();
      for (const line of this.lines.controls) {
        line.controls.toLocationId.reset(null);
      }
    });
    // Phiếu chỉ đổi trong lúc sửa khi người dùng vừa lưu hoặc chọn tải lại (xem `withRecord`), nên chép lại là đúng.
    effect(() => {
      const draft = this.draft();
      const move = this.move();
      untracked(() => this.fill(draft, move));
    });
    effect(() => {
      const error = this.error();
      if (error !== null) {
        untracked(() => this.showErrors(error));
      }
    });
  }

  /** Nội dung đã nằm ở lõi: rời trang không còn phải hỏi. */
  markSaved(): void {
    this.form.markAsPristine();
  }

  protected paste(lines: readonly MepPastedLine[]): void {
    this.dropBlankLines();
    const { expenseAccountCode, expenseOrgUnitId } = this.newLine().getRawValue();
    for (const { itemId, uomId, values } of lines) {
      this.lines.push(
        this.moveLines.createManual({
          itemId,
          uomId,
          quantity: values['quantity'] ?? null,
          expenseAccountCode,
          expenseOrgUnitId,
        }),
      );
    }
    this.lines.markAsDirty();
  }

  protected readonly scanned = (match: ScanMatch): ScanAnswer | Observable<ScanAnswer> =>
    this.scan.take(this.scanForm(), match);
  protected readonly scanFits = (match: ScanMatch): boolean => this.scan.fits(this.scanForm(), match);

  private scanForm(): MoveScanForm {
    const { warehouseId, toWarehouseId } = this.form.controls;
    return {
      draft: this.draft(),
      saved: this.move() !== null,
      warehouseId: this.draft()?.warehouseId ?? warehouseId.value,
      toWarehouseId: this.direction() === 'TRANSFER' ? toWarehouseId.value : null,
      refuse: this.refuseItem(),
      addSource: (source, value) => {
        const line = this.push({ ...this.keysOf(source), lotNo: source.lotNo, ...value });
        this.lines.markAsDirty();
        return line;
      },
      addManual: (value) => {
        const { expenseAccountCode, expenseOrgUnitId } = this.newLine().getRawValue();
        const line = this.moveLines.createManual({ expenseAccountCode, expenseOrgUnitId, ...value });
        this.lines.push(line);
        this.lines.markAsDirty();
        return line;
      },
    };
  }

  protected isPositive(value: string): boolean {
    return compare(value, '0') > 0;
  }

  /** Phiếu nhập giữ đơn vị của nguồn; phiếu xuất tính theo đơn vị cơ sở vì một thùng có thể nằm ở hai lô. */
  protected remainingOf(line: StockMoveSourceLineView): string {
    return this.direction() === 'ISSUE' ? line.baseQuantity : line.quantity;
  }

  protected unitOf(line: StockMoveSourceLineView): string {
    return this.direction() === 'ISSUE' ? line.baseUomId : line.uomId;
  }

  protected split(row: number): void {
    this.moveLines.split(row, this.sourceOf(this.lines.at(row))?.lotNo ?? null);
    this.requireLot(this.lines.at(row + 1));
  }

  protected restore(line: StockMoveSourceLineView): void {
    this.addSourceLine(line);
    this.lines.markAsDirty();
  }

  protected addSerials(line: StockMoveSourceLineView, serials: readonly string[]): void {
    for (const lotNo of serials) {
      this.push({ ...this.keysOf(line), quantity: '1', lotNo, locationId: line.locationId });
    }
    this.lines.markAsDirty();
  }

  protected submit(): void {
    if (this.busy() || this.picking()) {
      return;
    }
    this.dropBlankLines();
    this.form.markAllAsTouched();
    this.linesError.set(
      this.lines.length === 0
        ? 'Phiếu cần ít nhất một dòng hàng.'
        : this.lines.length > MAX_LINES
          ? `Mỗi phiếu tối đa ${String(MAX_LINES)} dòng.`
          : null,
    );
    this.checkRemaining();
    if (this.moveType() === 'OVERHEAD') {
      checkExpenses(this.lines.controls, this.form.controls.docDate.value);
      this.lines.markAllAsTouched();
    }
    if (this.form.invalid || this.linesError() !== null) {
      focusFirstError(this.host, this.injector);
      return;
    }
    const value = this.form.getRawValue();
    const direction = this.direction();
    const request = direction === 'RECEIPT' ? receiptRequest : direction === 'ISSUE' ? issueRequest : transferRequest;
    this.submitted.emit({
      docDate: value.docDate ?? '',
      note: textOrNull(value.note),
      warehouseId: value.warehouseId,
      toWarehouseId: value.toWarehouseId,
      lines: this.lines.controls.map(request),
    });
  }

  private receiptColumns(): readonly MepLineColumn[] {
    const draft = this.draft();
    const inspected = draft !== null && isInspected(draft.moveType);
    const lines = draft?.lines ?? [];
    const lots = lines.some((line) => line.tracking !== 'NONE');
    const expiry = lines.some((line) => line.hasExpiry);
    const tracked = (line: FormGroup): boolean => this.sourceOf(line as MoveLineForm)?.tracking !== 'NONE';
    return [
      itemColumn,
      unitColumn,
      remainingColumn,
      {
        field: 'quantity',
        header: inspected ? 'Số đạt' : 'Số lượng',
        kind: 'decimal',
        decimal: 'quantity',
        required: true,
        width: '7rem',
      },
      ...(inspected
        ? ([
            { field: 'rejectedQuantity', header: 'Không đạt', kind: 'decimal', decimal: 'quantity', width: '7rem' },
            { field: 'inspectionNote', header: 'Ghi chú kiểm', kind: 'text', maxLength: 500 },
          ] satisfies MepLineColumn[])
        : []),
      ...(lots
        ? ([
            { field: 'lotNo', header: 'Số lô, serial', kind: 'text', maxLength: 100, when: tracked },
          ] satisfies MepLineColumn[])
        : []),
      ...(expiry
        ? ([
            { field: 'manufacturedOn', header: 'Ngày sản xuất', kind: 'date', width: '8rem', when: tracked },
            {
              field: 'expiryDate',
              header: 'Hạn dùng',
              kind: 'date',
              width: '8rem',
              when: (line) => this.sourceOf(line as MoveLineForm)?.hasExpiry !== false,
            },
          ] satisfies MepLineColumn[])
        : []),
      this.locationColumn('locationId', () => this.draft()?.warehouseId ?? null),
    ];
  }

  /**
   * Ô cất hàng. Phòng mua, phòng bán không xem được danh mục vị trí thì chỉ thấy ô hệ thống điền sẵn (ô cố định, ô đang có cùng mặt hàng);
   * để trống thì hàng nằm ở "chưa xếp ô" và thủ kho xếp sau.
   */
  private locationColumn(field: 'locationId' | 'toLocationId', warehouseId: () => string | null): MepLineColumn {
    const base = { field, header: 'Cất vào ô', width: '12rem', refKind: 'LOCATION' } as const;
    return this.canSeeLocations
      ? { ...base, kind: 'lookup', search: this.lookups.locations(warehouseId), resolve: this.resolveLocation }
      : { ...base, kind: 'ref', show: 'code' };
  }

  /** Nơi chịu chi phí của phiếu xuất dùng chung. */
  private expenseColumns(required: boolean): readonly MepLineColumn[] {
    return [
      {
        field: 'expenseAccountCode',
        header: 'Ghi vào tài khoản',
        kind: 'lookup',
        required,
        width: '9.5rem',
        search: this.lookups.accounts('627', '641', '642', '242'),
        resolve: this.lookups.resolveAccount,
      },
      {
        field: 'expenseOrgUnitId',
        header: 'Bộ phận dùng',
        kind: 'lookup',
        required,
        width: '9.5rem',
        refKind: 'ORG_UNIT',
        search: this.lookups.orgUnits,
        resolve: this.lookups.resolve('ORG_UNIT'),
      },
    ];
  }

  private sourceOf(line: MoveLineForm): StockMoveSourceLineView | undefined {
    const id = line.controls.sourceLineId.value;
    return id === null ? undefined : this.sourceLines().get(id);
  }

  private entersSerials(line: StockMoveSourceLineView): boolean {
    return this.direction() === 'RECEIPT' && line.tracking === 'SERIAL' && line.lotNo === null;
  }

  private placeOptions(line: MoveLineForm): readonly MepOption[] {
    const options = (this.moveLines.spotsOf(line) ?? []).map(spotOption);
    const key = line.controls.place.value;
    if (key === null || options.some((option) => option.value === key)) {
      return options;
    }
    // Chỗ đã lưu mà nay không còn trong gợi ý (hết hàng, lô bắt buộc của hàng trả lại): vẫn phải đọc được.
    const { locationId, lotNo } = parsePlace(key);
    const code =
      locationId === null ? 'Chưa xếp ô' : (this.labels.label('LOCATION', locationId)()?.code ?? 'ô đã chọn');
    return [{ value: key, label: lotNo === null ? code : `Lô ${lotNo} · ${code}` }, ...options];
  }

  private fill(draft: StockMoveSourceDraftView | null, move: StockMoveDetailView | null): void {
    this.lines.clear();
    this.scan.reset();
    this.shortages.set([]);
    this.pickFailed.set(false);
    const { warehouseId, toWarehouseId } = this.form.controls;
    const issuing = draft === null || draft.direction !== 'RECEIPT';
    // Đặt kho trước khi có dòng: chép phiếu đã lưu vào form không phải là lý do để chọn lại chỗ lấy hàng.
    this.form.reset({
      warehouseId: move?.warehouseId ?? draft?.warehouseId ?? null,
      toWarehouseId: move?.toWarehouseId ?? null,
      docDate: move?.docDate ?? vietnamToday(),
      note: move?.note ?? null,
    });
    this.moveLines.setWarehouse(issuing ? warehouseId.value : null, true);
    if (this.direction() !== 'TRANSFER') {
      toWarehouseId.disable({ emitEvent: false });
    }
    if (move !== null) {
      for (const line of move.lines) {
        this.pushSaved(line, issuing);
      }
    } else if (draft === null) {
      this.lines.push(this.newLine());
    } else if (draft.direction === 'RECEIPT') {
      draft.lines.filter((line) => !this.entersSerials(line)).forEach((line) => this.addSourceLine(line));
    } else {
      this.suggest(draft);
    }
    this.form.markAsPristine();
  }

  /** Phiếu xuất mới: các dòng theo lô và ô nên lấy. Không có quyền xem tồn hay hỏi lỗi thì mỗi dòng nguồn một dòng. */
  private suggest(draft: StockMoveSourceDraftView): void {
    if (!this.spots.allowed) {
      draft.lines.forEach((line) => this.addSourceLine(line));
      return;
    }
    this.picking.set(true);
    this.spots
      .forSource(draft)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: ({ demands, lines }) => {
          this.picking.set(false);
          this.shortages.set(demands.filter((demand) => this.isPositive(demand.shortage)));
          lines.forEach((pick) => this.pushPick(pick));
        },
        error: () => {
          this.picking.set(false);
          this.pickFailed.set(true);
          draft.lines.forEach((line) => this.addSourceLine(line));
        },
      });
  }

  private pushPick(pick: PickLineView): void {
    const source = pick.sourceLineId === null ? undefined : this.sourceLines().get(pick.sourceLineId);
    const line = this.push({
      sourceLineId: pick.sourceLineId,
      itemId: pick.itemId,
      uomId: pick.uomId,
      remaining: source?.baseQuantity ?? null,
      quantity: pick.quantity,
      lotNo: source?.lotNo ?? null,
      place: placeKey(pick),
    });
    this.moveLines.fillPlace(line);
  }

  private pushSaved(saved: StockMoveLineView, issuing: boolean): void {
    const source = saved.sourceLineId === null ? undefined : this.sourceLines().get(saved.sourceLineId);
    const base = this.direction() === 'ISSUE' && source !== undefined;
    const value: Partial<LineValue> = {
      sourceLineId: saved.sourceLineId,
      itemId: saved.itemId,
      uomId: base ? source.baseUomId : saved.uomId,
      remaining: source === undefined ? null : this.remainingOf(source),
      quantity: base ? saved.baseQuantity : saved.quantity,
      rejectedQuantity: saved.rejectedQuantity,
      inspectionNote: saved.inspectionNote,
      lotNo: issuing ? (source?.lotNo ?? null) : saved.lotNo,
      manufacturedOn: saved.manufacturedOn,
      expiryDate: saved.expiryDate,
      locationId: saved.locationId,
      place: issuing ? placeKey(saved) : null,
      toLocationId: saved.toLocationId,
      expenseAccountCode: saved.overhead?.expenseAccount ?? null,
      expenseOrgUnitId: saved.overhead?.orgUnitId ?? null,
      allocationMonths: saved.overhead?.allocationMonths?.toString() ?? null,
      allocationStart: saved.overhead?.allocationStart ?? null,
      allocationExpenseAccountCode: saved.overhead?.allocationExpenseAccount ?? null,
    };
    if (saved.locationId !== null) {
      this.labels.request('LOCATION', saved.locationId);
    }
    if (this.draft() === null) {
      this.lines.push(this.moveLines.createManual(value));
    } else {
      const line = this.push(value);
      if (issuing) {
        this.moveLines.fillPlace(line);
      }
    }
  }

  private addSourceLine(source: StockMoveSourceLineView): void {
    const issuing = this.direction() === 'ISSUE';
    const line = this.push({
      ...this.keysOf(source),
      quantity: this.remainingOf(source),
      lotNo: source.lotNo,
      locationId: source.locationId,
    });
    if (issuing) {
      this.moveLines.fillPlace(line);
    }
  }

  private keysOf(source: StockMoveSourceLineView): Partial<LineValue> {
    return {
      sourceLineId: source.sourceLineId,
      itemId: source.itemId,
      uomId: this.unitOf(source),
      remaining: this.remainingOf(source),
    };
  }

  private push(value: Partial<LineValue>): MoveLineForm {
    const line = this.moveLines.create(value);
    this.requireLot(line);
    this.lines.push(line);
    return line;
  }

  private requireLot(line: MoveLineForm): void {
    const source = this.sourceOf(line);
    if (this.direction() === 'RECEIPT' && source !== undefined && source.tracking !== 'NONE') {
      line.controls.lotNo.addValidators(trimmedLength(1, 100));
      line.controls.lotNo.updateValueAndValidity({ emitEvent: false });
    }
  }

  private dropBlankLines(): void {
    for (let row = this.lines.length - 1; row >= 0; row--) {
      if (isBlankLine(this.lines.at(row))) {
        this.lines.removeAt(row);
      }
    }
  }

  /** Các dòng của cùng một dòng nguồn cộng lại không được vượt phần còn lại: báo ở dòng sau cùng của nó. */
  private checkRemaining(): void {
    const last = new Map<string, MoveLineForm>();
    for (const line of this.lines.controls) {
      // Lỗi "vượt" của lần bấm trước nằm ở dòng khác với dòng vừa sửa.
      line.controls.quantity.updateValueAndValidity();
      const id = line.controls.sourceLineId.value;
      if (id !== null) {
        last.set(id, line);
      }
    }
    for (const [id, line] of last) {
      const { quantity, remaining } = line.controls;
      if (remaining.value !== null && compare(this.moveLines.leftOf(id, remaining.value), '0') < 0) {
        quantity.setErrors({ server: `Cộng các dòng vượt phần còn lại (${formatQuantity(remaining.value)}).` });
      }
    }
  }

  /** Lỗi của lõi về ô đang không hiện: lô và ô của phiếu xuất nằm ở ô gộp, phần khác báo ở cả dòng. */
  private showErrors(error: ApiError): void {
    const shown = new Set(this.columns().map(({ field }) => field));
    const errors = error.errors.map((item) => {
      const [, row, field] = /^(lines\[\d+\])\.(\w+)$/.exec(item.field) ?? [];
      if (row === undefined || field === undefined || (shown.has(field) && field !== 'remaining')) {
        return item;
      }
      const place = (field === 'lotNo' || field === 'locationId') && shown.has('place');
      return { ...item, field: place ? `${row}.place` : row };
    });
    const unmatched = applyFieldErrors(
      this.form,
      new ApiError({ status: error.status, code: error.code, title: error.title, detail: error.detail, errors }),
    );
    this.linesError.set(unmatched.length === 0 ? null : unmatched.map(({ message }) => message).join(' '));
    focusFirstError(this.host, this.injector);
  }
}
