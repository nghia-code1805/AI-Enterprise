import { ChangeDetectionStrategy, Component, computed, inject, input, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import type { WarehouseCreateRequest, WarehouseType, WarehouseUpdateRequest, WarehouseView } from '@api/generated';
import { UnsavedChanges } from '@core/forms';
import { textOrNull, trimmedLength } from '@shared/forms';
import { Lookups } from '@shared/lookups/lookups';
import { MepField, MepLookup, MepRef, MepSelect, MepTab, MepTabs, MepTextInput } from '@ui';
import { CODE_HINT, CODE_PATTERN } from '../common/codes';
import { optionsOf } from '../common/master-status';
import { RecordFrame } from '../common/record-frame';
import { MasterRecordMeta, MasterRecordPage } from '../common/record-page';
import { LocationsTab } from './locations-tab';
import { WAREHOUSE_TYPE } from './warehouse-names';
import { WarehouseStore } from './warehouse.store';

/** Lập mới và chi tiết kho; thẻ "Vị trí" là cây khu, kệ, ô. */
@Component({
  selector: 'mep-warehouse-page',
  imports: [
    ReactiveFormsModule,
    LocationsTab,
    MepField,
    MepLookup,
    MepRef,
    MepSelect,
    MepTabs,
    MepTextInput,
    RecordFrame,
  ],
  providers: [WarehouseStore, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-record-frame [page]="this" [editable]="active() === 'info'">
      @if (tabs().length > 1) {
        <mep-tabs nav label="Thông tin kho" [tabs]="tabs()" [active]="active()" (activeChange)="openTab($event)" />
      }
      @if (formOpen()) {
        <div fields class="mep-form-grid">
          @if (creating()) {
            <mep-field label="Mã kho" required [control]="form.controls.code" [hint]="codeHint">
              <mep-text-input [formControl]="form.controls.code" [maxLength]="50" />
            </mep-field>
            <mep-field
              label="Loại kho"
              required
              [control]="form.controls.warehouseType"
              hint="Không đổi được sau khi lưu."
            >
              <mep-select [formControl]="form.controls.warehouseType" [options]="types" />
            </mep-field>
          }
          <mep-field label="Tên" required [control]="form.controls.name">
            <mep-text-input [formControl]="form.controls.name" [maxLength]="200" />
          </mep-field>
          <mep-field
            label="Đơn vị"
            required
            [control]="form.controls.orgUnitId"
            hint="Người được giao vai trò ở đơn vị này hoặc cấp trên của nó mới làm được phiếu kho."
          >
            <mep-lookup
              [formControl]="form.controls.orgUnitId"
              placeholder="Gõ mã hoặc tên đơn vị"
              [search]="lookups.orgUnits"
              [resolve]="resolveOrgUnit"
            />
          </mep-field>
          <mep-field class="mep-form-wide" label="Địa chỉ" [control]="form.controls.address">
            <mep-text-input [formControl]="form.controls.address" [maxLength]="500" [rows]="2" />
          </mep-field>
        </div>
      }
      @if (store.doc(); as warehouse) {
        @if (active() === 'locations') {
          <mep-locations-tab [warehouse]="warehouse" />
        } @else {
          <dl class="mep-facts">
            <div>
              <dt>Loại kho</dt>
              <dd>{{ typeNames[warehouse.warehouseType] }}</dd>
            </div>
            <div>
              <dt>Đơn vị</dt>
              <dd><mep-ref kind="ORG_UNIT" [id]="warehouse.orgUnitId" /></dd>
            </div>
            <div>
              <dt>Địa chỉ</dt>
              <dd>{{ warehouse.address ?? '—' }}</dd>
            </div>
          </dl>
        }
      }
    </mep-record-frame>
  `,
})
export class WarehousePage extends MasterRecordPage<WarehouseView, WarehouseCreateRequest, WarehouseUpdateRequest> {
  /** Từ `?tab=`. */
  readonly tab = input<string>();

  readonly store = inject(WarehouseStore);
  readonly meta = signal<MasterRecordMeta>({
    noun: 'kho',
    list: '/masterdata/warehouses',
    listLabel: 'Kho',
    path: '/masterdata/warehouses',
    permission: 'masterdata.warehouse',
    afterCreate: 'detail',
    deactivateMessage:
      'Chứng từ mới không chọn được kho này nữa. Còn vị trí đang dùng hoặc còn tồn thì chưa ngừng được.',
  });
  readonly form = new FormGroup({
    code: new FormControl<string | null>(null, [trimmedLength(1, 50), Validators.pattern(CODE_PATTERN)]),
    name: new FormControl<string | null>(null, trimmedLength(1, 200)),
    warehouseType: new FormControl<WarehouseType>('STANDARD', { nonNullable: true }),
    orgUnitId: new FormControl<string | null>(null, Validators.required),
    address: new FormControl<string | null>(null, trimmedLength(0, 500)),
  });

  protected readonly lookups = inject(Lookups);
  protected readonly resolveOrgUnit = this.lookups.resolve('ORG_UNIT');
  protected readonly codeHint = CODE_HINT;
  protected readonly typeNames = WAREHOUSE_TYPE;
  protected readonly types = optionsOf(WAREHOUSE_TYPE);

  protected readonly tabs = computed<MepTab[]>(() => [
    { key: 'info', label: 'Thông tin chung' },
    ...(!this.creating() && this.session.can('masterdata.location:read')
      ? [{ key: 'locations', label: 'Vị trí' }]
      : []),
  ]);
  protected readonly active = computed(() => {
    const wanted = this.tab();
    return this.tabs().find((tab) => tab.key === wanted)?.key ?? 'info';
  });

  protected fill({ code, name, warehouseType, orgUnitId, address }: WarehouseView): void {
    this.form.reset({ code, name, warehouseType, orgUnitId, address });
  }

  protected toCreate(): WarehouseCreateRequest {
    const { code, warehouseType } = this.form.getRawValue();
    return { code: code?.trim() ?? '', warehouseType, ...this.toUpdate() };
  }

  protected toUpdate(): Omit<WarehouseUpdateRequest, 'status'> {
    const { name, orgUnitId, address } = this.form.getRawValue();
    return { name: name?.trim() ?? '', orgUnitId: orgUnitId ?? '', address: textOrNull(address) };
  }

  protected unchanged({ name, orgUnitId, address }: WarehouseView): Omit<WarehouseUpdateRequest, 'status'> {
    return { name, orgUnitId, address };
  }
}
