import {
  ChangeDetectionStrategy,
  Component,
  computed,
  inject,
  input,
  numberAttribute,
  signal,
  untracked,
} from '@angular/core';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import type {
  AccountingGroup,
  ItemCreateRequest,
  ItemTracking,
  ItemType,
  ItemUpdateRequest,
  ItemView,
  VatCategory,
} from '@api/generated';
import { UnsavedChanges } from '@core/forms';
import { VAT_CATEGORY } from '@shared/document';
import { decimalRange, trimmedLength } from '@shared/forms';
import { Lookups } from '@shared/lookups/lookups';
import { MepDecimalInput, MepField, MepLookup, MepRef, MepSelect, MepTab, MepTabs, MepTextInput } from '@ui';
import { map, Observable } from 'rxjs';
import { CODE_WITH_SLASH_PATTERN } from '../common/codes';
import { optionsOf } from '../common/master-status';
import { RecordFrame } from '../common/record-frame';
import { MasterRecordMeta, MasterRecordPage } from '../common/record-page';
import { ItemBarcodesTab } from './item-barcodes-tab';
import { ACCOUNTING_GROUP, DEFAULT_GROUP, ITEM_TYPE, TRACKING } from './item-names';
import { ItemUnitsTab } from './item-units-tab';
import { ItemStore } from './item.store';

type Expiry = 'YES' | 'NO';

/**
 * Lập mới và chi tiết mặt hàng. Mã, loại, đơn vị cơ sở, cách theo dõi và hạn dùng không đổi được sau khi lưu (ADR 0028), nên form lập
 * mới nói rõ và hỏi lại một lần.
 */
