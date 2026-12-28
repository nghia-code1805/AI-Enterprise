import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { TracksUnsavedChanges, UnsavedChanges } from '@core/forms';
import { SessionStore } from '@core/session';
import { MepPageHeader, MepTab, MepTabs, MepTag } from '@ui';
import { USER_STATUS } from '../common/names';
import { UserAccountTab } from './user-account-tab';
import { UserRolesTab } from './user-roles-tab';
import { UserStore } from './user.store';

/**
 * Một người dùng. Liên kết quản trị gửi cho Giám đốc mang sẵn vai trò (`role`) và nơi có hiệu lực (`unit`, trống là toàn doanh
 * nghiệp): mở ra là thấy form giao vai trò đã điền.
 */
@Component({
  selector: 'mep-user-page',
  imports: [MepPageHeader, MepTabs, MepTag, UserAccountTab, UserRolesTab],
  providers: [UserStore, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header
      [title]="store.doc()?.displayName ?? 'Người dùng'"
      backLink="/platform/users"
      backLabel="Người dùng"
    >
      @if (store.doc(); as user) {
        <mep-tag status [label]="statuses[user.status].label" [tone]="statuses[user.status].tone" />
      }
    </mep-page-header>
    @if (store.doc(); as user) {
      <mep-tabs label="Thông tin người dùng" [tabs]="tabs()" [active]="active()" (activeChange)="open($event)" />
      <section role="tabpanel" [id]="'panel-' + active()" [attr.aria-labelledby]="'tab-' + active()">
        @if (active() === 'roles') {
          <mep-user-roles-tab [user]="user" [presetRole]="role()" [presetUnit]="unit()" />
        } @else {
          <mep-user-account-tab [store]="store" [user]="user" />
        }
      </section>
    } @else if (store.error() !== null) {
      <p>
        Không mở được người dùng này.
        <button type="button" class="mep-link-button" (click)="store.reload()">Thử lại</button>
      </p>
    } @else {
      <p role="status">Đang tải…</p>
    }
  `,
})
export class UserPage implements TracksUnsavedChanges {
  /** Từ đường dẫn `:id`. */
  readonly id = input.required<string>();
  readonly role = input<string>();
  readonly unit = input<string>();

  readonly unsaved = inject(UnsavedChanges);
  protected readonly store = inject(UserStore);
  private readonly session = inject(SessionStore);

  protected readonly statuses = USER_STATUS;
  protected readonly tabs = computed<readonly MepTab[]>(() => [
    ...(this.session.can('platform.user-role:read') ? [{ key: 'roles', label: 'Vai trò' }] : []),
    { key: 'account', label: 'Tài khoản' },
  ]);
  private readonly chosen = signal<string | null>(null);
  protected readonly active = computed(() => this.chosen() ?? this.tabs()[0]?.key ?? 'account');

  constructor() {
    effect(() => {
      const id = this.id();
      untracked(() => {
        this.store.load(id);
      });
    });
  }

  protected async open(tab: string): Promise<void> {
    if (await this.unsaved.confirmDiscard()) {
      this.chosen.set(tab);
    }
  }
}
