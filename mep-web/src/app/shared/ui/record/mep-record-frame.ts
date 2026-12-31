import { ChangeDetectionStrategy, Component, computed, inject, input, Signal } from '@angular/core';
import type { FormGroup } from '@angular/forms';
import { Router } from '@angular/router';
import type { ApiError } from '@api/api-error';
import type { MasterStatus } from '@api/generated';
import { capitalize, MASTER_STATUS } from '@shared/records';
import { MepPageHeader } from '../layout/mep-page-header';
import { MepProblemNote } from '../problem-note/mep-problem-note';
import { MepTag } from '../tag/mep-tag';

/** Phần của `MasterRecordPage` (`core/records`) mà khung dùng. */
export interface MepRecordFramePage {
  store: {
    doc: Signal<{ code: string; name: string; status: MasterStatus } | null>;
    error: Signal<ApiError | null>;
    saving: Signal<boolean>;
    idle: Signal<boolean>;
    reload(): void;
  };
  meta: Signal<{ noun: string; list: string; listLabel: string }>;
  form: FormGroup;
  creating: Signal<boolean>;
  editing: Signal<boolean>;
  formOpen: Signal<boolean>;
  canUpdate: Signal<boolean>;
  startEditing(): void;
  cancel(): unknown;
  submit(): void;
  setStatus(status: MasterStatus): void;
}

/**
 * Khung của `MasterRecordPage`: đầu trang, nút Ngừng dùng hoặc Dùng lại, form, nút Sửa, và lý do lõi từ chối.
 *
 * - `fields`: các ô của form, đặt trong `@if (formOpen())`;
 * - `nav`: các thẻ, phía trên nội dung;
 * - còn lại: nội dung lúc xem.
 */
@Component({
  selector: 'mep-record-frame',
  imports: [MepPageHeader, MepTag, MepProblemNote],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @let record = page().store.doc();
    @let meta = page().meta();
    <mep-page-header [title]="title()" [backLink]="back()" [backLabel]="meta.listLabel">
      @if (record !== null && !page().creating()) {
        <mep-tag status [label]="statuses[record.status].label" [tone]="statuses[record.status].tone" />
      }
      <ng-container actions>
        @if (record !== null && !page().creating() && page().canUpdate()) {
          <button
            type="button"
            class="mep-button mep-button-secondary"
            [disabled]="!page().store.idle() || page().editing()"
            (click)="page().setStatus(record.status === 'ACTIVE' ? 'INACTIVE' : 'ACTIVE')"
          >
            {{ record.status === 'ACTIVE' ? 'Ngừng dùng' : 'Dùng lại' }}
          </button>
        }
      </ng-container>
      <mep-problem-note [error]="page().store.error()" [shownFields]="shownFields()" />
    </mep-page-header>
    @if (record !== null || page().creating()) {
      <ng-content select="[nav]" />
      @if (page().formOpen() && editable()) {
        <form novalidate (submit)="$event.preventDefault(); page().submit()">
          <ng-content select="[fields]" />
          <div class="mep-form-actions">
            <button type="submit" class="mep-button" [disabled]="page().store.saving()">
              {{ page().store.saving() ? 'Đang lưu…' : 'Lưu' }}
            </button>
            <button
              type="button"
              class="mep-button mep-button-secondary"
              [disabled]="page().store.saving()"
              (click)="page().cancel()"
            >
              Hủy bỏ
            </button>
          </div>
        </form>
      } @else {
        <ng-content />
        @if (editable() && page().canUpdate()) {
          <div class="mep-form-actions">
            <button type="button" class="mep-button" [disabled]="!page().store.idle()" (click)="page().startEditing()">
              Sửa
            </button>
          </div>
        }
      }
    } @else if (page().store.error()) {
      <p>
        Không mở được {{ meta.noun }} này.
        <button type="button" class="mep-link-button" (click)="page().store.reload()">Thử lại</button>
      </p>
    } @else {
      <p role="status">Đang tải…</p>
    }
  `,
})
export class MepRecordFrame {
  readonly page = input.required<MepRecordFramePage>();
  /** Thẻ đang mở là thẻ thông tin chung: hiện nút Sửa, hoặc form. */
  readonly editable = input(true);

  private readonly router = inject(Router);
  protected readonly statuses = MASTER_STATUS;

  protected readonly back = computed(() => this.router.parseUrl(this.page().meta().list));
  protected readonly title = computed(() => {
    const page = this.page();
    const { noun } = page.meta();
    const record = page.store.doc();
    if (page.creating()) {
      return `Thêm ${noun}`;
    }
    return record === null ? capitalize(noun) : `${record.code} · ${record.name}`;
  });

  protected readonly shownFields = computed(() =>
    this.page().formOpen() ? Object.keys(this.page().form.controls) : [],
  );
}
