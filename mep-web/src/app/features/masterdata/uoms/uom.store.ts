import { inject } from '@angular/core';
import { ApiClient, OperationData } from '@api/api-client';
import type { PageResultUomView, UomCreateRequest, UomUpdateRequest, UomView } from '@api/generated';
import { withIdempotencyKey } from '@core/http';
import { toListParams, withPagedList, withRecord } from '@core/state';
import { signalStore } from '@ngrx/signals';
import { MasterFilter } from '../common/master-status';
import { MASTER_LIST_URL, noTransition } from '../common/master-stores';

const TOPIC = 'md.uom';

export const UomListStore = signalStore(
  withPagedList<UomView, MasterFilter>(() => {
    const api = inject(ApiClient);
    return {
      topic: TOPIC,
      defaultSort: 'code,asc',
      url: MASTER_LIST_URL,
      load: (query) =>
        api.get<OperationData, { 200: PageResultUomView }>({ url: '/api/uoms', query: toListParams(query) }),
    };
  }),
);

export const UomStore = signalStore(
  withRecord<UomView, UomUpdateRequest, never, UomCreateRequest>(() => {
    const api = inject(ApiClient);
    return {
      topic: TOPIC,
      load: (id) => api.getWithETag<OperationData, { 200: UomView }>({ url: '/api/uoms/{id}', path: { id } }),
      create: (body, key) =>
        api.postWithETag<OperationData, { 201: UomView }>(
          { url: '/api/uoms', body },
          { context: withIdempotencyKey(key) },
        ),
      save: (id, body, ifMatch) =>
        api.putWithETag<OperationData, { 200: UomView }>({ url: '/api/uoms/{id}', path: { id }, body }, { ifMatch }),
      transition: noTransition,
    };
  }),
);
