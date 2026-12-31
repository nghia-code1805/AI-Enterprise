import { inject, Injectable } from '@angular/core';
import { ApiClient, OperationData } from '@api/api-client';
import type { PageResultDeferredExpenseView, PageResultFixedAssetView } from '@api/generated';
import { SessionStore } from '@core/session';
import { formatVnd } from '@shared/format';
import { LookupChoice, Lookups } from '@shared/lookups';
import { forkJoin, map, Observable, of } from 'rxjs';
import type { CardKind } from '../cards/card';

const SUGGESTIONS = 10;

/** Một ô chọn cả hai loại thẻ: giá trị của ô là `<loại>:<id>`. */
export const cardKey = (kind: CardKind, id: string): string => `${kind}:${id}`;

export function cardOf(key: string | null): { kind: CardKind; id: string } | null {
  const [kind, id] = (key ?? '').split(':');
  return (kind === 'FIXED_ASSET' || kind === 'DEFERRED_EXPENSE') && id !== undefined && id !== '' ? { kind, id } : null;
}

/** Gợi ý thẻ còn dùng ở cả tài sản cố định và chi phí chờ phân bổ. Cấp ở trang. */
@Injectable()
export class CardLookup {
  private readonly api = inject(ApiClient);
  private readonly session = inject(SessionStore);
  private readonly lookups = inject(Lookups);

  readonly search = (q: string): Observable<LookupChoice[]> => {
    const query = { q, status: 'ACTIVE', page: 0, size: SUGGESTIONS };
    return forkJoin([
      this.session.can('accounting.fixed-asset:read')
        ? this.api.get<OperationData, { 200: PageResultFixedAssetView }>({ url: '/api/fixed-assets', query }).pipe(
            map(({ items }) =>
              items.map(({ id, code, name, netBookValue }) => ({
                id: cardKey('FIXED_ASSET', id),
                label: `${code} · ${name}`,
                description: `Tài sản, còn ${formatVnd(netBookValue)} đồng`,
              })),
            ),
          )
        : of([]),
      this.session.can('accounting.deferred-expense:read')
        ? this.api
            .get<OperationData, { 200: PageResultDeferredExpenseView }>({ url: '/api/deferred-expenses', query })
            .pipe(
              map(({ items }) =>
                items.map(({ id, code, name, remainingAmount }) => ({
                  id: cardKey('DEFERRED_EXPENSE', id),
                  label: `${code} · ${name}`,
                  description: `Chi phí chờ phân bổ, còn ${formatVnd(remainingAmount)} đồng`,
                })),
              ),
            )
        : of([]),
    ]).pipe(map(([assets, expenses]) => [...assets, ...expenses]));
  };

  readonly resolve = (key: string): Observable<LookupChoice | null> => {
    const card = cardOf(key);
    return card === null
      ? of(null)
      : this.lookups
          .resolve(card.kind)(card.id)
          .pipe(map((choice) => (choice === null ? null : { ...choice, id: key })));
  };
}
