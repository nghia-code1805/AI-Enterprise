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
  numberAttribute,
  signal,
  untracked,
} from '@angular/core';
import { FormArray, FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { Router } from '@angular/router';
import type { FlowView, UpdateFlowRequest } from '@api/generated';
import { focusFirstError, showFormErrors, TracksUnsavedChanges, UnsavedChanges } from '@core/forms';
import { MfaGate, SessionStore } from '@core/session';
import { workTypeLabel } from '@shared/document';
import { decimalRange, trimmedLength } from '@shared/forms';
import { Lookups } from '@shared/lookups';
import { askThen } from '@shared/notify/ask-then';
import { Notifier } from '@shared/notify/notifier';
import {
  MepDecimalInput,
  MepField,
  MepLookup,
  MepPageHeader,
  MepProblemNote,
  MepRef,
  MepSelect,
  MepTag,
  MepTextInput,
} from '@ui';
import { FLOW_EFFECT_NOTE, rangeText } from './flow-text';
import { FlowWarnings } from './flow-warnings';
import { FlowCatalog, FlowStore } from './flow.store';

/** Trần của lõi (`ApprovalFlowService.MAX_LEVELS`). */
const MAX_LEVELS = 10;

const level = (roleId: string | null = null): FormControl<string | null> =>
  new FormControl<string | null>(roleId, Validators.required);

/** Lập mới (`?docType=` là loại chọn sẵn) và chi tiết một luồng duyệt. */
@Component({
  selector: 'mep-flow-page',
  imports: [
    FlowWarnings,
    MepDecimalInput,
    MepField,
    MepLookup,
    MepPageHeader,
    MepProblemNote,
    MepRef,
    MepSelect,
    MepTag,
    MepTextInput,
    ReactiveFormsModule,
  ],
  providers: [FlowCatalog, FlowStore, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @let flow = store.doc();
    <mep-page-header [title]="title()" backLink="/platform/approval-flows" backLabel="Luồng duyệt">
      @if (flow !== null && !creating()) {
        <mep-tag status [label]="flow.active ? 'Đang dùng' : 'Ngừng dùng'" [tone]="flow.active ? 'good' : 'neutral'" />
      }
      <ng-container actions>
        @if (flow !== null && canUpdate() && !formOpen()) {
          <button
            type="button"
            class="mep-button mep-button-secondary"
            [disabled]="!store.idle() || type() === null"
            (click)="setActive(flow, !flow.active)"
          >
            {{ flow.active ? 'Ngừng dùng' : 'Dùng lại' }}
          </button>
          <button
            type="button"
            class="mep-button"
            [disabled]="!store.idle() || type() === null"
            (click)="startEditing(flow)"
          >
            Sửa
          </button>
        }
      </ng-container>
      @if (!formOpen()) {
        <mep-problem-note [error]="store.error()" />
      }
    </mep-page-header>
    @if (catalog.error(); as error) {
      <p role="alert">
        Không tải được các loại chứng từ. {{ error.detail }}
        <button type="button" class="mep-link-button" (click)="catalog.load()">Thử lại</button>
      </p>
    }
    @if (warnings().length > 0 && type() !== null && !formOpen()) {
      <mep-flow-warnings [type]="type()!" [warnings]="warnings()" [flows]="siblings()" />
    }
    @if (formOpen()) {
      <form [formGroup]="form" novalidate (ngSubmit)="submit()">
        <div class="mep-form-grid">
          @if (creating()) {
            <mep-field label="Loại chứng từ" required [control]="form.controls.docType">
              <mep-select formControlName="docType" [options]="typeOptions()" />
            </mep-field>
          }
          <mep-field label="Tên luồng" required [control]="form.controls.name">
            <mep-text-input formControlName="name" [maxLength]="100" />
          </mep-field>
          @if (type()?.hasAmount) {
            <mep-field label="Giá trị từ" hint="Để trống là không giới hạn dưới." [control]="form.controls.minAmount">
              <mep-decimal-input formControlName="minAmount" kind="money" />
            </mep-field>
            <mep-field label="Đến dưới" hint="Để trống là không giới hạn trên." [control]="form.controls.maxAmount">
              <mep-decimal-input formControlName="maxAmount" kind="money" />
            </mep-field>
          }
          @if (others() > 0) {
            <mep-field
              label="Độ ưu tiên"
              required
              hint="Khi hai luồng cùng nhận một chứng từ, luồng có số lớn hơn được dùng."
              [control]="form.controls.priority"
            >
              <mep-decimal-input formControlName="priority" kind="integer" />
            </mep-field>
          }
        </div>
        <h2>Các cấp duyệt</h2>
        <p class="mep-muted">Duyệt lần lượt từ cấp 1. Mỗi cấp do một người khác nhau duyệt, và khác người lập.</p>
        <ol class="mep-levels" formArrayName="levels">
          @for (control of levels.controls; track control) {
            <li>
              <mep-field [label]="'Cấp ' + ($index + 1)" required [control]="control">
                <mep-lookup
                  [formControlName]="$index"
                  placeholder="Tìm vai trò"
                  [compact]="true"
                  [search]="lookups.roles"
                  [resolve]="resolveRole"
                />
              </mep-field>
              <span class="mep-level-actions">
                <button
                  type="button"
                  class="mep-link-button"
                  [disabled]="$first"
                  [attr.aria-label]="'Đưa cấp ' + ($index + 1) + ' lên trên'"
                  (click)="move($index, -1)"
                >
                  Lên
                </button>
                <button
                  type="button"
                  class="mep-link-button"
                  [disabled]="$last"
                  [attr.aria-label]="'Đưa cấp ' + ($index + 1) + ' xuống dưới'"
                  (click)="move($index, 1)"
                >
                  Xuống
                </button>
                @if (levels.length > 1) {
                  <button
                    type="button"
                    class="mep-link-button"
                    [attr.aria-label]="'Bỏ cấp ' + ($index + 1)"
                    (click)="removeLevel($index)"
                  >
                    Bỏ
                  </button>
                }
              </span>
            </li>
          }
        </ol>
        @if (levels.length < maxLevels) {
          <button type="button" class="mep-link-button" (click)="addLevel()">Thêm cấp duyệt</button>
        }
        <mep-problem-note [error]="store.error()" [shownFields]="shownFields" />
        <p class="mep-muted">{{ effectNote }}</p>
        <div class="mep-form-actions">
          <button type="submit" class="mep-button" [disabled]="store.saving() || catalog.overview() === null">
            {{ store.saving() ? 'Đang lưu…' : 'Lưu' }}
          </button>
          <button type="button" class="mep-button mep-button-secondary" [disabled]="store.saving()" (click)="cancel()">
            Hủy bỏ
          </button>
        </div>
      </form>
    } @else if (flow !== null) {
      <dl class="mep-facts">
        <div>
          <dt>Loại chứng từ</dt>
          <dd>{{ typeLabel(flow.docType) }}</dd>
        </div>
        @if (type()?.hasAmount) {
          <div>
            <dt>Khoảng giá trị</dt>
            <dd>{{ range(flow) }}</dd>
          </div>
        }
        @if (others() > 0) {
          <div>
            <dt>Độ ưu tiên</dt>
            <dd>{{ flow.priority }}</dd>
          </div>
        }
      </dl>
      <h2>Các cấp duyệt</h2>
      <ol>
        @for (roleId of flow.roleIds; track $index) {
          <li><mep-ref kind="ROLE" [id]="roleId" /></li>
        }
      </ol>
    } @else if (store.error() !== null) {
      <p>
        Không mở được luồng duyệt này.
        <button type="button" class="mep-link-button" (click)="store.reload()">Thử lại</button>
      </p>
    } @else {
      <p role="status">Đang tải…</p>
    }
  `,
  styles: `
    .mep-levels {
      max-width: 44rem;
      margin: 0;
      padding: 0;
      list-style: none;
    }
    .mep-levels li {
      display: flex;
      gap: 0.25rem 1rem;
      margin-bottom: 0.75rem;
    }
    .mep-levels mep-field {
      flex: 1;
    }
    .mep-level-actions {
      display: flex;
      gap: 1rem;
      /* Ngang hàng với ô nhập, dưới nhãn; không xê dịch khi ô có thêm dòng báo lỗi. */
      height: 2.25rem;
      margin-top: 1.5rem;
    }
    @media (max-width: 40rem) {
      .mep-levels li {
        flex-direction: column;
      }
      .mep-level-actions {
        height: auto;
        margin-top: 0;
      }
    }
  `,
})
export class FlowPage implements TracksUnsavedChanges {
  /** Từ đường dẫn `:id`; trang lập mới không có. */
  readonly id = input<string>();
  /** Loại chứng từ chọn sẵn khi lập mới (`?docType=`). */
  readonly docType = input<string>();

  readonly unsaved = inject(UnsavedChanges);
  protected readonly store = inject(FlowStore);
  protected readonly catalog = inject(FlowCatalog);
  protected readonly lookups = inject(Lookups);
  private readonly session = inject(SessionStore);
  private readonly mfa = inject(MfaGate);
  private readonly notifier = inject(Notifier);
  private readonly router = inject(Router);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef).nativeElement;
  private readonly injector = inject(Injector);

  protected readonly maxLevels = MAX_LEVELS;
  protected readonly effectNote = FLOW_EFFECT_NOTE;
  protected readonly shownFields = ['docType', 'name', 'minAmount', 'maxAmount', 'priority'];
  protected readonly typeLabel = workTypeLabel;
  protected readonly resolveRole = this.lookups.resolve('ROLE');

  protected readonly levels = new FormArray([level()]);
  protected readonly form = new FormGroup({
    docType: new FormControl<string | null>(null, Validators.required),
    name: new FormControl<string | null>(null, trimmedLength(1, 100)),
    minAmount: new FormControl<string | null>(null, decimalRange('0', '999999999999999')),
    maxAmount: new FormControl<string | null>(null, decimalRange('1', '999999999999999')),
    priority: new FormControl<string | null>('0', [Validators.required, decimalRange('0', '1000000')]),
    levels: this.levels,
  });

  protected readonly creating = computed(() => this.id() === undefined);
  protected readonly editing = signal(false);
  protected readonly formOpen = computed(() => this.creating() || this.editing());
  protected readonly canUpdate = computed(() => this.session.can('platform.approval-flow:update'));
  protected readonly title = computed(() =>
    this.creating() ? 'Thêm luồng duyệt' : (this.store.doc()?.name ?? 'Luồng duyệt'),
  );

  private readonly pickedType = signal<string | null>(null);
  private readonly typeCode = computed(() =>
    this.creating() ? this.pickedType() : (this.store.doc()?.docType ?? null),
  );
  /** `null` khi chưa tải xong, chưa chọn, hoặc lõi không còn loại này. */
  protected readonly type = computed(
    () => this.catalog.overview()?.types.find(({ type }) => type === this.typeCode()) ?? null,
  );
  /** Mọi luồng của cùng loại, kể cả luồng đang mở. */
  protected readonly siblings = computed(
    () => this.catalog.overview()?.flows.filter(({ docType }) => docType === this.typeCode()) ?? [],
  );
  protected readonly others = computed(() => this.siblings().filter(({ id }) => id !== this.id()).length);
  protected readonly warnings = computed(
    () => this.catalog.overview()?.warnings.find(({ docType }) => docType === this.typeCode())?.warnings ?? [],
  );
  protected readonly typeOptions = computed(() =>
    (this.catalog.overview()?.types ?? [])
      .map(({ type }) => ({ value: type, label: workTypeLabel(type) }))
      .sort((a, b) => a.label.localeCompare(b.label, 'vi')),
  );

  constructor() {
    this.catalog.load();
    this.unsaved.track(() => this.formOpen() && this.form.dirty, inject(DestroyRef));
    this.form.controls.docType.valueChanges.subscribe((type) => {
      this.pickedType.set(type);
    });
    effect(() => {
      const id = this.id();
      const type = this.docType();
      untracked(() => {
        if (id !== undefined) {
          this.store.load(id);
          return;
        }
        // Hỏi hai lớp ngay khi mở: xác thực thì rời trang, những gì đã nhập sẽ mất.
        void this.mfa.ensure('platform.approval-flow:create');
        this.form.controls.docType.setValue(type ?? null);
      });
    });
    effect(() => {
      const flow = this.store.doc();
      // Trong lúc sửa bản ghi chỉ đổi khi người dùng chọn tải lại (xem `withRecord`).
      if (flow !== null && untracked(this.editing)) {
        this.fill(flow);
      }
    });
    effect(() => {
      const error = this.store.error();
      if (error !== null && untracked(this.formOpen)) {
        showFormErrors(this.form, error, { 'MEP-PLT-APPROVAL-FLOW-NAME-TAKEN': 'name' });
        focusFirstError(this.host, this.injector);
      }
    });
  }

  protected range({ minAmount, maxAmount }: FlowView): string {
    return rangeText(minAmount, maxAmount);
  }

  protected async startEditing(flow: FlowView): Promise<void> {
    if (await this.mfa.ensure('platform.approval-flow:update')) {
      this.store.beginEdit();
      this.fill(this.store.doc() ?? flow);
      this.editing.set(true);
    }
  }

  protected addLevel(): void {
    this.levels.push(level());
    this.form.markAsDirty();
  }

  protected removeLevel(index: number): void {
    this.levels.removeAt(index);
    this.form.markAsDirty();
  }

  protected move(index: number, by: -1 | 1): void {
    const control = this.levels.at(index);
    this.levels.removeAt(index);
    this.levels.insert(index + by, control);
    this.form.markAsDirty();
  }

  protected submit(): void {
    // Lỗi của lần gửi trước không chặn lần này.
    for (const control of [...Object.values(this.form.controls), ...this.levels.controls]) {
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
    const { docType, name, minAmount, maxAmount, priority, levels } = this.form.getRawValue();
    const content = this.contentOf({
      name: name?.trim() ?? '',
      minAmount,
      maxAmount,
      priority: numberAttribute(priority ?? '0'),
      active: this.creating() || this.store.doc()?.active === true,
      roleIds: levels.filter((roleId) => roleId !== null),
    });
    if (this.creating()) {
      this.store.create({ ...content, docType: docType ?? '' }, ({ body }) => {
        this.form.markAsPristine();
        this.notifier.info({ title: 'Đã thêm luồng duyệt', detail: FLOW_EFFECT_NOTE });
        // Thay địa chỉ: bấm Lùi từ trang chi tiết thì về danh sách, không về form trống.
        void this.router.navigateByUrl(`/platform/approval-flows/${body.id}`, { replaceUrl: true });
      });
      return;
    }
    this.store.save(content, () => {
      this.closeForm();
      this.saved('Đã lưu luồng duyệt');
    });
  }

  protected async cancel(): Promise<void> {
    if (this.creating()) {
      void this.router.navigateByUrl('/platform/approval-flows');
    } else if (await this.unsaved.confirmDiscard()) {
      this.closeForm();
    }
  }

  protected async setActive(flow: FlowView, active: boolean): Promise<void> {
    if (!(await this.mfa.ensure('platform.approval-flow:update'))) {
      return;
    }
    askThen(
      this.notifier,
      {
        title: active ? `Dùng lại luồng ${flow.name}?` : `Ngừng dùng luồng ${flow.name}?`,
        message: FLOW_EFFECT_NOTE,
        acceptLabel: active ? 'Dùng lại' : 'Ngừng dùng',
      },
      this.store.doc,
      () => this.store.idle() && !this.editing(),
      () => {
        this.store.save(this.contentOf({ ...flow, active }), () => {
          this.saved(active ? 'Đã dùng lại luồng duyệt' : 'Đã ngừng dùng luồng duyệt');
        });
      },
    );
  }

  /** Loại không có giá trị tiền thì bỏ khoảng giá trị, kể cả khoảng do bản cũ để lại: lõi không nhận. */
  private contentOf({ name, minAmount, maxAmount, priority, active, roleIds }: UpdateFlowRequest): UpdateFlowRequest {
    const amounts = this.type()?.hasAmount === true ? { minAmount, maxAmount } : { minAmount: null, maxAmount: null };
    return { name, ...amounts, priority, active, roleIds };
  }

  private saved(title: string): void {
    this.notifier.info({ title, detail: FLOW_EFFECT_NOTE });
    // Cảnh báo tính trên mọi luồng của loại, nên phải hỏi lại.
    this.catalog.load();
  }

  private fill({ docType, name, minAmount, maxAmount, priority, roleIds }: FlowView): void {
    this.levels.clear();
    for (const roleId of roleIds) {
      this.levels.push(level(roleId));
    }
    this.form.reset({ docType, name, minAmount, maxAmount, priority: String(priority), levels: roleIds });
  }

  private closeForm(): void {
    this.form.reset();
    this.editing.set(false);
    this.store.endEdit();
  }
}
