import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { RouterLink } from '@angular/router';
import { MfaGate, SessionStore } from '@core/session';
import { askThen } from '@shared/notify/ask-then';
import { Notifier } from '@shared/notify/notifier';
import { MepProblemNote } from '@ui';
import { SettingStore } from './setting.store';

const UPDATE = 'platform.tenant-setting:update';

/** Công tắc cho phép Giám đốc duyệt chứng từ mà chính mình đã sửa, gửi duyệt hoặc trả về (ADR 0022). */
@Component({
  selector: 'mep-director-exception-setting',
  imports: [MepProblemNote, RouterLink],
  providers: [SettingStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h3>Cho phép Giám đốc duyệt bằng ngoại lệ</h3>
    <p class="mep-muted">
      Bật thì Giám đốc duyệt được cả chứng từ mà chính mình đã sửa, gửi duyệt hoặc trả về, và phải ghi lý do. Chứng từ
      do Giám đốc lập thì vẫn cần người khác duyệt.
      @if (seesExceptions()) {
        Mỗi lần dùng đều hiện ở trang <a class="mep-link-button" routerLink="/platform/exceptions">Ngoại lệ</a>.
      }
    </p>
    @if (store.doc(); as setting) {
      <p>
        <strong>{{ on() ? 'Đang bật' : 'Đang tắt' }}</strong>
        @if (canUpdate()) {
          <button
            type="button"
            class="mep-link-button"
            [attr.aria-label]="(on() ? 'Tắt' : 'Bật') + ' ngoại lệ của Giám đốc'"
            [disabled]="!store.idle()"
            (click)="toggle()"
          >
            {{ on() ? 'Tắt' : 'Bật' }}
          </button>
        }
      </p>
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
export class DirectorExceptionSetting {
  protected readonly store = inject(SettingStore);
  private readonly session = inject(SessionStore);
  private readonly mfa = inject(MfaGate);
  private readonly notifier = inject(Notifier);

  protected readonly on = computed(() => this.store.doc()?.value === 'true');
  protected readonly canUpdate = computed(() => this.session.can(UPDATE));
  protected readonly seesExceptions = computed(() => this.session.can('platform.separation-exception:read'));

  constructor() {
    this.store.load('director-exception');
  }

  protected async toggle(): Promise<void> {
    if (!(await this.mfa.ensure(UPDATE))) {
      return;
    }
    const next = !this.on();
    askThen(
      this.notifier,
      {
        title: next ? 'Bật ngoại lệ của Giám đốc?' : 'Tắt ngoại lệ của Giám đốc?',
        message: next
          ? 'Từ lúc này Giám đốc duyệt được chứng từ mà mình đã sửa, gửi duyệt hoặc trả về, kèm lý do.'
          : 'Từ lúc này các chứng từ đó phải do người khác duyệt.',
        acceptLabel: next ? 'Bật' : 'Tắt',
      },
      this.store.doc,
      this.store.idle,
      () => {
        this.store.save(String(next), () => {
          this.notifier.info({ title: next ? 'Đã bật ngoại lệ của Giám đốc' : 'Đã tắt ngoại lệ của Giám đốc' });
        });
      },
    );
  }
}
