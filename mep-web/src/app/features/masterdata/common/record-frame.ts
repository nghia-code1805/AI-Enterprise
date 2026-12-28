import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { Router } from '@angular/router';
import { MepPageHeader, MepTag } from '@ui';
import { MASTER_STATUS } from './master-status';
import { MasterRecordPage, MasterView } from './record-page';

/**
 * Khung của `MasterRecordPage`: đầu trang, nút Ngừng dùng hoặc Dùng lại, form, nút Sửa, và lý do lõi từ chối.
 *
 * - `fields`: các ô của form, đặt trong `@if (formOpen())`;
 * - `nav`: các thẻ, phía trên nội dung;
 * - còn lại: nội dung lúc xem.
 */
@Component({
  selector: 'mep-record-frame',
  imports: [MepPageHeader, MepTag],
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
      @if (problem(); as problem) {
        <div class="mep-note" role="alert">
          {{ problem.detail }}
          @if (problem.reasons.length > 0) {
            <ul>
              @for (reason of problem.reasons; track $index) {
                <li>{{ reason }}</li>
              }
            </ul>
          }
        </div>
      }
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
export class RecordFrame<V extends MasterView> {
  // eslint-disable-next-line @typescript-eslint/no-explicit-any -- khung chỉ đọc bản ghi và gọi nút, không dựng thân gửi lên
  readonly page = input.required<MasterRecordPage<V, any, any>>();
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

  /** Lý do lõi từ chối, trừ phần đã hiện ở đúng ô của form. */
  protected readonly problem = computed(() => {
    const page = this.page();
    const error = page.store.error();
    if (error === null) {
      return null;
    }
    const shownAtField = (field: string): boolean => page.formOpen() && Object.hasOwn(page.form.controls, field);
    return {
      detail: error.detail,
      reasons: error.errors.filter(({ field }) => !shownAtField(field)).map(({ message }) => message),
    };
  });
}

const capitalize = (text: string): string => text.charAt(0).toUpperCase() + text.slice(1);
