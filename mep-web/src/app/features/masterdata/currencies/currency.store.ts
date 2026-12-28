import { inject, Injectable } from '@angular/core';
import { ApiClient, OperationData } from '@api/api-client';
import type {
  CurrencyCreateRequest,
  CurrencyUpdateRequest,
  CurrencyView,
  ExchangeRateView,
  PageResultCurrencyView,
  PageResultExchangeRateView,
} from '@api/generated';
import { withIdempotencyKey } from '@core/http';
import { PageResult, toListParams, withPagedList, withRecord } from '@core/state';
import { signalStore } from '@ngrx/signals';
import { map, Observable, of, switchMap } from 'rxjs';
import { noTransition } from '../common/master-stores';

const TOPIC = 'md.currency';

export const CurrencyListStore = signalStore(
  withPagedList<CurrencyView, object>(() => {
    const api = inject(ApiClient);
    return {
      topic: TOPIC,
      defaultSort: 'code,asc',
      url: { filterKeys: [], sorts: ['code', 'name', 'createdAt'], readFilter: () => ({}) },
      load: (query) =>
        api.get<OperationData, { 200: PageResultCurrencyView }>({
          url: '/api/currencies',
          query: toListParams(query),
        }),
    };
  }),
);

export const CurrencyStore = signalStore(
  withRecord<CurrencyView, CurrencyUpdateRequest, never, CurrencyCreateRequest>(() => {
    const api = inject(ApiClient);
    return {
      topic: TOPIC,
      load: (id) =>
        api.getWithETag<OperationData, { 200: CurrencyView }>({ url: '/api/currencies/{id}', path: { id } }),
      create: (body, key) =>
        api.postWithETag<OperationData, { 201: CurrencyView }>(
          { url: '/api/currencies', body },
          { context: withIdempotencyKey(key) },
        ),
      save: (id, body, ifMatch) =>
        api.putWithETag<OperationData, { 200: CurrencyView }>(
          { url: '/api/currencies/{id}', path: { id }, body },
          { ifMatch },
        ),
      transition: noTransition,
    };
  }),
);

/** Ngoại tệ mà bảng tỷ giá đang xem thuộc về. */
@Injectable()
export class RateOwner {
  currencyId = '';
}

export type RateState = 'IN_USE' | 'REPLACED';
export type RateRow = ExchangeRateView & { state: RateState };

/**
 * Tỷ giá của một ngoại tệ, ngày mới nhất trước. Nhiều dòng cùng ngày thì dòng ghi sau cùng có hiệu lực (ADR 0041). Lõi trả các dòng cùng
 * ngày theo thứ tự ghi, nên một dòng đã bị thay khi dòng ngay sau nó cùng ngày; riêng dòng cuối trang phải hỏi thêm dòng đầu của trang
 * sau mới biết.
 */
export const RateListStore = signalStore(
  withPagedList<RateRow, object>(() => {
    const api = inject(ApiClient);
    const owner = inject(RateOwner);
    const fetch = (page: number, size: number): Observable<PageResult<ExchangeRateView>> =>
      api.get<OperationData, { 200: PageResultExchangeRateView }>({
        url: '/api/exchange-rates',
        query: { currencyId: owner.currencyId, page, size, sort: 'rateDate,desc' },
      });
    return {
      topic: 'md.exchange_rate',
      defaultSort: 'rateDate,desc',
      load: ({ page, size }) =>
        fetch(page, size).pipe(
          switchMap((rates) => {
            const nextRow = (page + 1) * size;
            const following = nextRow < rates.totalItems ? fetch(nextRow, 1).pipe(map(({ items }) => items)) : of([]);
            return following.pipe(map((after) => ({ ...rates, items: withState(rates.items, after) })));
          }),
        ),
    };
  }),
);

function withState(rates: readonly ExchangeRateView[], after: readonly ExchangeRateView[]): RateRow[] {
  const all = [...rates, ...after];
  return rates.map((rate, index) => ({
    ...rate,
    state: all[index + 1]?.rateDate === rate.rateDate ? 'REPLACED' : 'IN_USE',
  }));
}
