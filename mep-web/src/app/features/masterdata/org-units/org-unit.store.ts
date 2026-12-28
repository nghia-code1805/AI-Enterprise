import { inject, Injectable } from '@angular/core';
import { ApiClient, OperationData } from '@api/api-client';
import type { OrgUnitCreateRequest, OrgUnitUpdateRequest, OrgUnitView, PageResultOrgUnitView } from '@api/generated';
import { withIdempotencyKey } from '@core/http';
import { AllRows, allRows, withRecord } from '@core/state';
import { signalStore } from '@ngrx/signals';
import type { MasterFilter } from '../common/master-status';
import { noTransition } from '../common/master-stores';

const TOPIC = 'md.org_unit';

/** Cả cây tổ chức, và kết quả của bộ lọc đang đặt. */
@Injectable()
export class OrgUnits {
  private readonly api = inject(ApiClient);
  filter: MasterFilter = {};

  readonly all: AllRows<OrgUnitView> = allRows({ topic: TOPIC, load: (page) => this.fetch(page, {}) });
  readonly found: AllRows<OrgUnitView> = allRows({ topic: TOPIC, load: (page) => this.fetch(page, this.filter) });

  private fetch(page: { page: number; size: number }, filter: MasterFilter) {
    return this.api.get<OperationData, { 200: PageResultOrgUnitView }>({
      url: '/api/org-units',
      query: { ...page, ...filter, sort: 'code,asc' },
    });
  }
}

export const OrgUnitStore = signalStore(
  withRecord<OrgUnitView, OrgUnitUpdateRequest, never, OrgUnitCreateRequest>(() => {
    const api = inject(ApiClient);
    return {
      topic: TOPIC,
      load: (id) => api.getWithETag<OperationData, { 200: OrgUnitView }>({ url: '/api/org-units/{id}', path: { id } }),
      create: (body, key) =>
        api.postWithETag<OperationData, { 201: OrgUnitView }>(
          { url: '/api/org-units', body },
          { context: withIdempotencyKey(key) },
        ),
      save: (id, body, ifMatch) =>
        api.putWithETag<OperationData, { 200: OrgUnitView }>(
          { url: '/api/org-units/{id}', path: { id }, body },
          { ifMatch },
        ),
      transition: noTransition,
    };
  }),
);
