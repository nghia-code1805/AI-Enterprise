import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { ApiClient, OperationData } from '@api/api-client';
import type { CostingMethod, CostingPolicyView } from '@api/generated';
import { MfaGate, SessionStore } from '@core/session';
import { withRecord } from '@core/state';
import { signalStore } from '@ngrx/signals';
import { askThen } from '@shared/notify/ask-then';
import { Notifier } from '@shared/notify/notifier';
import { MepProblemNote } from '@ui';
import { map, throwError } from 'rxjs';

const UPDATE = 'inventory.costing-policy:update';
const URL = { url: '/api/costing-policy' } as const;

const METHODS: Readonly<Record<CostingMethod, { name: string; how: string }>> = {
  MOVING_AVERAGE: {
    name: 'Bình quân di động',
    how: 'Mỗi lần nhập, giá trị tồn chia lại cho số lượng tồn; hàng xuất tính theo giá bình quân lúc đó.',
  },
  FIFO: { name: 'Nhập trước xuất trước', how: 'Hàng xuất tính theo giá của lần nhập cũ nhất còn trong kho.' },
};

interface Policy extends CostingPolicyView {
  /** Doanh nghiệp chỉ có một phương pháp; id chỉ để kho bản ghi biết đang mở gì. */
  id: string;
}

export const CostingPolicyStore = signalStore(
  withRecord<Policy, CostingMethod, never>(() => {
    const api = inject(ApiClient);
    const record = ({ body, etag }: { body: CostingPolicyView; etag: string }) => ({
      body: { ...body, id: 'current' },
      etag,
    });
    return {
      load: () => api.getWithETag<OperationData, { 200: CostingPolicyView }>(URL).pipe(map(record)),
      save: (_id, method, ifMatch) =>
        api
          .putWithETag<OperationData, { 200: CostingPolicyView }>({ ...URL, body: { method } }, { ifMatch })
          .pipe(map(record)),
      transition: () => throwError(() => new Error('Phương pháp tính giá không có bước chuyển trạng thái.')),
    };
  }),
);

/** Phương pháp tính giá xuất kho của doanh nghiệp. Lõi chỉ cho đổi khi năm nay chưa có phiếu kho nào ghi sổ. */
@Component({
  selector: 'mep-costing-policy',
  imports: [MepProblemNote],
  providers: [CostingPolicyStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (store.doc(); as policy) {
      <p>
        <strong>{{ methods[policy.method].name }}</strong>
        @if (canUpdate()) {
          <button type="button" class="mep-link-button" [disabled]="!store.idle()" (click)="change()">
            Đổi sang {{ methods[other()].name.toLowerCase() }}
          </button>
        }
      </p>
      <p class="mep-muted">{{ methods[policy.method].how }} Chỉ đổi được khi năm nay chưa có phiếu kho nào ghi sổ.</p>
      <mep-problem-note [error]="store.error()" />
    } @else if (store.error(); as error) {
      <p role="alert">
        Không tải được. {{ error.detail }}
        <button type="button" class="mep-link-button" (click)="store.reload()">Thử lại</button>
      </p>
    } @else {
      <p role="status">Đang tải…</p>
    }
  `,
  styles: `
    button.mep-link-button {
      margin-left: 0.75rem;
    }
  `,
})
export class CostingPolicy {
  protected readonly store = inject(CostingPolicyStore);
  private readonly session = inject(SessionStore);
  private readonly mfa = inject(MfaGate);
  private readonly notifier = inject(Notifier);

  protected readonly methods = METHODS;
  protected readonly canUpdate = computed(() => this.session.can(UPDATE));
  protected readonly other = computed<CostingMethod>(() =>
    this.store.doc()?.method === 'FIFO' ? 'MOVING_AVERAGE' : 'FIFO',
  );

  constructor() {
    this.store.load('current');
  }

  protected async change(): Promise<void> {
    if (!(await this.mfa.ensure(UPDATE))) {
      return;
    }
    const next = this.other();
    const name = METHODS[next].name.toLowerCase();
    askThen(
      this.notifier,
      {
        title: `Đổi sang ${name}?`,
        message: `${METHODS[next].how} Áp dụng cho mọi kho, từ phiếu xuất kế tiếp.`,
        acceptLabel: 'Đổi phương pháp',
      },
      this.store.doc,
      this.store.idle,
      () => this.store.save(next, () => this.notifier.info({ title: `Đã đổi sang ${name}` })),
    );
  }
}
