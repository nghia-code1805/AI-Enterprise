import { DestroyRef, inject, Injectable, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import type { FormControl } from '@angular/forms';
import { ApiClient, OperationData } from '@api/api-client';
import type {
  EntityLabel,
  ItemByCodeView,
  ItemView,
  PageResultCustomerView,
  PageResultItemView,
  PageResultLocationView,
  PageResultOrgUnitView,
  PageResultProductionOrderSummaryView,
  PageResultRoleSummary,
  PageResultSupplierView,
  PageResultUomConversionView,
  PageResultUomView,
  PageResultUserSummary,
  PageResultWarehouseView,
  PostableAccountListView,
} from '@api/generated';
import { LabelKind, LabelStore } from '@shared/labels';
import {
  catchError,
  concatMap,
  distinctUntilChanged,
  forkJoin,
  from,
  map,
  Observable,
  of,
  reduce,
  switchMap,
} from 'rxjs';

/** Một dòng gợi ý; trùng dạng với `LookupOption` của `mep-lookup`. */
export interface LookupChoice {
  id: string;
  label: string;
  description?: string;
}

/** Số gợi ý mỗi lần tìm. Lõi đã đưa dòng có mã bắt đầu bằng chữ đang gõ lên đầu. */
const SUGGESTIONS = 20;
/** Lõi nhận tối đa chừng này mã mỗi lần tra. */
const CODES_PER_CALL = 50;

const named = ({ id, code, name }: { id: string; code: string; name: string }): LookupChoice => ({
  id,
  label: `${code} · ${name}`,
});

const partner = (row: { id: string; code: string; name: string; taxCode: string | null }): LookupChoice => ({
  ...named(row),
  ...(row.taxCode === null ? {} : { description: `MST ${row.taxCode}` }),
});

/** Nguồn gợi ý cho `mep-lookup` ở mọi phân hệ. Chỉ gợi ý bản ghi đang dùng: chứng từ mới không chọn được bản ghi đã ngừng. */
@Injectable({ providedIn: 'root' })
export class Lookups {
  private readonly api = inject(ApiClient);
  private readonly names = inject(LabelStore);

  readonly customers = (q: string): Observable<LookupChoice[]> =>
    this.api
      .get<OperationData, { 200: PageResultCustomerView }>({ url: '/api/customers', query: active(q) })
      .pipe(map(({ items }) => items.map(partner)));

  readonly suppliers = (q: string): Observable<LookupChoice[]> =>
    this.api
      .get<OperationData, { 200: PageResultSupplierView }>({ url: '/api/suppliers', query: active(q) })
      .pipe(map(({ items }) => items.map(partner)));

  readonly warehouses = (q: string): Observable<LookupChoice[]> =>
    this.api
      .get<OperationData, { 200: PageResultWarehouseView }>({ url: '/api/warehouses', query: active(q) })
      .pipe(map(({ items }) => items.map(named)));

  /** Vị trí đang dùng của một kho; chưa chọn kho thì không có gợi ý. */
  readonly locations =
    (warehouseId: () => string | null) =>
    (q: string): Observable<LookupChoice[]> => {
      const warehouse = warehouseId();
      return warehouse === null
        ? of([])
        : this.api
            .get<OperationData, { 200: PageResultLocationView }>({
              url: '/api/locations',
              query: { ...active(q), warehouseId: warehouse },
            })
            .pipe(map(({ items }) => items.map(named)));
    };

  readonly orgUnits = (q: string): Observable<LookupChoice[]> =>
    this.api
      .get<OperationData, { 200: PageResultOrgUnitView }>({ url: '/api/org-units', query: active(q) })
      .pipe(map(({ items }) => items.map(named)));

  readonly roles = (q: string): Observable<LookupChoice[]> =>
    this.api
      .get<OperationData, { 200: PageResultRoleSummary }>({
        url: '/api/roles',
        query: { q, page: 0, size: SUGGESTIONS },
      })
      .pipe(map(({ items }) => items.map(({ id, name }) => ({ id, label: name }))));

  readonly users = (q: string): Observable<LookupChoice[]> =>
    this.api
      .get<OperationData, { 200: PageResultUserSummary }>({
        url: '/api/users',
        query: { q, page: 0, size: SUGGESTIONS },
      })
      .pipe(map(({ items }) => items.map(({ id, displayName }) => ({ id, label: displayName }))));

  readonly uoms = (q: string): Observable<LookupChoice[]> =>
    this.api
      .get<OperationData, { 200: PageResultUomView }>({ url: '/api/uoms', query: active(q) })
      .pipe(map(({ items }) => items.map(named)));

  /** Mặt hàng có tồn kho; dịch vụ không bán, không nhập kho qua các chứng từ này. */
  readonly stockedItems = (q: string): Observable<LookupChoice[]> =>
    this.items(q, ({ itemType }) => itemType !== 'SERVICE');

  /** Mặt hàng xuất dùng chung được: nguyên vật liệu, công cụ dụng cụ. */
  readonly consumables = (q: string): Observable<LookupChoice[]> =>
    this.items(q, ({ accountingGroup }) => accountingGroup === 'RAW_MATERIAL' || accountingGroup === 'TOOLS');

  /** Mặt hàng theo mã, mỗi mã một dòng, không phân biệt hoa thường; mã không có thì vắng. Lõi nhận 50 mã một lần nên hỏi từng đợt. */
  itemsByCodes(codes: readonly string[]): Observable<ItemByCodeView[]> {
    const batches: string[][] = [];
    for (let from = 0; from < codes.length; from += CODES_PER_CALL) {
      batches.push(codes.slice(from, from + CODES_PER_CALL));
    }
    return from(batches).pipe(
      concatMap((batch) =>
        this.api.get<OperationData, { 200: ItemByCodeView[] }>({ url: '/api/items/by-codes', query: { codes: batch } }),
      ),
      reduce((all, found) => [...all, ...found], [] as ItemByCodeView[]),
    );
  }

  /** Tài khoản hạch toán được có số hiệu bắt đầu bằng một trong `prefixes`; giá trị của ô là số hiệu. */
  readonly accounts =
    (...prefixes: readonly string[]) =>
    (q: string): Observable<LookupChoice[]> =>
      this.api
        .get<OperationData, { 200: PostableAccountListView }>({
          url: '/api/postable-accounts',
          query: { q, prefixes },
        })
        .pipe(map(({ items }) => items.map(accountChoice)));

  /** Lệnh sản xuất đã duyệt, tìm theo số lệnh, số ở sổ cũ, diễn giải; lệnh mới nhất đứng trước. */
  readonly productionOrders = (q: string): Observable<LookupChoice[]> =>
    this.api
      .get<OperationData, { 200: PageResultProductionOrderSummaryView }>({
        url: '/api/production-orders',
        query: {
          q,
          from: '2000-01-01',
          to: '2999-12-31',
          status: 'APPROVED',
          sort: 'docDate,desc',
          page: 0,
          size: SUGGESTIONS,
        },
      })
      .pipe(
        map(({ items }) =>
          items.map(({ id, docNo, openingRef, description }) => ({
            id,
            label: docNo ?? openingRef ?? '(chưa có số)',
            description,
          })),
        ),
      );

  /** Tên của số hiệu đã có trong form; tài khoản không còn dùng được thì vẫn hiện số hiệu. */
  readonly resolveAccount = (code: string): Observable<LookupChoice | null> =>
    this.accounts(code)(code).pipe(map((found) => found.find(({ id }) => id === code) ?? { id: code, label: code }));

  /** Tra tên của giá trị đã có trong form; các ô mở cùng lúc gộp thành một lần hỏi. */
  readonly resolve =
    (kind: LabelKind) =>
    (id: string): Observable<LookupChoice | null> =>
      this.names.find(kind, id).pipe(map((label) => (label === null ? null : choiceOf(label))));

  private items(q: string, keep: (item: ItemView) => boolean): Observable<LookupChoice[]> {
    return this.api
      .get<OperationData, { 200: PageResultItemView }>({ url: '/api/items', query: active(q) })
      .pipe(map(({ items }) => items.filter(keep).map(named)));
  }

  labels(kind: LabelKind, ids: readonly string[]): Observable<EntityLabel[]> {
    return ids.length === 0
      ? of([])
      : this.api.get<OperationData, { 200: EntityLabel[] }>({
          url: '/api/labels/{kind}',
          path: { kind },
          query: { ids },
        });
  }
}

const active = (q: string): object => ({ q, status: 'ACTIVE', page: 0, size: SUGGESTIONS });

function choiceOf({ id, code, name }: EntityLabel): LookupChoice {
  return { id, label: code === null ? name : `${code} · ${name}` };
}

const accountChoice = ({ code, name }: { code: string; name: string }): LookupChoice => ({
  id: code,
  label: `${code} · ${name}`,
});

/** Đơn vị tính dùng được cho một mặt hàng. */
export interface ItemUnits {
  baseUomId: string;
  options: readonly { value: string; label: string }[];
}

/** Đơn vị cơ sở đứng đầu, bất kể lõi trả tên theo thứ tự nào. */
const unitsOf = (baseUomId: string, labels: readonly EntityLabel[]): ItemUnits => ({
  baseUomId,
  options: labels
    .map((label) => ({ value: label.id, label: label.name }))
    .sort((a, b) => (a.value === baseUomId ? -1 : b.value === baseUomId ? 1 : 0)),
});

/**
 * Đơn vị tính của các mặt hàng đang có trên một form: đơn vị cơ sở và các đơn vị quy đổi được. Cấp ở component của form, để lần mở form
 * sau đọc lại.
 */
@Injectable()
export class ItemUnitsStore {
  private readonly api = inject(ApiClient);
  private readonly lookups = inject(Lookups);
  private readonly names = inject(LabelStore);
  private readonly destroyRef = inject(DestroyRef);
  private readonly known = signal<ReadonlyMap<string, ItemUnits>>(new Map());

  /**
   * Chọn mặt hàng khác thì điền đơn vị cơ sở của nó. Dòng đã lưu (đã có mặt hàng) giữ nguyên đơn vị, chỉ tải danh sách lựa chọn; `later` là
   * để màn hình tự gọi `load` khi người dùng tới dòng đó, cho bảng có hàng trăm dòng.
   */
  follow(itemId: FormControl<string | null>, uomId: FormControl<string | null>, later = false): void {
    if (uomId.value !== null) {
      this.names.request('UOM', uomId.value);
    }
    if (itemId.value !== null && !later) {
      this.load(itemId.value).pipe(takeUntilDestroyed(this.destroyRef)).subscribe();
    }
    itemId.valueChanges
      .pipe(
        distinctUntilChanged(),
        switchMap((id) => (id === null ? of(null) : this.load(id))),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe((units) => uomId.reset(units?.baseUomId ?? null));
  }

  /** Ghi nhận đơn vị tính đã biết từ nơi khác (dán từ bảng tính), để thêm 200 dòng không phải là 400 lần hỏi. */
  learn(known: readonly ItemByCodeView[]): void {
    this.known.update(
      (all) => new Map([...all, ...known.map(({ item, uoms }) => [item.id, unitsOf(item.baseUomId, uoms)] as const)]),
    );
  }

  /** Các lựa chọn đã tải; mặt hàng chưa tải xong thì chỉ có đơn vị đang chọn. Đọc tín hiệu nên chỗ dùng tự cập nhật. */
  options(itemId: string | null, uomId: string | null = null): ItemUnits['options'] {
    const known = itemId === null ? undefined : this.known().get(itemId)?.options;
    if (known !== undefined) {
      return known;
    }
    return uomId === null ? [] : [{ value: uomId, label: this.names.label('UOM', uomId)()?.name ?? '…' }];
  }

  /** Tải (một lần cho mỗi mặt hàng). Lỗi thì phát `null`: người dùng chọn lại mặt hàng để thử lại. */
  load(itemId: string): Observable<ItemUnits | null> {
    const known = this.known().get(itemId);
    if (known !== undefined) {
      return of(known);
    }
    return forkJoin([
      this.api.get<OperationData, { 200: ItemView }>({ url: '/api/items/{id}', path: { id: itemId } }),
      this.api
        .get<OperationData, { 200: PageResultUomConversionView }>({
          url: '/api/items/{itemId}/uom-conversions',
          path: { itemId },
          query: { page: 0, size: 200 },
        })
        .pipe(
          map(({ items }) => items.filter((row) => row.status === 'ACTIVE').map((row) => row.uomId)),
          // Không xem được quy đổi thì vẫn bán được theo đơn vị cơ sở.
          catchError(() => of<string[]>([])),
        ),
    ]).pipe(
      switchMap(([item, converted]) =>
        this.lookups.labels('UOM', [...new Set([item.baseUomId, ...converted])]).pipe(
          map((labels) => {
            const units = unitsOf(item.baseUomId, labels);
            this.known.update((all) => new Map(all).set(itemId, units));
            return units;
          }),
        ),
      ),
      catchError(() => of(null)),
    );
  }
}
