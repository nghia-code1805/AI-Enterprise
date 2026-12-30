import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  effect,
  ElementRef,
  inject,
  Injector,
  input,
  signal,
  untracked,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, ReactiveFormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { ApiClient, OperationData } from '@api/api-client';
import type { PermissionView, RoleView } from '@api/generated';
import { ErrorPresenter } from '@core/errors';
import { focusFirstError, showFormErrors, TracksUnsavedChanges, UnsavedChanges } from '@core/forms';
import { MfaGate, SessionStore } from '@core/session';
import { textOrNull, trimmedLength } from '@shared/forms';
import { Notifier } from '@shared/notify/notifier';
import { MepField, MepPageHeader, MepProblemNote, MepTab, MepTabs, MepTextInput } from '@ui';
import { EFFECT_NOTE } from '../common/names';
import { DirectorLink } from '../common/director-link';
import { PermissionList } from './permission-list';
import { changeOf, dependentsOf, readFor } from './permissions';
import { RoleHoldersTab } from './role-holders-tab';
import { PermissionCatalog, RoleStore } from './role.store';

const CONFLICT = 'MEP-PLT-DUTY-CONFLICT';
const CONFIRM = 'platform.user-role:approve';
/** Dài hơn thế này thì máy chủ web có thể từ chối địa chỉ. */
const MAX_LINK_LENGTH = 4_000;

/**
 * Lập mới (`id` trống, `?from=` là sao chép từ một vai trò) và chi tiết một vai trò. Liên kết quản trị gửi cho Giám đốc mang phần thay
 * đổi (`add`, `drop`): mở ra là thấy form đã chọn sẵn, chỉ còn nhập lý do.
 */
