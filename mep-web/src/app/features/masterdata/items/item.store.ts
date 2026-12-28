import { inject } from '@angular/core';
import { ApiClient, OperationData } from '@api/api-client';
import type { ItemCreateRequest, ItemType, ItemUpdateRequest, ItemView, PageResultItemView } from '@api/generated';
import { withIdempotencyKey } from '@core/http';
import { toListParams, withPagedList, withRecord } from '@core/state';
import { signalStore } from '@ngrx/signals';
import { isKeyOf, MasterFilter, readMasterFilter } from '../common/master-status';
import { MASTER_LIST_URL, noTransition } from '../common/master-stores';
import { ITEM_TYPE } from './item-names';

const TOPIC = 'md.item';

export interface ItemFilter extends MasterFilter {
  itemType?: ItemType;
}

export const isItemType = isKeyOf(ITEM_TYPE);

export const ItemListStore = signalStore(
  withPagedList<ItemView, ItemFilter>(() => {
    const api = inject(ApiClient);
    return {
      topic: TOPIC,
      defaultSort: 'code,asc',
      url: {
        filterKeys: [...MASTER_LIST_URL.filterKeys, 'itemType'],
        sorts: MASTER_LIST_URL.sorts,
        readFilter: ({ itemType, ...common }) => ({
          ...readMasterFilter(common),
          ...(isItemType(itemType) ? { itemType } : {}),
        }),
      },
      load: (query) =>
        api.get<OperationData, { 200: PageResultItemView }>({ url: '/api/items', query: toListParams(query) }),
    };
  }),
);

export const ItemStore = signalStore(
  withRecord<ItemView, ItemUpdateRequest, never, ItemCreateRequest>(() => {
    const api = inject(ApiClient);
    return {
      topic: TOPIC,
      load: (id) => api.getWithETag<OperationData, { 200: ItemView }>({ url: '/api/items/{id}', path: { id } }),
      create: (body, key) =>
        api.postWithETag<OperationData, { 201: ItemView }>(
          { url: '/api/items', body },
          { context: withIdempotencyKey(key) },
        ),
      save: (id, body, ifMatch) =>
        api.putWithETag<OperationData, { 200: ItemView }>({ url: '/api/items/{id}', path: { id }, body }, { ifMatch }),
      transition: noTransition,
    };
  }),
);
