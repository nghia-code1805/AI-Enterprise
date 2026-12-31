import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  computed,
  inject,
  Injector,
  input,
  linkedSignal,
  output,
  signal,
} from '@angular/core';
import type { PermissionView } from '@api/generated';
import { APP_MODULES } from '@core/layout';
import { matchesText } from '@shared/text';
import { MepTag } from '@ui';
import { groupPermissions } from './permissions';

/** Ít dòng thế này thì mở sẵn mọi phân hệ. */
const SHORT_LIST = 30;

/**
 * Danh mục quyền xếp theo phân hệ. Đang xem thì chỉ liệt kê quyền vai trò có; đang sửa thì liệt kê tất cả kèm ô chọn. Mỗi quyền hiện
 * bằng câu mô tả của lõi, mã quyền chỉ hiện khi rê chuột.
 */
@Component({
  selector: 'mep-permission-list',
  imports: [MepTag],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="mep-permission-filter" role="search" aria-label="Lọc quyền">
      <input
        type="search"
        class="mep-input"
        placeholder="Tìm quyền"
        aria-label="Tìm quyền"
        autocomplete="off"
        [value]="query()"
        (input)="query.set($any($event.target).value)"
      />
      @if (editable()) {
        <label>
          <input type="checkbox" [checked]="onlyChosen()" (change)="onlyChosen.set($any($event.target).checked)" />
          Chỉ quyền đang chọn
        </label>
      }
      <label>
        <input type="checkbox" [checked]="onlySensitive()" (change)="onlySensitive.set($any($event.target).checked)" />
        Chỉ quyền nhạy cảm
      </label>
    </div>
    @for (group of groups(); track group.module) {
      <section>
        <h3>
          <button
            type="button"
            [attr.aria-expanded]="isOpen(group.module)"
            [attr.aria-controls]="'quyen-' + group.module"
            (click)="toggle(group.module)"
          >
            <span aria-hidden="true">{{ isOpen(group.module) ? '▾' : '▸' }}</span>
            {{ group.label }}
            <span class="mep-muted">{{ group.chosen }} / {{ group.total }} quyền</span>
          </button>
        </h3>
        @if (isOpen(group.module)) {
          <ul [id]="'quyen-' + group.module" [attr.aria-label]="'Quyền ' + group.label">
            @for (permission of group.shown; track permission.code) {
              <li [title]="permission.code">
                @if (editable()) {
                  <label>
                    <input
                      type="checkbox"
                      [checked]="chosen().has(permission.code)"
                      (change)="toggleOne($event, permission)"
                    />
                    {{ permission.description }}
                  </label>
                } @else {
                  <span>{{ permission.description }}</span>
                }
                @if (permission.sensitive) {
                  <mep-tag label="Nhạy cảm" tone="waiting" />
                }
                @if (permission.requiresMfa) {
                  <mep-tag label="Cần hai lớp" tone="info" />
                }
                @if (permission.wholeTenant) {
                  <mep-tag label="Chỉ giao toàn doanh nghiệp" />
                }
              </li>
            }
          </ul>
        }
      </section>
    } @empty {
      <p>{{ filtering() ? 'Không có quyền nào khớp bộ lọc.' : 'Vai trò này chưa có quyền nào.' }}</p>
    }
  `,
  styles: `
    .mep-permission-filter {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 0.5rem 1.25rem;
      margin-bottom: 0.75rem;
    }
    .mep-permission-filter .mep-input {
      width: min(22rem, 100%);
    }
    section {
      border-bottom: 1px solid var(--p-content-border-color, #e2e8f0);
    }
    h3 {
      margin: 0;
      font-size: 1rem;
    }
    h3 button {
      display: flex;
      gap: 0.5rem;
      width: 100%;
      padding: 0.625rem 0;
      border: 0;
      background: none;
      color: inherit;
      font: inherit;
      font-weight: 600;
      text-align: start;
      cursor: pointer;
    }
    h3 button .mep-muted {
      margin-inline-start: auto;
      font-weight: 400;
    }
    ul {
      margin: 0 0 0.75rem;
      padding: 0 0 0 1.5rem;
      list-style: none;
    }
    li {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 0.25rem 0.5rem;
      padding: 0.25rem 0;
    }
  `,
})
export class PermissionList {
  readonly permissions = input.required<readonly PermissionView[]>();
  readonly chosen = input.required<ReadonlySet<string>>();
  readonly editable = input(false);
  /** Bấm vào ô chọn của một quyền; nơi dùng quyết định có đổi hay không. */
  readonly toggled = output<PermissionView>();

  private readonly modules = inject(APP_MODULES);
  private readonly injector = inject(Injector);

  protected readonly query = signal('');
  protected readonly onlyChosen = signal(false);
  protected readonly onlySensitive = signal(false);
  protected readonly filtering = computed(
    () => this.query().trim() !== '' || this.onlySensitive() || (this.editable() && this.onlyChosen()),
  );

  private readonly catalog = computed(() =>
    groupPermissions(this.permissions(), this.modules).map((group) => ({
      ...group,
      label: this.modules.find(({ code }) => code === group.module)?.label ?? group.module,
    })),
  );
  protected readonly groups = computed(() => {
    const chosen = this.chosen();
    const onlyChosen = !this.editable() || this.onlyChosen();
    return this.catalog()
      .map(({ module, label, permissions }) => ({
        module,
        label,
        total: permissions.length,
        chosen: permissions.filter(({ code }) => chosen.has(code)).length,
        shown: permissions.filter(
          ({ code, sensitive, description }) =>
            (!onlyChosen || chosen.has(code)) &&
            (!this.onlySensitive() || sensitive) &&
            matchesText(`${label} ${description}`, this.query()),
        ),
      }))
      .filter(({ shown }) => shown.length > 0);
  });

  /** Đang lọc hoặc ít dòng thì mở hết; người dùng vẫn thu gọn được từng phân hệ. */
  private readonly openAll = computed(
    () => this.filtering() || this.groups().reduce((sum, { shown }) => sum + shown.length, 0) <= SHORT_LIST,
  );
  /** Các phân hệ người dùng đã bấm; bắt đầu lại khi cách mở mặc định đổi. */
  private readonly flipped = linkedSignal<boolean, ReadonlySet<string>>({
    source: this.openAll,
    computation: () => new Set<string>(),
  });

  /** Nơi dùng có thể hỏi lại rồi giữ nguyên lựa chọn: khi đó `chosen` không đổi nên phải tự trả ô về đúng trạng thái. */
  protected toggleOne(event: Event, permission: PermissionView): void {
    const box = event.target as HTMLInputElement;
    this.toggled.emit(permission);
    afterNextRender(() => (box.checked = this.chosen().has(permission.code)), { injector: this.injector });
  }

  protected isOpen(module: string): boolean {
    return this.openAll() !== this.flipped().has(module);
  }

  protected toggle(module: string): void {
    const next = new Set(this.flipped());
    if (!next.delete(module)) {
      next.add(module);
    }
    this.flipped.set(next);
  }
}
