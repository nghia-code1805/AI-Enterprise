import {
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
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { Location } from '@angular/common';
import { Router } from '@angular/router';
import type { AssignmentView, UserView } from '@api/generated';
import { focusFirstError, UnsavedChanges } from '@core/forms';
import { MfaGate, SessionStore } from '@core/session';
import { RowCommands } from '@core/state';
import { trimmedLength } from '@shared/forms';
import { Lookups } from '@shared/lookups';
import { Notifier } from '@shared/notify/notifier';
import { flattenTree } from '@shared/tree';
import { MepDate, MepField, MepLookup, MepProblemNote, MepRef, MepSelect, MepTextInput } from '@ui';
import { merge } from 'rxjs';
import { EFFECT_NOTE } from '../common/names';
import { OrgUnitTree, UserAccess } from './user.store';

const CONFLICT = 'MEP-PLT-DUTY-CONFLICT';
/** Giá trị của `unit` trên liên kết khi vai trò có hiệu lực ở toàn doanh nghiệp. */
const WHOLE = 'all';

/**
 * Thẻ "Vai trò": các vai trò đang giữ, giao thêm, thu hồi. Vai trò làm người này giữ cả hai phía của một cặp việc phải tách nhiệm thì
 * lõi từ chối; người xác nhận được ngoại lệ (Giám đốc) nhập lý do ngay đó, người khác sao chép liên kết để gửi Giám đốc.
 */
@Component({
  selector: 'mep-user-roles-tab',
  imports: [ReactiveFormsModule, MepDate, MepField, MepLookup, MepProblemNote, MepRef, MepSelect, MepTextInput],
  providers: [OrgUnitTree, RowCommands, UserAccess],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (access.error(); as error) {
      <p role="alert">
        Không tải được các vai trò. {{ error.detail }}
        <button type="button" class="mep-link-button" (click)="access.load(user().id)">Thử lại</button>
      </p>
    }
    @if (access.assignments(); as rows) {
      <ul class="mep-row-list" aria-label="Vai trò đang giữ">
        @for (row of rows; track row.id) {
          <li>
            <span>
              <strong>{{ row.roleName }}</strong> ·
              @if (row.orgUnitId === null) {
                Toàn doanh nghiệp
              } @else {
                <mep-ref kind="ORG_UNIT" [id]="row.orgUnitId" />
              }
              <br />
              <small class="mep-muted">
                <mep-ref kind="USER" [id]="row.grantedBy" /> giao lúc
                <mep-date [value]="row.grantedAt" mode="datetime" />
              </small>
            </span>
            @if (canRevoke()) {
              <button
                type="button"
                class="mep-link-button"
                [attr.aria-label]="'Thu hồi vai trò ' + row.roleName"
                [disabled]="commands.busy()"
                (click)="revoke(row)"
              >
                Thu hồi
              </button>
            }
          </li>
        } @empty {
          <li>Chưa có vai trò: người này đăng nhập được nhưng chưa làm được việc gì.</li>
        }
      </ul>
    } @else if (access.error() === null) {
      <p role="status">Đang tải…</p>
    }
    @if (formOpen()) {
      <h2>Giao vai trò</h2>
      <form [formGroup]="form" novalidate (ngSubmit)="submit()">
        <div class="mep-form-grid">
          <mep-field label="Vai trò" required [control]="form.controls.roleId">
            <mep-lookup formControlName="roleId" [search]="lookups.roles" [resolve]="resolveRole" [minLength]="1" />
          </mep-field>
          <fieldset class="mep-form-wide">
            <legend>Có hiệu lực ở</legend>
            <label><input type="radio" formControlName="scope" value="whole" /> Toàn doanh nghiệp</label>
            <label>
              <input type="radio" formControlName="scope" value="unit" /> Một đơn vị và các đơn vị dưới nó
            </label>
            @if (scopeMissing()) {
              <p class="mep-scope-error" role="alert">Hãy chọn nơi vai trò có hiệu lực.</p>
            }
          </fieldset>
          @if (form.controls.scope.value === 'unit') {
            <mep-field label="Đơn vị" required [control]="form.controls.unitId">
              <mep-select formControlName="unitId" [options]="unitOptions()" />
            </mep-field>
            @if (tree.units.error(); as error) {
              <p role="alert">
                Không tải được các đơn vị. {{ error.detail }}
                <button type="button" class="mep-link-button" (click)="tree.units.load()">Thử lại</button>
              </p>
            }
          }
          @if (needsReason()) {
            <mep-field
              class="mep-form-wide"
              label="Lý do cho phép ngoại lệ"
              required
              [control]="form.controls.reason"
              hint="Được lưu lại cùng tên bạn để kiểm tra về sau."
            >
              <mep-text-input formControlName="reason" [maxLength]="2000" [rows]="2" />
            </mep-field>
          }
        </div>
        @if (conflicts(); as pairs) {
          <div class="mep-note" role="alert">
            Vai trò này làm một người giữ cả hai phía của việc cần tách cho hai người:
            <ul>
              @for (pair of pairs; track $index) {
                <li>{{ pair }}</li>
              }
            </ul>
            @if (canConfirm()) {
              Muốn vẫn giao thì nhập lý do rồi bấm “Giao và cho phép ngoại lệ”.
            } @else {
              Chỉ Giám đốc cho phép ngoại lệ được. Gửi liên kết này cho Giám đốc, mở ra là đúng người và đúng vai trò:
              <span class="mep-share">
                <input class="mep-input" readonly aria-label="Liên kết cho Giám đốc" [value]="shareLink()" />
                <button type="button" class="mep-button mep-button-secondary" (click)="copyLink()">
                  Sao chép liên kết cho Giám đốc
                </button>
              </span>
            }
          </div>
        } @else {
          <mep-problem-note [error]="otherError()" />
        }
        <div class="mep-form-actions">
          <button type="submit" class="mep-button" [disabled]="commands.busy()">
            {{ commands.busy() ? 'Đang giao…' : needsReason() ? 'Giao và cho phép ngoại lệ' : 'Giao vai trò' }}
          </button>
          <button
            type="button"
            class="mep-button mep-button-secondary"
            [disabled]="commands.busy()"
            (click)="discard()"
          >
            Hủy bỏ
          </button>
        </div>
      </form>
    } @else if (canAssign() || canConfirm()) {
      <div class="mep-form-actions">
        <button type="button" class="mep-button" (click)="openForm()">Giao vai trò</button>
      </div>
    }
  `,
  styles: `
    fieldset {
      margin: 0;
      padding: 0;
      border: 0;
    }
    legend {
      margin-bottom: 0.25rem;
      padding: 0;
      font-weight: 500;
    }
    fieldset label {
      display: block;
      padding: 0.25rem 0;
    }
    .mep-scope-error {
      margin: 0.25rem 0 0;
      color: var(--p-red-600, #dc2626);
    }
    .mep-share {
      display: flex;
      flex-wrap: wrap;
      gap: 0.5rem;
      margin-top: 0.5rem;
    }
    .mep-share input {
      flex: 1 1 20rem;
    }
  `,
})
export class UserRolesTab {
  readonly user = input.required<UserView>();
  /** Vai trò và nơi có hiệu lực mang trên liên kết. */
  readonly presetRole = input<string>();
  readonly presetUnit = input<string>();

  protected readonly access = inject(UserAccess);
  protected readonly commands = inject(RowCommands);
  protected readonly lookups = inject(Lookups);
  protected readonly tree = inject(OrgUnitTree);
  private readonly session = inject(SessionStore);
  private readonly mfa = inject(MfaGate);
  private readonly unsaved = inject(UnsavedChanges);
  private readonly notifier = inject(Notifier);
  private readonly router = inject(Router);
  private readonly location = inject(Location);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef).nativeElement;
  private readonly injector = inject(Injector);

  protected readonly resolveRole = this.lookups.resolve('ROLE');
  protected readonly canAssign = computed(() => this.session.can('platform.user-role:create'));
  protected readonly canConfirm = computed(() => this.session.can('platform.user-role:approve'));
  protected readonly canRevoke = computed(() => this.session.can('platform.user-role:cancel'));

  protected readonly formOpen = signal(false);
  protected readonly scopeMissing = signal(false);
  protected readonly form = new FormGroup({
    roleId: new FormControl<string | null>(null, Validators.required),
    scope: new FormControl<'whole' | 'unit' | null>(null, Validators.required),
    unitId: new FormControl<string | null>(null),
    reason: new FormControl<string | null>(null),
  });

  protected readonly conflicts = computed(() => {
    const error = this.commands.error();
    return error?.code === CONFLICT ? error.errors.map(({ message }) => message) : null;
  });
  protected readonly otherError = computed(() => (this.conflicts() === null ? this.commands.error() : null));
  /** Giám đốc không có quyền giao thường, chỉ giao kèm ngoại lệ, nên luôn phải có lý do. */
  protected readonly needsReason = computed(
    () => this.canConfirm() && (this.conflicts() !== null || !this.canAssign()),
  );
  protected readonly unitOptions = computed(() =>
    flattenTree(this.tree.units.items(), (a, b) => a.code.localeCompare(b.code)).map(({ item, depth }) => ({
      value: item.id,
      label: `${'\u2003'.repeat(depth)}${item.code} · ${item.name}`,
    })),
  );
  protected readonly shareLink = signal('');

  constructor() {
    this.unsaved.track(() => this.formOpen() && this.form.dirty, inject(DestroyRef));
    effect(() => {
      const { id } = this.user();
      untracked(() => {
        this.access.load(id);
      });
    });
    effect(() => {
      if (this.presetRole() !== undefined) {
        untracked(() => void this.openForm());
      }
    });
    // Đổi vai trò hay đơn vị thì câu trả lời cũ của lõi không còn đúng.
    merge(
      this.form.controls.roleId.valueChanges,
      this.form.controls.scope.valueChanges,
      this.form.controls.unitId.valueChanges,
    )
      .pipe(takeUntilDestroyed())
      .subscribe(() => {
        this.commands.error.set(null);
        this.scopeMissing.set(false);
      });
    effect(() => {
      if (this.conflicts() !== null) {
        this.shareLink.set(untracked(() => this.linkForDirector()));
      }
    });
  }

  protected async openForm(): Promise<void> {
    if (!(await this.mfa.ensure(this.canAssign() ? 'platform.user-role:create' : 'platform.user-role:approve'))) {
      return;
    }
    const unit = this.presetUnit();
    const preset = this.presetRole() !== undefined;
    this.form.reset({
      roleId: this.presetRole() ?? null,
      scope: !preset ? null : unit === undefined || unit === WHOLE ? 'whole' : 'unit',
      unitId: unit === undefined || unit === WHOLE ? null : unit,
      reason: null,
    });
    this.tree.units.load();
    this.commands.error.set(null);
    this.formOpen.set(true);
  }

  protected submit(): void {
    const { roleId, scope, unitId, reason } = this.form.controls;
    unitId.setValidators(scope.value === 'unit' ? Validators.required : null);
    unitId.updateValueAndValidity({ emitEvent: false });
    reason.setValidators(this.needsReason() ? trimmedLength(1, 2000) : null);
    reason.updateValueAndValidity({ emitEvent: false });
    this.form.markAllAsTouched();
    this.scopeMissing.set(scope.value === null);
    if (this.commands.busy()) {
      return;
    }
    if (this.form.invalid || roleId.value === null) {
      focusFirstError(this.host, this.injector);
      return;
    }
    const body = {
      roleId: roleId.value,
      orgUnitId: scope.value === 'unit' ? unitId.value : null,
      exception: this.needsReason() ? { reason: reason.value?.trim() ?? '' } : null,
    };
    const user = this.user();
    this.commands.add(
      (key) => this.access.assign(user.id, body, key),
      () => {
        this.close();
        this.notifier.info({ title: `Đã giao vai trò cho ${user.displayName}`, detail: EFFECT_NOTE });
        this.access.load(user.id);
      },
      [CONFLICT],
    );
  }

  protected async discard(): Promise<void> {
    if (await this.unsaved.confirmDiscard()) {
      this.close();
    }
  }

  protected async revoke(row: AssignmentView): Promise<void> {
    if (!(await this.mfa.ensure('platform.user-role:cancel'))) {
      return;
    }
    const user = this.user();
    this.notifier
      .ask({
        title: `Thu hồi vai trò ${row.roleName}?`,
        message: `${user.displayName} không làm được các việc của vai trò này nữa. ${EFFECT_NOTE}`,
        acceptLabel: 'Thu hồi',
        danger: true,
      })
      .subscribe((answer) => {
        if (answer !== null && !this.commands.busy()) {
          this.commands.change(
            () => this.access.revoke(row.id),
            () => {
              this.notifier.info({ title: 'Đã thu hồi vai trò', detail: EFFECT_NOTE });
              this.access.load(user.id);
            },
          );
        }
      });
  }

  protected async copyLink(): Promise<void> {
    try {
      await navigator.clipboard.writeText(this.shareLink());
      this.notifier.info({ title: 'Đã sao chép liên kết' });
    } catch {
      // Trình duyệt không cho ghi bộ nhớ tạm: chọn sẵn chữ để người dùng tự chép.
      this.host.querySelector<HTMLInputElement>('.mep-share input')?.select();
    }
  }

  private linkForDirector(): string {
    const { roleId, scope, unitId } = this.form.getRawValue();
    const tree = this.router.createUrlTree(['/platform/users', this.user().id], {
      queryParams: { role: roleId, unit: scope === 'unit' ? unitId : WHOLE },
    });
    return globalThis.location.origin + this.location.prepareExternalUrl(this.router.serializeUrl(tree));
  }

  private close(): void {
    this.form.reset();
    this.commands.error.set(null);
    this.formOpen.set(false);
  }
}
