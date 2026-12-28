import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import type { OrgUnitCreateRequest, OrgUnitType, OrgUnitUpdateRequest, OrgUnitView } from '@api/generated';
import { UnsavedChanges } from '@core/forms';
import { textOrNull, trimmedLength } from '@shared/forms';
import { MepField, MepRef, MepSelect, MepTextInput } from '@ui';
import { map, Observable } from 'rxjs';
import { CODE_HINT, CODE_PATTERN, TAX_CODE_PATTERN } from '../common/codes';
import { optionsOf } from '../common/master-status';
import { parentOptions } from '../common/parent-options';
import { RecordFrame } from '../common/record-frame';
import { MasterRecordMeta, MasterRecordPage } from '../common/record-page';
import { ALLOWED_PARENTS, childTypes, hasContact, ORG_UNIT_TYPE } from './org-unit-types';
import { OrgUnits, OrgUnitStore } from './org-unit.store';

/**
 * Lập mới và chi tiết một đơn vị tổ chức. Lập mới từ nút "Thêm cấp dưới" mang `?parent=`; không có thì là pháp nhân. Chuyển cấp trên làm
 * đổi người nào thấy được dữ liệu của đơn vị, nên hỏi lại và nói rõ (ADR 0074).
 */
@Component({
  selector: 'mep-org-unit-page',
  imports: [ReactiveFormsModule, MepField, MepRef, MepSelect, MepTextInput, RecordFrame],
  providers: [OrgUnits, OrgUnitStore, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-record-frame [page]="this">
      @if (formOpen()) {
        <div fields class="mep-form-grid">
          @if (units.all.error(); as error) {
            <p class="mep-form-wide" role="alert">
              Không tải được cây tổ chức. {{ error.detail }}
              <button type="button" class="mep-link-button" (click)="units.all.load()">Thử lại</button>
            </p>
          }
          @if (creating()) {
            @if (parent(); as parentId) {
              <dl class="mep-facts mep-form-wide">
                <div>
                  <dt>Cấp trên</dt>
                  <dd><mep-ref kind="ORG_UNIT" [id]="parentId" /></dd>
                </div>
              </dl>
              <mep-field label="Loại" required [control]="form.controls.unitType">
                <mep-select [formControl]="form.controls.unitType" [options]="types()" emptyLabel="Chọn loại" />
              </mep-field>
            }
            <mep-field label="Mã đơn vị" required [control]="form.controls.code" [hint]="codeHint">
              <mep-text-input [formControl]="form.controls.code" [maxLength]="50" />
            </mep-field>
          }
          <mep-field label="Tên" required [control]="form.controls.name">
            <mep-text-input [formControl]="form.controls.name" [maxLength]="200" />
          </mep-field>
          @if (editing() && type() !== 'LEGAL_ENTITY') {
            <mep-field label="Cấp trên" required [control]="form.controls.parentId">
              <mep-select [formControl]="form.controls.parentId" [options]="parents()" />
            </mep-field>
          }
          @if (type() === 'LEGAL_ENTITY') {
            <mep-field
              label="Mã số thuế"
              [control]="form.controls.taxCode"
              hint="10 chữ số, hoặc 10 chữ số, gạch ngang, 3 chữ số. Cần có thì mới phát hành được hóa đơn."
            >
              <mep-text-input [formControl]="form.controls.taxCode" [maxLength]="20" />
            </mep-field>
          }
          @if (contact()) {
            <mep-field label="Điện thoại" [control]="form.controls.phone">
              <mep-text-input [formControl]="form.controls.phone" [maxLength]="50" />
            </mep-field>
            <mep-field
              class="mep-form-wide"
              label="Địa chỉ"
              [control]="form.controls.address"
              hint="Địa chỉ của pháp nhân được in trên sổ kế toán và hóa đơn."
            >
              <mep-text-input [formControl]="form.controls.address" [maxLength]="500" [rows]="2" />
            </mep-field>
          }
        </div>
      }
      @if (store.doc(); as unit) {
        <dl class="mep-facts">
          <div>
            <dt>Loại</dt>
            <dd>{{ typeNames[unit.unitType] }}</dd>
          </div>
          @if (unit.parentId !== null) {
            <div>
              <dt>Cấp trên</dt>
              <dd><mep-ref kind="ORG_UNIT" [id]="unit.parentId" /></dd>
            </div>
          }
          @if (unit.unitType === 'LEGAL_ENTITY') {
            <div>
              <dt>Mã số thuế</dt>
              <dd>{{ unit.taxCode ?? '—' }}</dd>
            </div>
          }
          @if (contact()) {
            <div>
              <dt>Điện thoại</dt>
              <dd>{{ unit.phone ?? '—' }}</dd>
            </div>
            <div>
              <dt>Địa chỉ</dt>
              <dd>{{ unit.address ?? '—' }}</dd>
            </div>
          }
        </dl>
      }
    </mep-record-frame>
  `,
})
export class OrgUnitPage extends MasterRecordPage<OrgUnitView, OrgUnitCreateRequest, OrgUnitUpdateRequest> {
  /** Từ `?parent=` khi lập mới. */
  readonly parent = input<string>();

  readonly store = inject(OrgUnitStore);
  readonly meta = signal<MasterRecordMeta>({
    noun: 'đơn vị',
    list: '/masterdata/org-units',
    listLabel: 'Cơ cấu tổ chức',
    path: '/masterdata/org-units',
    permission: 'masterdata.org-unit',
    afterCreate: 'list',
    deactivateMessage:
      'Chứng từ mới không chọn được đơn vị này nữa. Còn cấp dưới hoặc kho đang dùng thì chưa ngừng được.',
  });
  readonly form = new FormGroup({
    code: new FormControl<string | null>(null, [trimmedLength(1, 50), Validators.pattern(CODE_PATTERN)]),
    name: new FormControl<string | null>(null, trimmedLength(1, 200)),
    unitType: new FormControl<OrgUnitType | null>(null, Validators.required),
    parentId: new FormControl<string | null>(null),
    taxCode: new FormControl<string | null>(null, Validators.pattern(TAX_CODE_PATTERN)),
    phone: new FormControl<string | null>(null, trimmedLength(0, 50)),
    address: new FormControl<string | null>(null, trimmedLength(0, 500)),
  });

  protected readonly units = inject(OrgUnits);
  protected readonly codeHint = CODE_HINT;
  protected readonly typeNames = ORG_UNIT_TYPE;
  private readonly chosenType = toSignal(this.form.controls.unitType.valueChanges, { initialValue: null });
  protected readonly type = computed(() =>
    this.creating() ? this.chosenType() : (this.store.doc()?.unitType ?? null),
  );
  protected readonly contact = computed(() => hasContact(this.type()));

  /** Loại đặt được dưới cấp trên đã chọn. */
  protected readonly types = computed(() => {
    const parent = this.units.all.items().find(({ id }) => id === this.parent());
    const allowed: readonly string[] = parent === undefined ? [] : childTypes(parent.unitType);
    return optionsOf(ORG_UNIT_TYPE).filter(({ value }) => allowed.includes(value));
  });
  protected readonly parents = computed(() => {
    const unit = this.store.doc();
    return unit === null
      ? []
      : parentOptions(this.units.all.items(), unit, (item) => ALLOWED_PARENTS[unit.unitType].includes(item.unitType));
  });

  constructor() {
    super();
    effect(() => {
      const underParent = this.parent() !== undefined;
      if (this.creating()) {
        untracked(() => this.form.controls.unitType.reset(underParent ? null : 'LEGAL_ENTITY'));
      }
      if (underParent || this.editing()) {
        untracked(() => this.units.all.load());
      }
    });
  }

  protected override confirmSave(): Observable<boolean> {
    const unit = this.store.doc();
    if (this.creating() || unit === null || this.form.value.parentId === unit.parentId) {
      return super.confirmSave();
    }
    return this.notifier
      .ask({
        title: 'Chuyển đơn vị sang cấp trên khác?',
        message:
          'Ai được giao vai trò ở cấp trên mới sẽ thấy và làm được dữ liệu của đơn vị này cùng mọi cấp dưới của nó. ' +
          'Ai chỉ được giao ở cấp trên cũ thì không còn.',
        acceptLabel: 'Chuyển',
      })
      .pipe(map((answer) => answer !== null));
  }

  protected fill(unit: OrgUnitView): void {
    const { code, name, unitType, parentId, taxCode, phone, address } = unit;
    this.form.reset({ code, name, unitType, parentId, taxCode, phone, address });
  }

  protected toCreate(): OrgUnitCreateRequest {
    const { code, unitType } = this.form.getRawValue();
    return {
      code: code?.trim() ?? '',
      unitType: unitType ?? 'LEGAL_ENTITY',
      ...this.toUpdate(),
      parentId: this.parent() ?? null,
    };
  }

  protected toUpdate(): Omit<OrgUnitUpdateRequest, 'status'> {
    const { name, parentId, taxCode, phone, address } = this.form.getRawValue();
    const contact = this.contact();
    // Đổi loại sau khi đã gõ thì ô của loại cũ còn chữ nhưng không hiện: không gửi.
    return {
      name: name?.trim() ?? '',
      parentId,
      taxCode: this.type() === 'LEGAL_ENTITY' ? textOrNull(taxCode) : null,
      phone: contact ? textOrNull(phone) : null,
      address: contact ? textOrNull(address) : null,
    };
  }

  protected unchanged(unit: OrgUnitView): Omit<OrgUnitUpdateRequest, 'status'> {
    const { name, parentId, taxCode, phone, address } = unit;
    return { name, parentId, taxCode, phone, address };
  }
}
