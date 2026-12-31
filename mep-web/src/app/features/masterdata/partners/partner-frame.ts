import { ChangeDetectionStrategy, Component, computed, input, viewChild } from '@angular/core';
import { MepPageHeader, MepProblemNote, MepRef, MepTabs, MepTag } from '@ui';
import { capitalize } from '@shared/records';
import { PartnerBankTab } from './bank-tab';
import { PartnerIdentityTab } from './identity-tab';
import type { PartnerView } from './partner';
import { PartnerForm, PartnerFormValue } from './partner-form';
import type { PartnerPage } from './partner-page';
import { PARTNER_STATUS } from './partner-status';

/**
 * Khung của `PartnerPage`: đầu trang, các nút duyệt, hủy, ngừng dùng, và ba thẻ chung (thông tin, đổi tên và mã số thuế, tài khoản ngân
 * hàng). Nội dung đặt trong thẻ này là của các thẻ riêng; trang tự bọc `@if (active() === …)`.
 */
@Component({
  selector: 'mep-partner-frame',
  imports: [MepPageHeader, MepRef, MepTabs, MepTag, PartnerBankTab, PartnerForm, PartnerIdentityTab, MepProblemNote],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @let view = page();
    @if (view.creating()) {
      <mep-page-header [title]="'Thêm ' + view.meta.noun" [backLink]="view.meta.path" [backLabel]="view.meta.label">
        <p class="mep-note">
          Lưu xong, {{ view.meta.noun }} ở trạng thái “Chờ duyệt” cho tới khi một người khác duyệt.
        </p>
      </mep-page-header>
      <mep-partner-form
        [busy]="view.store.saving()"
        [error]="view.store.error()"
        (submitted)="save($event)"
        (cancelled)="view.cancelForm()"
      />
    } @else if (view.store.doc(); as partner) {
      <mep-page-header
        [backLink]="view.meta.path"
        [backLabel]="view.meta.label"
        [title]="partner.code + ' · ' + partner.name"
      >
        <mep-tag status [label]="statuses[partner.status].label" [tone]="statuses[partner.status].tone" />
        <ng-container actions>
          @if (view.can().approve) {
            <button type="button" class="mep-button" [disabled]="!view.ready()" (click)="view.act('approve')">
              Duyệt
            </button>
          }
          @if (view.can().cancel) {
            <button
              type="button"
              class="mep-button mep-button-danger"
              [disabled]="!view.ready()"
              (click)="view.act('cancel')"
            >
              Hủy {{ view.meta.noun }}
            </button>
          }
          @if (view.can().deactivate) {
            <button
              type="button"
              class="mep-button mep-button-secondary"
              [disabled]="!view.ready()"
              (click)="view.act('deactivate')"
            >
              Ngừng dùng
            </button>
          }
          @if (view.can().reactivate) {
            <button
              type="button"
              class="mep-button mep-button-secondary"
              [disabled]="!view.ready()"
              (click)="view.act('reactivate')"
            >
              Dùng lại
            </button>
          }
        </ng-container>
        @if (view.blockedReason(); as reason) {
          <p class="mep-note" data-testid="approve-blocked">{{ reason }}</p>
        }
        @if (!view.editing() && view.active() === 'info') {
          <mep-problem-note [error]="view.store.error()" />
        }
      </mep-page-header>
      <mep-tabs
        [label]="'Thông tin ' + view.meta.noun"
        [tabs]="view.tabs()"
        [active]="view.active()"
        (activeChange)="view.open($event)"
      />
      <section role="tabpanel" [id]="'panel-' + view.active()" [attr.aria-labelledby]="'tab-' + view.active()">
        <ng-content />
        @switch (view.active()) {
          @case ('identity') {
            <mep-partner-identity-tab [partner]="partner" (changed)="view.store.reload()" />
          }
          @case ('bank') {
            <mep-partner-bank-tab [partner]="partner" />
          }
          @case ('info') {
            @if (view.editing()) {
              <mep-partner-form
                [partner]="partner"
                [busy]="view.store.saving()"
                [error]="view.store.error()"
                (submitted)="save($event)"
                (cancelled)="view.cancelForm()"
              />
            } @else {
              <dl class="mep-facts">
                <div>
                  <dt>Mã số thuế</dt>
                  <dd>{{ partner.taxCode ?? '—' }}</dd>
                </div>
                <div>
                  <dt>Địa chỉ</dt>
                  <dd>{{ partner.address ?? '—' }}</dd>
                </div>
                <div>
                  <dt>Số ngày được nợ</dt>
                  <dd>{{ partner.paymentTermDays }}</dd>
                </div>
                @if (view.meta.kind === 'SUPPLIER') {
                  <div>
                    <dt>Đánh giá (1–5)</dt>
                    <dd>{{ partner.rating ?? '—' }}</dd>
                  </div>
                }
                <div>
                  <dt>Người tạo</dt>
                  <dd><mep-ref kind="USER" [id]="partner.createdBy" /></dd>
                </div>
                <div>
                  <dt>Người duyệt</dt>
                  <dd><mep-ref kind="USER" [id]="partner.approvedBy" /></dd>
                </div>
              </dl>
              @if (view.can().edit) {
                <div class="mep-form-actions">
                  <button
                    type="button"
                    class="mep-button"
                    [disabled]="!view.store.idle()"
                    (click)="view.startEditing()"
                  >
                    Sửa
                  </button>
                </div>
              }
            }
          }
        }
      </section>
    } @else if (view.store.error(); as error) {
      <mep-page-header [title]="title()" [backLink]="view.meta.path" [backLabel]="view.meta.label" />
      <p role="alert">
        Không mở được {{ view.meta.noun }}. {{ error.detail }}
        <button type="button" class="mep-link-button" (click)="view.store.reload()">Thử lại</button>
      </p>
    } @else {
      <p role="status">Đang tải…</p>
    }
  `,
})
export class PartnerFrame<V extends PartnerView> {
  readonly page = input.required<PartnerPage<V>>();
  private readonly form = viewChild(PartnerForm);

  protected readonly statuses = PARTNER_STATUS;
  protected readonly title = computed(() => capitalize(this.page().meta.noun));

  protected save(value: PartnerFormValue): void {
    this.page().submit(value, () => this.form()?.markSaved());
  }
}
