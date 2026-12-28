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
  untracked,
} from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import type { ItemBarcodeView, ItemView } from '@api/generated';
import { focusFirstError, showFormErrors, UnsavedChanges } from '@core/forms';
import { SessionStore } from '@core/session';
import { trimmedLength } from '@shared/forms';
import { ItemUnitsStore } from '@shared/lookups/lookups';
import { Notifier } from '@shared/notify/notifier';
import { MepField, MepRef, MepSelect, MepTag, MepTextInput } from '@ui';
import { MASTER_STATUS } from '../common/master-status';
import { RowCommands } from '../common/row-commands';
import { ItemBarcodes } from './item-rows';

/** Như `ItemBarcodeService.CODE_PATTERN` của lõi: chữ ASCII; `I|`, `L|`, `V|` dành cho tem của hệ thống. */
const BARCODE_PATTERN = /^\s*(?![ILV]\|)[!-~](?:[ -~]*[!-~])?\s*$/;

/**
 * Thẻ "Mã vạch": mỗi mã là một đơn vị tính của mặt hàng. Máy quét gõ như bàn phím rồi bấm Enter, nên Enter là lưu; lưu xong con trỏ ở
 * lại ô mã để quét tiếp.
 */
@Component({
  selector: 'mep-item-barcodes-tab',
  imports: [ReactiveFormsModule, MepField, MepRef, MepSelect, MepTag, MepTextInput],
  providers: [ItemBarcodes, ItemUnitsStore, RowCommands],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (barcodes.rows.error(); as error) {
      <p role="alert">
        Không tải được mã vạch. {{ error.detail }}
        <button type="button" class="mep-link-button" (click)="barcodes.rows.load()">Thử lại</button>
      </p>
    }
    <ul class="mep-row-list" aria-label="Mã vạch">
      @for (row of barcodes.rows.items(); track row.id) {
        <li>
          <span [class.mep-muted]="row.status === 'INACTIVE'">
            <strong>{{ row.code }}</strong> · <mep-ref kind="UOM" show="name" [id]="row.uomId" />
          </span>
          <mep-tag [label]="statuses[row.status].label" [tone]="statuses[row.status].tone" />
          @if (canUpdate()) {
            <button type="button" class="mep-link-button" [disabled]="commands.busy()" (click)="toggle(row)">
              {{ row.status === 'ACTIVE' ? 'Ngừng dùng' : 'Dùng lại' }}
            </button>
          }
        </li>
      } @empty {
        @if (!barcodes.rows.loading() && barcodes.rows.error() === null) {
          <li>Chưa có mã vạch nào.</li>
        }
      }
    </ul>
    @if (canUpdate() && item().status === 'ACTIVE') {
      <h2>Thêm mã vạch</h2>
      <form [formGroup]="form" novalidate (ngSubmit)="submit()">
        <div class="mep-form-grid">
          <mep-field label="Đơn vị tính" required [control]="form.controls.uomId">
            <mep-select formControlName="uomId" [options]="units.options(item().id)" />
          </mep-field>
          <mep-field label="Mã vạch" required [control]="form.controls.code" hint="Quét, hoặc gõ rồi bấm Enter.">
            <mep-text-input formControlName="code" [maxLength]="100" />
          </mep-field>
        </div>
        <div class="mep-form-actions">
          <button type="submit" class="mep-button" [disabled]="commands.busy()">
            {{ commands.busy() ? 'Đang lưu…' : 'Thêm' }}
          </button>
        </div>
      </form>
    }
  `,
})
export class ItemBarcodesTab {
  readonly item = input.required<ItemView>();

  protected readonly barcodes = inject(ItemBarcodes);
  protected readonly units = inject(ItemUnitsStore);
  protected readonly commands = inject(RowCommands);
  private readonly session = inject(SessionStore);
  private readonly notifier = inject(Notifier);
  private readonly destroyRef = inject(DestroyRef);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef).nativeElement;
  private readonly injector = inject(Injector);

  protected readonly statuses = MASTER_STATUS;
  protected readonly canUpdate = computed(() => this.session.can('masterdata.item:update'));
  protected readonly form = new FormGroup({
    uomId: new FormControl<string | null>(null, Validators.required),
    code: new FormControl<string | null>(null, [trimmedLength(1, 100), Validators.pattern(BARCODE_PATTERN)]),
  });

  constructor() {
    inject(UnsavedChanges).track(() => this.form.dirty, this.destroyRef);
    const itemId = computed(() => this.item().id);
    effect(() => {
      const id = itemId();
      this.barcodes.itemId = id;
      untracked(() => {
        this.barcodes.rows.load();
        this.form.reset({ uomId: this.item().baseUomId, code: null });
        this.units.load(id).subscribe();
      });
    });
    effect(() => {
      const error = this.commands.error();
      if (error !== null) {
        showFormErrors(this.form, error, {
          'MEP-MD-BARCODE-TAKEN': 'code',
          'MEP-MD-CONVERSION-INVALID': 'uomId',
        });
        focusFirstError(this.host, this.injector);
      }
    });
  }

  protected submit(): void {
    this.form.markAllAsTouched();
    const { uomId, code } = this.form.getRawValue();
    if (this.commands.busy()) {
      return;
    }
    if (this.form.invalid || uomId === null || code === null) {
      focusFirstError(this.host, this.injector);
      return;
    }
    this.commands.add(
      (key) => this.barcodes.add(code.trim(), uomId, key),
      () => {
        this.notifier.info({ title: 'Đã thêm mã vạch', detail: code.trim() });
        // Giữ đơn vị đang chọn; ô mã trống và còn con trỏ để quét mã kế tiếp.
        this.form.reset({ uomId, code: null });
        this.barcodes.rows.load();
      },
    );
  }

  protected toggle(row: ItemBarcodeView): void {
    const status = row.status === 'ACTIVE' ? 'INACTIVE' : 'ACTIVE';
    this.commands.change(
      () => this.barcodes.setStatus(row.id, status),
      () => {
        this.notifier.info({ title: status === 'ACTIVE' ? 'Đã dùng lại mã vạch' : 'Đã ngừng dùng mã vạch' });
        this.barcodes.rows.load();
      },
    );
  }
}
