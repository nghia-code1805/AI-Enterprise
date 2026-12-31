import { ChangeDetectionStrategy, Component, computed, inject, input, viewChild } from '@angular/core';
import { Router } from '@angular/router';
import { ApiClient, OperationData } from '@api/api-client';
import type { PostingRuleCreateRequest, PostingRuleView } from '@api/generated';
import { isUuid } from '@core/documents';
import { TracksUnsavedChanges, UnsavedChanges } from '@core/forms';
import { MfaGate } from '@core/session';
import { relatedData } from '@core/state';
import { isIsoDate } from '@shared/dates';
import { Notifier } from '@shared/notify/notifier';
import { MepPageHeader } from '@ui';
import { PostingRuleForm, RuleStart } from './posting-rule-form';
import { isEventCode, PostingRuleStore } from './posting-rule.store';

/** Thêm quy tắc hạch toán: từ đầu, từ một sự kiện thiếu quy tắc, hoặc chép một quy tắc để đổi từ một ngày. */
@Component({
  selector: 'mep-posting-rule-new-page',
  imports: [MepPageHeader, PostingRuleForm],
  providers: [PostingRuleStore, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header
      title="Thêm quy tắc hạch toán"
      backLink="/accounting/posting-rules"
      backLabel="Quy tắc hạch toán"
    />
    @if (source() !== null && copied.data() === null) {
      @if (copied.failed()) {
        <p role="alert">
          Không mở được quy tắc cần chép.
          <button type="button" class="mep-link-button" (click)="copied.reload()">Thử lại</button>
        </p>
      } @else {
        <p role="status">Đang tải…</p>
      }
    } @else {
      <mep-posting-rule-form
        [start]="start()"
        [busy]="store.saving()"
        [error]="store.error()"
        (submitted)="save($event)"
        (cancelled)="leave()"
      />
    }
  `,
})
export class PostingRuleNewPage implements TracksUnsavedChanges {
  /** Từ `?eventCode=`, `?effectiveFrom=` của trang hạch toán lỗi, hoặc `?from=` là quy tắc được chép. */
  readonly eventCode = input<string>();
  readonly effectiveFrom = input<string>();
  readonly from = input<string>();

  readonly unsaved = inject(UnsavedChanges);
  protected readonly store = inject(PostingRuleStore);
  private readonly api = inject(ApiClient);
  private readonly form = viewChild(PostingRuleForm);
  private readonly router = inject(Router);
  private readonly notifier = inject(Notifier);

  protected readonly source = computed(() => {
    const id = this.from();
    return isUuid(id) ? { id } : null;
  });
  protected readonly copied = relatedData<{ id: string }, PostingRuleView | null>(this.source, [], null, ({ id }) =>
    this.api.get<OperationData, { 200: PostingRuleView }>({ url: '/api/posting-rules/{id}', path: { id } }),
  );
  protected readonly start = computed<RuleStart>(() => {
    const copied = this.copied.data();
    const eventCode = this.eventCode();
    const effectiveFrom = this.effectiveFrom();
    return {
      eventCode: copied?.eventCode ?? (isEventCode(eventCode) ? eventCode : null),
      effectiveFrom: isIsoDate(effectiveFrom) ? effectiveFrom : null,
      description: copied?.description ?? null,
      lines: copied?.lines ?? [],
    };
  });

  constructor() {
    // Hỏi hai lớp ngay khi mở: xác thực thì rời trang, những gì đã nhập sẽ mất.
    void inject(MfaGate).ensure('accounting.posting-rule:create');
  }

  protected save(body: PostingRuleCreateRequest): void {
    this.store.create(body, ({ body: { id } }) => {
      this.form()?.markSaved();
      this.notifier.info({ title: 'Đã lưu quy tắc', detail: 'Chứng từ đang lỗi thì chạy lại ở trang Hạch toán lỗi.' });
      void this.router.navigate(['/accounting/posting-rules', id], { replaceUrl: true });
    });
  }

  protected leave(): void {
    void this.router.navigate(['/accounting/posting-rules']);
  }
}
