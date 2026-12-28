import { ChangeDetectionStrategy, Component, inject, numberAttribute, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import type { UomCreateRequest, UomUpdateRequest, UomView } from '@api/generated';
import { UnsavedChanges } from '@core/forms';
import { trimmedLength } from '@shared/forms';
import { MepField, MepSelect, MepTextInput } from '@ui';
import { CODE_HINT, CODE_WITH_SLASH_PATTERN } from '../common/codes';
import { optionsOf } from '../common/master-status';
import { RecordFrame } from '../common/record-frame';
import { MasterRecordMeta, MasterRecordPage } from '../common/record-page';
import { UomStore } from './uom.store';

/** Lập mới và chi tiết đơn vị tính. */
@Component({
  selector: 'mep-uom-page',
  imports: [ReactiveFormsModule, MepField, MepSelect, MepTextInput, RecordFrame],
  providers: [UomStore, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-record-frame [page]="this">
      @if (formOpen()) {
        <div fields class="mep-form-grid">
          @if (creating()) {
            <mep-field label="Mã đơn vị tính" required [control]="form.controls.code" [hint]="codeHint">
              <mep-text-input [formControl]="form.controls.code" [maxLength]="20" />
            </mep-field>
          }
          <mep-field label="Tên" required [control]="form.controls.name">
            <mep-text-input [formControl]="form.controls.name" [maxLength]="100" />
          </mep-field>
          <mep-field
            label="Số chữ số lẻ của số lượng"
            required
            [control]="form.controls.decimals"
            hint="0 cho đơn vị đếm được như cái, thùng. Có số lẻ cho kg, mét."
          >
            <mep-select [formControl]="form.controls.decimals" [options]="decimals" />
          </mep-field>
        </div>
      }
      @if (store.doc(); as uom) {
        <dl class="mep-facts">
          <div>
            <dt>Số chữ số lẻ của số lượng</dt>
            <dd>{{ uom.decimals }}</dd>
          </div>
        </dl>
      }
    </mep-record-frame>
  `,
})
export class UomPage extends MasterRecordPage<UomView, UomCreateRequest, UomUpdateRequest> {
  readonly store = inject(UomStore);
  readonly meta = signal<MasterRecordMeta>({
    noun: 'đơn vị tính',
    list: '/masterdata/uoms',
    listLabel: 'Đơn vị tính',
    path: '/masterdata/uoms',
    permission: 'masterdata.uom',
    afterCreate: 'list',
    deactivateMessage:
      'Đơn vị tính không còn chọn được cho mặt hàng mới. Mặt hàng còn đang dùng nó thì chưa ngừng được.',
  });
  readonly form = new FormGroup({
    code: new FormControl<string | null>(null, [trimmedLength(1, 20), Validators.pattern(CODE_WITH_SLASH_PATTERN)]),
    name: new FormControl<string | null>(null, trimmedLength(1, 100)),
    decimals: new FormControl<string | null>('0', Validators.required),
  });

  protected readonly codeHint = CODE_HINT;
  protected readonly decimals = optionsOf({ 0: '0', 1: '1', 2: '2', 3: '3', 4: '4' });

  protected fill({ code, name, decimals }: UomView): void {
    this.form.reset({ code, name, decimals: String(decimals) });
  }

  protected toCreate(): UomCreateRequest {
    return { code: this.form.value.code?.trim() ?? '', ...this.toUpdate() };
  }

  protected toUpdate(): Omit<UomUpdateRequest, 'status'> {
    const { name, decimals } = this.form.getRawValue();
    return { name: name?.trim() ?? '', decimals: numberAttribute(decimals) };
  }

  protected unchanged({ name, decimals }: UomView): Omit<UomUpdateRequest, 'status'> {
    return { name, decimals };
  }
}
