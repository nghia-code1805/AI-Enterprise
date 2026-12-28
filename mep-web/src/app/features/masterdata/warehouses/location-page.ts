import {
  ChangeDetectionStrategy,
  Component,
  computed,
  effect,
  inject,
  input,
  numberAttribute,
  untracked,
} from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import type { LocationCreateRequest, LocationType, LocationUpdateRequest, LocationView } from '@api/generated';
import { UnsavedChanges } from '@core/forms';
import { decimalRange, trimmedLength } from '@shared/forms';
import { MepDecimalInput, MepField, MepRef, MepSelect, MepTextInput } from '@ui';
import { CODE_HINT, CODE_PATTERN } from '../common/codes';
import { optionsOf } from '../common/master-status';
import { parentOptions } from '../common/parent-options';
import { RecordFrame } from '../common/record-frame';
import { MasterRecordMeta, MasterRecordPage } from '../common/record-page';
import { childLocationTypes, LOCATION_PARENTS, LOCATION_TYPE } from './warehouse-names';
import { LocationStore, WarehouseLocations } from './warehouse.store';

/** Lập mới và chi tiết một vị trí của kho. Lập mới từ "Thêm cấp dưới" mang `?parent=`; không có thì là khu. */
@Component({
  selector: 'mep-location-page',
  imports: [ReactiveFormsModule, MepDecimalInput, MepField, MepRef, MepSelect, MepTextInput, RecordFrame],
  providers: [LocationStore, UnsavedChanges, WarehouseLocations],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-record-frame [page]="this">
      @if (formOpen()) {
        <div fields class="mep-form-grid">
          @if (locations.all.error(); as error) {
            <p class="mep-form-wide" role="alert">
              Không tải được vị trí của kho. {{ error.detail }}
              <button type="button" class="mep-link-button" (click)="locations.all.load()">Thử lại</button>
            </p>
          }
          @if (creating()) {
            @if (parent(); as parentId) {
              <dl class="mep-facts mep-form-wide">
                <div>
                  <dt>Thuộc vị trí</dt>
                  <dd><mep-ref kind="LOCATION" [id]="parentId" /></dd>
                </div>
              </dl>
              <mep-field label="Loại" required [control]="form.controls.locationType">
                <mep-select [formControl]="form.controls.locationType" [options]="types()" emptyLabel="Chọn loại" />
              </mep-field>
            }
            <mep-field label="Mã vị trí" required [control]="form.controls.code" [hint]="codeHint">
              <mep-text-input [formControl]="form.controls.code" [maxLength]="50" />
            </mep-field>
          }
          <mep-field label="Tên" required [control]="form.controls.name">
            <mep-text-input [formControl]="form.controls.name" [maxLength]="200" />
          </mep-field>
          @if (editing() && store.doc()?.locationType !== 'ZONE') {
            <mep-field label="Thuộc vị trí" required [control]="form.controls.parentId">
              <mep-select [formControl]="form.controls.parentId" [options]="parents()" />
            </mep-field>
          }
          <mep-field
            label="Thứ tự lấy hàng"
            [control]="form.controls.pickOrder"
            hint="Số nhỏ lấy trước. Trống thì đứng sau cùng."
          >
            <mep-decimal-input [formControl]="form.controls.pickOrder" kind="integer" />
          </mep-field>
        </div>
      }
      @if (store.doc(); as location) {
        <dl class="mep-facts">
          <div>
            <dt>Kho</dt>
            <dd><mep-ref kind="WAREHOUSE" [id]="location.warehouseId" /></dd>
          </div>
          <div>
            <dt>Loại</dt>
            <dd>{{ typeNames[location.locationType] }}</dd>
          </div>
          @if (location.parentId !== null) {
            <div>
              <dt>Thuộc vị trí</dt>
              <dd><mep-ref kind="LOCATION" [id]="location.parentId" /></dd>
            </div>
          }
          <div>
            <dt>Thứ tự lấy hàng</dt>
            <dd>{{ location.pickOrder ?? '—' }}</dd>
          </div>
        </dl>
      }
    </mep-record-frame>
  `,
})
export class LocationPage extends MasterRecordPage<LocationView, LocationCreateRequest, LocationUpdateRequest> {
  /** Từ đường dẫn `:warehouseId`. */
  readonly warehouseId = input.required<string>();
  /** Từ `?parent=` khi lập mới. */
  readonly parent = input<string>();

  readonly store = inject(LocationStore);
  readonly meta = computed<MasterRecordMeta>(() => {
    const warehouse = `/masterdata/warehouses/${this.warehouseId()}`;
    return {
      noun: 'vị trí',
      list: `${warehouse}?tab=locations`,
      listLabel: 'Vị trí của kho',
      path: `${warehouse}/locations`,
      permission: 'masterdata.location',
      afterCreate: 'list',
      deactivateMessage:
        'Phiếu kho mới không chọn được vị trí này nữa. Còn vị trí con hoặc còn hàng thì chưa ngừng được.',
    };
  });
  readonly form = new FormGroup({
    code: new FormControl<string | null>(null, [trimmedLength(1, 50), Validators.pattern(CODE_PATTERN)]),
    name: new FormControl<string | null>(null, trimmedLength(1, 200)),
    locationType: new FormControl<LocationType | null>(null, Validators.required),
    parentId: new FormControl<string | null>(null),
    pickOrder: new FormControl<string | null>(null, decimalRange('0', '1000000')),
  });

  protected readonly locations = inject(WarehouseLocations);
  protected readonly codeHint = CODE_HINT;
  protected readonly typeNames = LOCATION_TYPE;

  protected readonly types = computed(() => {
    const parent = this.locations.all.items().find(({ id }) => id === this.parent());
    const allowed: readonly string[] = parent === undefined ? [] : childLocationTypes(parent.locationType);
    return optionsOf(LOCATION_TYPE).filter(({ value }) => allowed.includes(value));
  });
  protected readonly parents = computed(() => {
    const location = this.store.doc();
    return location === null
      ? []
      : parentOptions(this.locations.all.items(), location, (item) =>
          LOCATION_PARENTS[location.locationType].includes(item.locationType),
        );
  });

  constructor() {
    super();
    effect(() => {
      this.locations.warehouseId = this.warehouseId();
      const underParent = this.parent() !== undefined;
      if (this.creating()) {
        untracked(() => this.form.controls.locationType.reset(underParent ? null : 'ZONE'));
      }
      if (underParent || this.editing()) {
        untracked(() => this.locations.all.load());
      }
    });
  }

  protected fill({ code, name, locationType, parentId, pickOrder }: LocationView): void {
    this.form.reset({
      code,
      name,
      locationType,
      parentId,
      pickOrder: pickOrder === null ? null : String(pickOrder),
    });
  }

  protected toCreate(): LocationCreateRequest {
    const { code, locationType } = this.form.getRawValue();
    return {
      warehouseId: this.warehouseId(),
      code: code?.trim() ?? '',
      locationType: locationType ?? 'ZONE',
      ...this.toUpdate(),
      parentId: this.parent() ?? null,
    };
  }

  protected toUpdate(): Omit<LocationUpdateRequest, 'status'> {
    const { name, parentId, pickOrder } = this.form.getRawValue();
    return {
      name: name?.trim() ?? '',
      parentId,
      pickOrder: pickOrder === null ? null : numberAttribute(pickOrder),
    };
  }

  protected unchanged({ name, parentId, pickOrder }: LocationView): Omit<LocationUpdateRequest, 'status'> {
    return { name, parentId, pickOrder };
  }
}
