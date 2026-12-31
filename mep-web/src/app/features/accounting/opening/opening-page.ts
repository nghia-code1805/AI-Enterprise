import { ChangeDetectionStrategy, Component, computed, DestroyRef, inject, signal, viewChild } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Router } from '@angular/router';
import { ApiClient, OperationData } from '@api/api-client';
import type { OpeningBalanceCreateRequest, OpeningBalanceView } from '@api/generated';
import { TracksUnsavedChanges, UnsavedChanges } from '@core/forms';
import { SessionStore } from '@core/session';
import { toStoreError } from '@core/state';
import { Notifier } from '@shared/notify/notifier';
import { MepPageHeader } from '@ui';
import { OpeningCreateForm } from './opening-create-form';
import { OpeningStore } from './opening.store';

export const OPENING_PATH = '/accounting/opening-balance';
export const OPENING_CREATE = 'accounting.opening-balance:create';

/** Cửa vào của số dư đầu kỳ: mỗi doanh nghiệp chỉ có một chứng từ, có rồi thì mở luôn, chưa có thì lập. */
@Component({
  selector: 'mep-opening-page',
  imports: [MepPageHeader, OpeningCreateForm],
  providers: [OpeningStore, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Số dư đầu kỳ" />
    @switch (state()) {
      @case ('none') {
        <p>
          Số dư từ sổ cũ chuyển sang, nhập một lần khi bắt đầu dùng hệ thống. Lập chứng từ trước, rồi nhập từng phần
          bằng tệp: số dư tài khoản, công nợ theo hóa đơn, tài sản cố định, chi phí chờ phân bổ, sản xuất dở dang.
        </p>
        @if (canCreate()) {
          <mep-opening-create-form
            [busy]="store.saving()"
            [error]="store.error()"
            (submitted)="create($event)"
            (cancelled)="leave()"
          />
        } @else {
          <p role="status">Chưa có chứng từ số dư đầu kỳ. Người lập là kế toán viên.</p>
        }
      }
      @case ('failed') {
        <p role="alert">
          Chưa tải được số dư đầu kỳ.
          <button type="button" class="mep-link-button" (click)="find()">Thử lại</button>
        </p>
      }
      @default {
        <p role="status">Đang tải…</p>
      }
    }
  `,
})
export class OpeningPage implements TracksUnsavedChanges {
  readonly unsaved = inject(UnsavedChanges);
  protected readonly store = inject(OpeningStore);
  private readonly api = inject(ApiClient);
  private readonly session = inject(SessionStore);
  private readonly router = inject(Router);
  private readonly notifier = inject(Notifier);
  private readonly destroyRef = inject(DestroyRef);
  private readonly form = viewChild(OpeningCreateForm);

  protected readonly state = signal<'loading' | 'none' | 'failed'>('loading');
  protected readonly canCreate = computed(() => this.session.can(OPENING_CREATE));

  constructor() {
    this.find();
  }

  protected find(): void {
    this.state.set('loading');
    this.api
      .get<OperationData, { 200: OpeningBalanceView }>({ url: '/api/opening-balances/current' })
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: ({ id }) => this.openDocument(id),
        error: (failure: unknown) =>
          this.state.set(toStoreError(failure).code === 'MEP-API-NOT-FOUND' ? 'none' : 'failed'),
      });
  }

  protected create(body: OpeningBalanceCreateRequest): void {
    this.store.create(body, ({ body: { id } }) => {
      this.form()?.markSaved();
      this.notifier.info({ title: 'Đã lập chứng từ', detail: 'Nhập từng phần bằng tệp.' });
      this.openDocument(id);
    });
  }

  protected leave(): void {
    void this.router.navigateByUrl('/accounting');
  }

  private openDocument(id: string): void {
    void this.router.navigate([OPENING_PATH, id], { replaceUrl: true });
  }
}
