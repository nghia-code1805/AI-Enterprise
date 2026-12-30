import { inject, Injectable } from '@angular/core';
import { ApiClient, OperationData } from '@api/api-client';
import type { ItemView, PageResultUomConversionView } from '@api/generated';
import { compare, divide, multiply } from '@shared/decimal/decimal';
import { forkJoin, map, Observable, shareReplay } from 'rxjs';

/** Một đơn vị tính bằng bao nhiêu đơn vị cơ sở, theo từng đơn vị của một mặt hàng. */
export type Factors = ReadonlyMap<string, string>;

const SCALE = 4;

interface Known {
  item: ItemView;
  factors: Factors;
}

/** Mặt hàng vừa quét và hệ số quy đổi của nó. Cấp ở component của form. */
@Injectable()
export class UnitFactors {
  private readonly api = inject(ApiClient);
  private readonly asked = new Map<string, Observable<Known>>();

  of(itemId: string): Observable<Factors> {
    return this.known(itemId).pipe(map(({ factors }) => factors));
  }

  /** Tải một lần cho mỗi mặt hàng; lỗi thì phát lỗi và lần sau hỏi lại. */
  known(itemId: string): Observable<Known> {
    let asked = this.asked.get(itemId);
    if (asked === undefined) {
      asked = forkJoin([
        this.api.get<OperationData, { 200: ItemView }>({ url: '/api/items/{id}', path: { id: itemId } }),
        this.api.get<OperationData, { 200: PageResultUomConversionView }>({
          url: '/api/items/{itemId}/uom-conversions',
          path: { itemId },
          query: { page: 0, size: 200 },
        }),
      ]).pipe(
        map(([item, { items }]): Known => ({
          item,
          factors: new Map([...items.map(({ uomId, factor }) => [uomId, factor] as const), [item.baseUomId, '1']]),
        })),
        shareReplay(1),
      );
      this.asked.set(itemId, asked);
    }
    return asked;
  }
}

/** Đổi `quantity` giữa hai đơn vị; `null` khi không đổi được, hoặc đổi ra số lẻ quá 4 chữ số (một cái không ghi được theo tá). */
export function convert(factors: Factors, quantity: string, from: string, to: string): string | null {
  if (from === to) {
    return quantity;
  }
  const source = factors.get(from);
  const target = factors.get(to);
  if (source === undefined || target === undefined) {
    return null;
  }
  const base = multiply(quantity, source);
  const result = divide(base, target, SCALE);
  return compare(multiply(result, target), base) === 0 ? result : null;
}
