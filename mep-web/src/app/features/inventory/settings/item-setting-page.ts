import { ChangeDetectionStrategy, Component, effect, inject, input, untracked, viewChild } from '@angular/core';
import { Router } from '@angular/router';
import type { ItemWarehouseSettingWriteRequest } from '@api/generated';
import { TracksUnsavedChanges, UnsavedChanges } from '@core/forms';
import { Notifier } from '@shared/notify/notifier';
import { MepPageHeader, MepProblemNote, MepRef } from '@ui';
import { ItemSettingForm } from './item-setting-form';
import { ItemSettingStore, settingId } from './item-setting.store';

const LIST = '/inventory/settings';

/** Cấu hình của một mặt hàng ở một kho. Mở là sửa ngay: trang chỉ có ba ô. */
@Component({
  selector: 'mep-item-setting-page',
  imports: [ItemSettingForm, MepPageHeader, MepProblemNote, MepRef],
  providers: [ItemSettingStore, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Cấu hình mặt hàng ở kho" [backLink]="list" backLabel="Cấu hình kho" />
    @if (store.doc(); as setting) {
      <mep-problem-note [error]="store.error()" [shownFields]="fields" />
      <dl class="mep-facts">
        <div>
          <dt>Mặt hàng</dt>
          <dd><mep-ref kind="ITEM" [id]="setting.itemId" /></dd>
        </div>
        <div>
          <dt>Kho</dt>
          <dd><mep-ref kind="WAREHOUSE" [id]="setting.warehouseId" /></dd>
        </div>
      </dl>
      <mep-item-setting-form
        [setting]="setting"
        [busy]="store.saving()"
        [error]="store.error()"
        (submitted)="save($event)"
        (cancelled)="leave()"
      />
    } @else if (store.error(); as error) {
      <p role="alert">
        Không mở được cấu hình. {{ error.detail }}
        <button type="button" class="mep-link-button" (click)="store.reload()">Thử lại</button>
      </p>
    } @else {
      <p role="status">Đang tải…</p>
    }
  `,
})
export class ItemSettingPage implements TracksUnsavedChanges {
  /** Từ đường dẫn. */
  readonly warehouseId = input.required<string>();
  readonly itemId = input.required<string>();

  readonly unsaved = inject(UnsavedChanges);
  protected readonly store = inject(ItemSettingStore);
  private readonly form = viewChild(ItemSettingForm);
  private readonly router = inject(Router);
  private readonly notifier = inject(Notifier);

  protected readonly list = LIST;
  protected readonly fields = ['fixedLocationId', 'minQuantity', 'expiryWarningDays'];

  constructor() {
    effect(() => {
      const id = settingId(this.warehouseId(), this.itemId());
      untracked(() => {
        this.store.load(id);
        this.store.beginEdit();
      });
    });
  }

  protected save(value: ItemWarehouseSettingWriteRequest): void {
    this.store.save(value, () => {
      this.form()?.markSaved();
      this.notifier.info({ title: 'Đã lưu cấu hình' });
      this.leave();
    });
  }

  protected leave(): void {
    void this.router.navigate([LIST]);
  }
}