@Component({
  selector: 'mep-role-page',
  imports: [
    ReactiveFormsModule,
    DirectorLink,
    MepField,
    MepPageHeader,
    MepProblemNote,
    MepTabs,
    MepTextInput,
    PermissionList,
    RoleHoldersTab,
    RouterLink,
  ],
  providers: [PermissionCatalog, RoleStore, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @let role = store.doc();
    <mep-page-header [title]="title()" backLink="/platform/roles" backLabel="Vai trò">
      @if (role !== null && !creating()) {
        <p>{{ role.holders === 0 ? 'Chưa giao cho ai.' : role.holders + ' người đang giữ.' }}</p>
        @if (role.dutyConflicts.length > 0 && !editing()) {
          <div class="mep-note" data-testid="role-conflicts">
            Một mình vai trò này đã làm được cả hai phía của việc cần tách cho hai người, nên giao cho ai cũng cần Giám
            đốc cho phép:
            <ul>
              @for (pair of role.dutyConflicts; track pair.code) {
                <li>{{ pair.title }}</li>
              }
            </ul>
          </div>
        }
      }
      <ng-container actions>
        @if (role !== null && !creating() && !editing()) {
          @if (canCreate()) {
            <a
              class="mep-button mep-button-secondary"
              routerLink="/platform/roles/new"
              [queryParams]="{ from: role.id }"
            >
              Sao chép
            </a>
          }
          @if (canDelete()) {
            <button
              type="button"
              class="mep-button mep-button-danger"
              [disabled]="!store.idle()"
              (click)="remove(role)"
            >
              Xóa
            </button>
          }
          @if (canUpdate()) {
            <button type="button" class="mep-button" [disabled]="!store.idle()" (click)="startEditing()">Sửa</button>
          }
        }
      </ng-container>
      @if (!formOpen()) {
        <mep-problem-note [error]="store.error()" />
      }
    </mep-page-header>
    @if (catalog.error(); as error) {
      <p role="alert">
        Không tải được danh mục quyền. {{ error.detail }}
        <button type="button" class="mep-link-button" (click)="catalog.load()">Thử lại</button>
      </p>
    }
    @if (copying()) {
      <p role="status">Đang tải…</p>
    } @else if (creating() || role !== null) {
      @if (!creating()) {
        <mep-tabs label="Thông tin vai trò" [tabs]="tabs()" [active]="active()" (activeChange)="open($event)" />
      }
      @if (active() === 'holders' && role !== null) {
        <section role="tabpanel" id="panel-holders" aria-labelledby="tab-holders">
          <mep-role-holders-tab [roleId]="role.id" />
        </section>
      } @else if (formOpen()) {
        <form [formGroup]="form" novalidate [attr.id]="creating() ? null : 'panel-permissions'" (ngSubmit)="submit()">
          <div class="mep-form-grid">
            <mep-field label="Tên vai trò" required [control]="form.controls.name">
              <mep-text-input formControlName="name" [maxLength]="100" />
            </mep-field>
            <mep-field class="mep-form-wide" label="Mô tả" [control]="form.controls.description">
              <mep-text-input formControlName="description" [maxLength]="2000" [rows]="2" />
            </mep-field>
          </div>
          <h2>Quyền</h2>
          <p class="mep-muted">Chọn quyền lập, sửa hay duyệt thì quyền xem tương ứng được chọn theo.</p>
          @if (catalog.permissions(); as permissions) {
            <mep-permission-list
              [editable]="true"
              [permissions]="permissions"
              [chosen]="chosen()"
              (toggled)="toggle($event)"
            />
          } @else if (catalog.error() === null) {
            <p role="status">Đang tải…</p>
          }
          @if (needsReason()) {
            <div class="mep-form-grid">
              <mep-field
                class="mep-form-wide"
                label="Lý do cho phép ngoại lệ"
                required
                [control]="form.controls.reason"
                hint="Được lưu lại cùng tên bạn để kiểm tra về sau."
              >
                <mep-text-input formControlName="reason" [maxLength]="2000" [rows]="2" />
              </mep-field>
            </div>
          }
          @if (conflicts(); as pairs) {
            <div class="mep-note mep-conflict" role="alert">
              Thay đổi này làm người đang giữ vai trò có cả hai phía của việc cần tách cho hai người:
              <ul>
                @for (pair of pairs; track $index) {
                  <li>{{ pair }}</li>
                }
              </ul>
              @if (canConfirm()) {
                Muốn vẫn lưu thì nhập lý do rồi bấm “Lưu và cho phép ngoại lệ”.
              } @else if (shareLink(); as link) {
                Chỉ Giám đốc cho phép ngoại lệ được. Gửi liên kết này cho Giám đốc, mở ra là đúng vai trò và đúng các
                quyền vừa đổi:
                <mep-director-link [link]="link" />
              } @else {
                Chỉ Giám đốc cho phép ngoại lệ được. Thay đổi này quá nhiều để gửi bằng liên kết: hãy lưu từng phần nhỏ
                hơn, hoặc tách thành một vai trò khác.
              }
            </div>
          } @else {
            <mep-problem-note [error]="store.error()" [shownFields]="['name', 'description']" />
          }
          <div class="mep-form-actions mep-role-actions">
            <button type="submit" class="mep-button" [disabled]="store.saving() || catalog.permissions() === null">
              {{ store.saving() ? 'Đang lưu…' : needsReason() ? 'Lưu và cho phép ngoại lệ' : 'Lưu' }}
            </button>
            <button
              type="button"
              class="mep-button mep-button-secondary"
              [disabled]="store.saving()"
              (click)="cancel()"
            >
              Hủy bỏ
            </button>
            <span class="mep-muted" role="status">{{ changeText() }}</span>
          </div>
        </form>
      } @else if (role !== null) {
        <section role="tabpanel" id="panel-permissions" aria-labelledby="tab-permissions">
          @if (role.description !== null) {
            <p>{{ role.description }}</p>
          }
          @if (catalog.permissions(); as permissions) {
            <mep-permission-list [permissions]="permissions" [chosen]="held()" />
          } @else if (catalog.error() === null) {
            <p role="status">Đang tải…</p>
          }
        </section>
      }
    } @else if (store.error() !== null) {
      <p>
        Không mở được vai trò này.
        <button type="button" class="mep-link-button" (click)="store.reload()">Thử lại</button>
      </p>
    } @else {
      <p role="status">Đang tải…</p>
    }
  `,
  styles: `
    .mep-role-actions {
      position: sticky;
      bottom: 0;
      align-items: center;
      padding-block: 0.75rem;
      background: var(--p-content-background, #fff);
    }
  `,
})
export class RolePage implements TracksUnsavedChanges {
  /** Từ đường dẫn `:id`; trang lập mới không có. */
  readonly id = input<string>();
  readonly from = input<string>();
  readonly add = input<string>();
  readonly drop = input<string>();

  readonly unsaved = inject(UnsavedChanges);
  protected readonly store = inject(RoleStore);
  protected readonly catalog = inject(PermissionCatalog);
  private readonly api = inject(ApiClient);
  private readonly session = inject(SessionStore);
  private readonly mfa = inject(MfaGate);
  private readonly notifier = inject(Notifier);
  private readonly presenter = inject(ErrorPresenter);
  private readonly router = inject(Router);
  private readonly destroyRef = inject(DestroyRef);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef).nativeElement;
  private readonly injector = inject(Injector);

  protected readonly creating = computed(() => this.id() === undefined);
  protected readonly editing = signal(false);
  /** Đang tải vai trò gốc để sao chép: chưa mở form, kẻo ghi đè những gì vừa nhập. */
  protected readonly copying = signal(false);
  protected readonly formOpen = computed(() => this.creating() || this.editing());
  protected readonly canCreate = computed(() => this.session.can('platform.role:create'));
  protected readonly canUpdate = computed(() => this.session.can('platform.role:update'));
  protected readonly canConfirm = computed(() => this.session.can(CONFIRM));
  protected readonly canDelete = computed(() => {
    const role = this.store.doc();
    return this.session.can('platform.role:cancel') && role?.holders === 0 && !role.inApprovalFlow;
  });
  protected readonly title = computed(() => (this.creating() ? 'Thêm vai trò' : (this.store.doc()?.name ?? 'Vai trò')));

  protected readonly tabs = computed<readonly MepTab[]>(() => [
    { key: 'permissions', label: 'Quyền' },
    ...(['platform.user:read', 'platform.user-role:read'].every((code) => this.session.can(code))
      ? [{ key: 'holders', label: 'Người đang giữ' }]
      : []),
  ]);
  protected readonly active = signal('permissions');

  protected readonly form = new FormGroup({
    name: new FormControl<string | null>(null, trimmedLength(1, 100)),
    description: new FormControl<string | null>(null, trimmedLength(0, 2000)),
    reason: new FormControl<string | null>(null),
  });
  /** Các quyền đang chọn trên form, và các quyền trước khi sửa. */
  protected readonly chosen = signal<ReadonlySet<string>>(new Set());
  private readonly before = signal<readonly string[]>([]);
  protected readonly held = computed<ReadonlySet<string>>(() => new Set(this.store.doc()?.permissions ?? []));
  private readonly known = computed<ReadonlySet<string>>(
    () => new Set((this.catalog.permissions() ?? []).map(({ code }) => code)),
  );
  private readonly change = computed(() => changeOf(this.before(), this.chosen()));
  protected readonly changeText = computed(() => {
    const { added, removed } = this.change();
    if (this.creating()) {
      return `Đang chọn ${String(this.chosen().size)} quyền`;
    }
    const parts = [
      ...(added.length > 0 ? [`thêm ${String(added.length)} quyền`] : []),
      ...(removed.length > 0 ? [`bỏ ${String(removed.length)} quyền`] : []),
    ];
    return parts.length === 0 ? 'Chưa đổi quyền nào' : parts.join(', ').replace(/^./, (first) => first.toUpperCase());
  });

  protected readonly conflicts = computed(() => {
    const error = this.store.error();
    return error?.code === CONFLICT ? error.errors.map(({ message }) => message) : null;
  });
  /** Giám đốc không có quyền sửa vai trò, chỉ sửa kèm ngoại lệ, nên luôn phải có lý do. */
  protected readonly needsReason = computed(
    () => !this.creating() && this.canConfirm() && (this.conflicts() !== null || !this.canUpdate()),
  );
  /** `null` khi thay đổi dài quá một địa chỉ trang. */
  protected readonly shareLink = computed(() => {
    const { added, removed } = this.change();
    const tree = this.router.createUrlTree(['/platform/roles', this.id() ?? ''], {
      queryParams: { add: added.join(',') || null, drop: removed.join(',') || null },
    });
    return this.router.serializeUrl(tree).length > MAX_LINK_LENGTH ? null : tree;
  });

  constructor() {
    this.catalog.load();
    this.unsaved.track(
      () =>
        this.formOpen() &&
        (this.form.dirty || this.change().added.length > 0 || this.change().removed.length > 0) &&
        !this.done,
      this.destroyRef,
    );
    effect(() => {
      const id = this.id();
      const from = this.from();
      untracked(() => {
        if (id !== undefined) {
          this.store.load(id);
          return;
        }
        // Hỏi hai lớp ngay khi mở: xác thực thì rời trang, những gì đã nhập sẽ mất.
        void this.mfa.ensure('platform.role:create');
        if (from !== undefined) {
          this.copy(from);
        }
      });
    });
    let linkOpened = false;
    effect(() => {
      const role = this.store.doc();
      if (role === null || this.creating()) {
        return;
      }
      untracked(() => {
        if (this.editing()) {
          // Trong lúc sửa bản ghi chỉ đổi khi người dùng chọn tải lại (xem `withRecord`).
          this.fill(role);
        } else if (!linkOpened && (this.add() ?? this.drop()) !== undefined) {
          linkOpened = true;
          void this.openFromLink(role);
        }
      });
    });
    // Danh mục quyền dài và thanh nút luôn dính ở cuối: không cuộn tới thì người dùng không thấy lý do nằm ở dưới.
    effect(() => {
      if (this.conflicts() !== null) {
        afterNextRender(() => this.host.querySelector('.mep-conflict')?.scrollIntoView({ block: 'center' }), {
          injector: this.injector,
        });
      }
    });
    effect(() => {
      const error = this.store.error();
      if (error !== null && untracked(this.formOpen)) {
        showFormErrors(this.form, error, { 'MEP-PLT-ROLE-NAME-TAKEN': 'name' });
        focusFirstError(this.host, this.injector);
      }
    });
  }

  /** Đã lưu và đang rời trang: không hỏi bỏ thay đổi nữa. */
  private done = false;

  protected async startEditing(): Promise<boolean> {
    const role = this.store.doc();
    if (role === null || !(await this.mfa.ensure(this.canUpdate() ? 'platform.role:update' : CONFIRM))) {
      return false;
    }
    this.store.beginEdit();
    this.fill(role);
    this.active.set('permissions');
    this.editing.set(true);
    return true;
  }

  protected toggle(permission: PermissionView): void {
    const { code } = permission;
    const chosen = this.chosen();
    if (!chosen.has(code)) {
      const read = readFor(code, this.known());
      this.choose([...chosen, code, ...(read === null ? [] : [read])]);
      return;
    }
    const dependents = dependentsOf(code, chosen, this.known());
    const without = (dropped: readonly string[]): string[] => Array.from(chosen).filter((c) => !dropped.includes(c));
    if (dependents.length === 0) {
      this.choose(without([code]));
      return;
    }
    const names = (this.catalog.permissions() ?? [])
      .filter((p) => dependents.includes(p.code))
      .map(({ description }) => `“${description}”`);
    this.notifier
      .ask({
        title: `Bỏ quyền xem và ${String(dependents.length)} quyền đi kèm?`,
        message: `Không xem được thì cũng không dùng được: ${names.join(', ')}.`,
        acceptLabel: 'Bỏ tất cả',
      })
      .subscribe((answer) => {
        if (answer !== null) {
          this.choose(without([code, ...dependents]));
        }
      });
  }

  protected submit(): void {
    const { reason, name, description } = this.form.controls;
    reason.setValidators(this.needsReason() ? trimmedLength(1, 2000) : null);
    // Lỗi của lần gửi trước không chặn lần này.
    for (const control of [reason, name, description]) {
      control.updateValueAndValidity({ emitEvent: false });
    }
    this.form.markAllAsTouched();
    if (this.store.saving()) {
      return;
    }
    if (this.form.invalid) {
      focusFirstError(this.host, this.injector);
      return;
    }
    const role = this.store.doc();
    const { added, removed } = this.change();
    if (this.creating() || role === null || added.length + removed.length === 0) {
      this.send();
      return;
    }
    const people =
      role.holders === 0 ? 'Chưa ai giữ vai trò này.' : `Áp dụng cho ${String(role.holders)} người đang giữ.`;
    this.notifier
      .ask({
        title: `${this.changeText()}?`,
        message: `${people} ${EFFECT_NOTE}`,
        acceptLabel: 'Lưu',
      })
      .subscribe((answer) => {
        if (answer !== null && !this.store.saving() && this.editing()) {
          this.send();
        }
      });
  }

  protected async cancel(): Promise<void> {
    if (this.creating()) {
      void this.router.navigateByUrl('/platform/roles');
    } else if (await this.unsaved.confirmDiscard()) {
      this.closeForm();
    }
  }

  protected async open(tab: string): Promise<void> {
    if (await this.unsaved.confirmDiscard()) {
      this.closeForm();
      this.active.set(tab);
    }
  }

  protected async remove(role: RoleView): Promise<void> {
    if (!(await this.mfa.ensure('platform.role:cancel'))) {
      return;
    }
    this.notifier
      .ask({
        title: `Xóa vai trò ${role.name}?`,
        message: 'Xóa rồi không lấy lại được. Muốn dùng lại thì phải tạo mới và chọn lại từng quyền.',
        acceptLabel: 'Xóa',
        danger: true,
      })
      .subscribe((answer) => {
        if (answer !== null && this.store.idle()) {
          this.store.remove(() => {
            this.notifier.info({ title: 'Đã xóa vai trò', detail: role.name });
            void this.router.navigateByUrl('/platform/roles', { replaceUrl: true });
          });
        }
      });
  }

  private send(): void {
    const { name, description, reason } = this.form.getRawValue();
    const body = {
      name: name?.trim() ?? '',
      description: textOrNull(description),
      permissions: Array.from(this.chosen()).sort(),
    };
    if (this.creating()) {
      this.store.create(body, ({ body: created }) => {
        this.done = true;
        this.notifier.info({ title: 'Đã tạo vai trò', detail: created.name });
        // Thay địa chỉ: bấm Lùi từ trang chi tiết thì về danh sách, không về form trống.
        void this.router.navigateByUrl(`/platform/roles/${created.id}`, { replaceUrl: true });
      });
      return;
    }
    const exception = this.needsReason() ? { reason: reason?.trim() ?? '' } : null;
    this.store.save({ ...body, exception }, () => {
      this.closeForm();
      this.notifier.info({ title: 'Đã lưu vai trò', detail: EFFECT_NOTE });
      void this.router.navigate([], { queryParams: {}, replaceUrl: true });
    });
  }

  private choose(codes: readonly string[]): void {
    this.chosen.set(new Set(codes));
    if (this.conflicts() !== null) {
      // Đổi lựa chọn thì câu trả lời cũ của lõi không còn đúng.
      this.store.beginEdit();
    }
  }

  private fill({ name, description, permissions }: RoleView): void {
    this.form.reset({ name, description, reason: null });
    this.before.set(permissions);
    this.chosen.set(new Set(permissions));
  }

  private copy(from: string): void {
    this.copying.set(true);
    this.api
      .get<OperationData, { 200: RoleView }>({ url: '/api/roles/{id}', path: { id: from } })
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: ({ name, description, permissions }) => {
          this.form.reset({ name: `${name} (bản sao)`.slice(0, 100), description, reason: null });
          this.chosen.set(new Set(permissions));
          this.copying.set(false);
        },
        error: (error: unknown) => {
          this.copying.set(false);
          this.presenter.present(error);
        },
      });
  }

  private async openFromLink(role: RoleView): Promise<void> {
    if (!(this.canUpdate() || this.canConfirm()) || !(await this.startEditing())) {
      return;
    }
    const codes = (list: string | undefined): string[] => list?.split(',').filter((code) => code !== '') ?? [];
    const drop = codes(this.drop());
    this.chosen.set(new Set([...role.permissions, ...codes(this.add())].filter((code) => !drop.includes(code))));
  }

  private closeForm(): void {
    if (this.editing()) {
      this.form.reset();
      this.editing.set(false);
      this.store.endEdit();
    }
  }
}
