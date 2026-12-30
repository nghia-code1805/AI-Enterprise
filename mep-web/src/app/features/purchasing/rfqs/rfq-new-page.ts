import {
  ChangeDetectionStrategy,
  Component,
  computed,
  effect,
  inject,
  input,
  untracked,
  viewChild,
} from '@angular/core';
import { Router } from '@angular/router';
import type { RfqCreateRequest } from '@api/generated';
import { TracksUnsavedChanges, UnsavedChanges } from '@core/forms';
import { Notifier } from '@shared/notify/notifier';
import { MepPageHeader } from '@ui';
import { isUuid } from '../common/lines';
import { RequisitionStore } from '../requisitions/requisition.store';
import { RfqForm } from './rfq-form';
import { RfqStore } from './rfq.store';

/** Lập yêu cầu báo giá: từ trống, hoặc từ đề nghị mua nêu ở `?requisitionId=`. */
@Component({
  selector: 'mep-rfq-new-page',
  imports: [MepPageHeader, RfqForm],
  providers: [RfqStore, RequisitionStore, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header [title]="title()" backLink="/purchasing/rfqs" backLabel="Yêu cầu báo giá" />
    @if (!fromRequisition() || requisitions.doc() !== null) {
      <mep-rfq-form
        [requisition]="fromRequisition() ? requisitions.doc() : null"
        [busy]="store.saving()"
        [error]="store.error()"
        (created)="save($event)"
        (cancelled)="leave()"
      />
    } @else if (requisitions.error(); as error) {
      <p role="alert">
        Không mở được đề nghị mua. {{ error.detail }}
        <button type="button" class="mep-link-button" (click)="requisitions.reload()">Thử lại</button>
      </p>
    } @else {
      <p role="status">Đang tải đề nghị mua…</p>
    }
  `,
})
export class RfqNewPage implements TracksUnsavedChanges {
  /** Từ `?requisitionId=`. */
  readonly requisitionId = input<string>();

  readonly unsaved = inject(UnsavedChanges);
  protected readonly store = inject(RfqStore);
  protected readonly requisitions = inject(RequisitionStore);
  private readonly form = viewChild(RfqForm);
  private readonly router = inject(Router);
  private readonly notifier = inject(Notifier);

  protected readonly fromRequisition = computed(() => isUuid(this.requisitionId()));
  protected readonly title = computed(() => {
    const requisition = this.fromRequisition() ? this.requisitions.doc() : null;
    return requisition === null ? 'Lập yêu cầu báo giá' : `Hỏi giá theo ${requisition.docNo ?? 'đề nghị mua'}`;
  });

  constructor() {
    effect(() => {
      const id = this.requisitionId();
      if (isUuid(id)) {
        untracked(() => this.requisitions.load(id));
      }
    });
  }

  protected save(value: RfqCreateRequest): void {
    this.store.create(value, ({ body }) => {
      this.form()?.markSaved();
      this.notifier.info({ title: 'Đã lập yêu cầu báo giá', detail: 'Có báo giá của nơi nào thì ghi vào nơi đó.' });
      void this.router.navigate(['/purchasing/rfqs', body.id], { replaceUrl: true });
    });
  }

  protected leave(): void {
    void this.router.navigate(['/purchasing/rfqs']);
  }
}