@Component({
  selector: 'mep-item-page',
  imports: [
    ReactiveFormsModule,
    ItemBarcodesTab,
    ItemUnitsTab,
    MepDecimalInput,
    MepField,
    MepLookup,
    MepRef,
    MepSelect,
    MepTabs,
    MepTextInput,
    RecordFrame,
  ],
  providers: [ItemStore, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-record-frame [page]="this" [editable]="active() === 'info'">
      @if (tabs().length > 1) {
        <mep-tabs nav label="Thông tin mặt hàng" [tabs]="tabs()" [active]="active()" (activeChange)="openTab($event)" />
      }
      @if (formOpen()) {
        <div fields>
          @if (creating()) {
            <h2>Không đổi được sau khi lưu</h2>
            <div class="mep-form-grid">
              <mep-field
                label="Mã mặt hàng"
                required
                [control]="form.controls.code"
                hint="Chữ không dấu, số, dấu chấm, gạch."
              >
                <mep-text-input [formControl]="form.controls.code" [maxLength]="50" />
              </mep-field>
              <mep-field label="Loại" required [control]="form.controls.itemType">
                <mep-select [formControl]="form.controls.itemType" [options]="types" emptyLabel="Chọn loại" />
              </mep-field>
              <mep-field
                label="Đơn vị cơ sở"
                required
                [control]="form.controls.baseUomId"
                hint="Tồn kho và giá vốn tính theo đơn vị này."
              >
                <mep-lookup
                  [formControl]="form.controls.baseUomId"
                  placeholder="Gõ mã hoặc tên đơn vị tính"
                  [minLength]="1"
                  [search]="lookups.uoms"
                  [resolve]="resolveUom"
                />
              </mep-field>
              <mep-field label="Cách theo dõi" required [control]="form.controls.tracking">
                <mep-select [formControl]="form.controls.tracking" [options]="trackings" />
              </mep-field>
              <mep-field
                label="Hạn dùng"
                required
                [control]="form.controls.expiry"
                hint="Chỉ mặt hàng theo dõi theo lô mới có hạn dùng."
              >
                <mep-select [formControl]="form.controls.expiry" [options]="expiries" />
              </mep-field>
            </div>
            <h2>Sửa được về sau</h2>
          }
          <div class="mep-form-grid">
            <mep-field label="Tên" required [control]="form.controls.name">
              <mep-text-input [formControl]="form.controls.name" [maxLength]="200" />
            </mep-field>
            <mep-field
              label="Nhóm hạch toán"
              required
              [control]="form.controls.accountingGroup"
              hint="Tự điền theo loại. Đã có phiếu kho ghi sổ thì không đổi được nữa."
            >
              <mep-select
                [formControl]="form.controls.accountingGroup"
                [options]="groups()"
                emptyLabel="Chọn nhóm hạch toán"
              />
            </mep-field>
            <mep-field label="Thuế GTGT" required [control]="form.controls.vatCategory">
              <mep-select [formControl]="form.controls.vatCategory" [options]="vatCategories" />
            </mep-field>
            @if (value().expiry === 'YES') {
              <mep-field
                label="Số ngày hạn dùng"
                [control]="form.controls.shelfLifeDays"
                hint="Để gợi ý hạn dùng khi nhập lô mới. Để trống nếu mỗi lô mỗi khác."
              >
                <mep-decimal-input [formControl]="form.controls.shelfLifeDays" kind="integer" />
              </mep-field>
            }
          </div>
        </div>
      }
      @if (store.doc(); as item) {
        @switch (active()) {
          @case ('units') {
            <mep-item-units-tab [item]="item" />
          }
          @case ('barcodes') {
            <mep-item-barcodes-tab [item]="item" />
          }
          @default {
            <dl class="mep-facts">
              <div>
                <dt>Loại</dt>
                <dd>{{ names.type[item.itemType] }}</dd>
              </div>
              <div>
                <dt>Đơn vị cơ sở</dt>
                <dd><mep-ref kind="UOM" [id]="item.baseUomId" /></dd>
              </div>
              <div>
                <dt>Cách theo dõi</dt>
                <dd>{{ names.tracking[item.tracking] }}</dd>
              </div>
              <div>
                <dt>Hạn dùng</dt>
                <dd>
                  @if (!item.hasExpiry) {
                    Không có hạn dùng
                  } @else if (item.shelfLifeDays === null) {
                    Có, nhập theo từng lô
                  } @else {
                    {{ item.shelfLifeDays }} ngày
                  }
                </dd>
              </div>
              <div>
                <dt>Nhóm hạch toán</dt>
                <dd>{{ names.group[item.accountingGroup] }}</dd>
              </div>
              <div>
                <dt>Thuế GTGT</dt>
                <dd>{{ names.vat[item.vatCategory] }}</dd>
              </div>
            </dl>
          }
        }
      }
    </mep-record-frame>
  `,
})
export class ItemPage extends MasterRecordPage<ItemView, ItemCreateRequest, ItemUpdateRequest> {
  /** Từ `?tab=`. */
  readonly tab = input<string>();

  readonly store = inject(ItemStore);
  readonly meta = signal<MasterRecordMeta>({
    noun: 'mặt hàng',
    list: '/masterdata/items',
    listLabel: 'Mặt hàng',
    path: '/masterdata/items',
    permission: 'masterdata.item',
    afterCreate: 'detail',
    deactivateMessage: 'Mặt hàng không còn chọn được ở chứng từ mới. Chứng từ đã có giữ nguyên.',
  });
  readonly form = new FormGroup({
    code: new FormControl<string | null>(null, [trimmedLength(1, 50), Validators.pattern(CODE_WITH_SLASH_PATTERN)]),
    name: new FormControl<string | null>(null, trimmedLength(1, 200)),
    itemType: new FormControl<ItemType | null>(null, Validators.required),
    baseUomId: new FormControl<string | null>(null, Validators.required),
    tracking: new FormControl<ItemTracking>('NONE', { nonNullable: true }),
    expiry: new FormControl<Expiry>({ value: 'NO', disabled: true }, { nonNullable: true }),
    shelfLifeDays: new FormControl<string | null>(null, decimalRange('1', '36500')),
    accountingGroup: new FormControl<AccountingGroup | null>(null, Validators.required),
    vatCategory: new FormControl<VatCategory>('STANDARD', { nonNullable: true }),
  });

  protected readonly lookups = inject(Lookups);
  protected readonly resolveUom = this.lookups.resolve('UOM');
  protected readonly names = { type: ITEM_TYPE, tracking: TRACKING, group: ACCOUNTING_GROUP, vat: VAT_CATEGORY };
  protected readonly types = optionsOf(ITEM_TYPE);
  protected readonly trackings = optionsOf(TRACKING);
  protected readonly expiries = optionsOf({ NO: 'Không có hạn dùng', YES: 'Có hạn dùng' } satisfies Record<
    Expiry,
    string
  >);
  protected readonly vatCategories = optionsOf(VAT_CATEGORY);
  /** Cả ô đang khóa: loại và hạn dùng quyết định các ô khác có hiện hay không. */
  protected readonly value = toSignal(this.form.valueChanges.pipe(map(() => this.form.getRawValue())), {
    initialValue: this.form.getRawValue(),
  });
  /** Nhóm dịch vụ chỉ dành cho loại dịch vụ, và ngược lại. */
  protected readonly groups = computed(() =>
    optionsOf(ACCOUNTING_GROUP).filter(({ value }) => (value === 'SERVICE') === (this.value().itemType === 'SERVICE')),
  );

  protected readonly tabs = computed<MepTab[]>(() => {
    const item = this.store.doc();
    return [
      { key: 'info', label: 'Thông tin chung' },
      ...(item !== null && item.itemType !== 'SERVICE'
        ? [
            ...(this.session.can('masterdata.uom-conversion:read') ? [{ key: 'units', label: 'Đơn vị quy đổi' }] : []),
            { key: 'barcodes', label: 'Mã vạch' },
          ]
        : []),
    ];
  });
  protected readonly active = computed(() => {
    const wanted = this.tab();
    return this.creating() ? 'info' : (this.tabs().find((tab) => tab.key === wanted)?.key ?? 'info');
  });

  constructor() {
    super();
    const { itemType, tracking, accountingGroup } = this.form.controls;
    itemType.valueChanges.pipe(takeUntilDestroyed()).subscribe((type) => {
      if (untracked(this.creating)) {
        accountingGroup.setValue(type === null ? null : DEFAULT_GROUP[type]);
        if (type === 'SERVICE') {
          tracking.setValue('NONE');
          tracking.disable();
        } else {
          tracking.enable();
        }
      }
    });
    tracking.valueChanges.pipe(takeUntilDestroyed()).subscribe((value) => {
      if (untracked(this.creating)) {
        this.allowExpiry(value === 'LOT');
      }
    });
  }

  protected override confirmSave(): Observable<boolean> {
    if (!this.creating()) {
      return super.confirmSave();
    }
    const { code, itemType, tracking, expiry } = this.form.getRawValue();
    const chosen = [
      code?.trim(),
      itemType === null ? null : ITEM_TYPE[itemType],
      TRACKING[tracking],
      expiry === 'YES' ? 'có hạn dùng' : 'không có hạn dùng',
    ];
    return this.notifier
      .ask({
        title: 'Lưu mặt hàng mới?',
        message: `Mã, loại, đơn vị cơ sở, cách theo dõi và hạn dùng không đổi được sau khi lưu. Bạn đang chọn: ${chosen.join(', ')}.`,
        acceptLabel: 'Lưu',
      })
      .pipe(map((answer) => answer !== null));
  }

  protected fill(item: ItemView): void {
    this.form.reset({
      code: item.code,
      name: item.name,
      itemType: item.itemType,
      baseUomId: item.baseUomId,
      tracking: item.tracking,
      expiry: item.hasExpiry ? 'YES' : 'NO',
      shelfLifeDays: item.shelfLifeDays === null ? null : String(item.shelfLifeDays),
      accountingGroup: item.accountingGroup,
      vatCategory: item.vatCategory,
    });
  }

  protected toCreate(): ItemCreateRequest {
    const { code, itemType, baseUomId, tracking, expiry } = this.form.getRawValue();
    return {
      code: code?.trim() ?? '',
      itemType: itemType ?? 'RAW_MATERIAL',
      baseUomId: baseUomId ?? '',
      tracking,
      hasExpiry: expiry === 'YES',
      ...this.toUpdate(),
    };
  }

  protected toUpdate(): Omit<ItemUpdateRequest, 'status'> {
    const { name, accountingGroup, vatCategory, expiry, shelfLifeDays } = this.form.getRawValue();
    return {
      name: name?.trim() ?? '',
      accountingGroup: accountingGroup ?? 'RAW_MATERIAL',
      vatCategory,
      shelfLifeDays: expiry === 'YES' && shelfLifeDays !== null ? numberAttribute(shelfLifeDays) : null,
    };
  }

  protected unchanged(item: ItemView): Omit<ItemUpdateRequest, 'status'> {
    const { name, accountingGroup, vatCategory, shelfLifeDays } = item;
    return { name, accountingGroup, vatCategory, shelfLifeDays };
  }

  /** Mỗi lô một hạn dùng, nên chỉ mặt hàng theo dõi theo lô mới có. */
  private allowExpiry(allowed: boolean): void {
    const { expiry, shelfLifeDays } = this.form.controls;
    if (allowed) {
      expiry.enable();
    } else {
      expiry.setValue('NO');
      expiry.disable();
      shelfLifeDays.setValue(null);
    }
  }
}
