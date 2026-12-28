import { ChangeDetectionStrategy, Component, computed, inject, numberAttribute, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import type { CurrencyCreateRequest, CurrencyUpdateRequest, CurrencyView } from '@api/generated';
import { UnsavedChanges } from '@core/forms';
import { trimmedLength } from '@shared/forms';
import { MepField, MepSelect, MepTextInput } from '@ui';
import { optionsOf } from '../common/master-status';
import { RecordFrame } from '../common/record-frame';
import { MasterRecordMeta, MasterRecordPage } from '../common/record-page';
import { CurrencyRates } from './currency-rates';
import { CurrencyStore } from './currency.store';

/** Mã ISO 4217; gõ chữ thường cũng được, lúc gửi đổi thành chữ hoa. */
const CURRENCY_CODE = /^\s*(?!vnd\s*$)[a-z]{3}\s*$/i;

/** Lập mới và chi tiết ngoại tệ, kèm bảng tỷ giá của nó. */
@Component({
  selector: 'mep-currency-page',
  imports: [ReactiveFormsModule, CurrencyRates, MepField, MepSelect, MepTextInput, RecordFrame],
  providers: [CurrencyStore, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-record-frame [page]="this">
      @if (formOpen()) {
        <div fields class="mep-form-grid">
          @if (creating()) {
            <mep-field
              label="Mã ngoại tệ"
              required
              [control]="form.controls.code"
              hint="Ba chữ cái theo ISO 4217, như USD, EUR. Không đổi được sau khi lưu."
            >
              <mep-text-input [formControl]="form.controls.code" [maxLength]="3" />
            </mep-field>
            <mep-field
              label="Số chữ số lẻ"
              required
              [control]="form.controls.minorUnits"
              hint="USD, EUR là 2; JPY là 0. Không đổi được sau khi lưu."
            >
              <mep-select [formControl]="form.controls.minorUnits" [options]="minorUnits" />
            </mep-field>
          }
          <mep-field label="Tên" required [control]="form.controls.name">
            <mep-text-input [formControl]="form.controls.name" [maxLength]="100" />
          </mep-field>
        </div>
      }
      @if (store.doc(); as currency) {
        <dl class="mep-facts">
          <div>
            <dt>Số chữ số lẻ</dt>
            <dd>{{ currency.minorUnits }}</dd>
          </div>
        </dl>
      }
    </mep-record-frame>
    @if (!creating() && store.doc(); as currency) {
      @if (canReadRates()) {
        <mep-currency-rates [currency]="currency" />
      }
    }
  `,
})
export class CurrencyPage extends MasterRecordPage<CurrencyView, CurrencyCreateRequest, CurrencyUpdateRequest> {
  readonly store = inject(CurrencyStore);
  readonly meta = signal<MasterRecordMeta>({
    noun: 'ngoại tệ',
    list: '/masterdata/currencies',
    listLabel: 'Ngoại tệ',
    path: '/masterdata/currencies',
    permission: 'masterdata.currency',
    afterCreate: 'detail',
    deactivateMessage:
      'Chứng từ mới không dùng được ngoại tệ này và không nhập thêm được tỷ giá. Số đã ghi sổ giữ nguyên.',
  });
  readonly form = new FormGroup({
    code: new FormControl<string | null>(null, [trimmedLength(3, 3), Validators.pattern(CURRENCY_CODE)]),
    name: new FormControl<string | null>(null, trimmedLength(1, 100)),
    minorUnits: new FormControl<string | null>('2', Validators.required),
  });

  protected readonly minorUnits = optionsOf({ 0: '0', 1: '1', 2: '2', 3: '3' });
  protected readonly canReadRates = computed(() => this.session.can('masterdata.exchange-rate:read'));

  protected fill({ code, name, minorUnits }: CurrencyView): void {
    this.form.reset({ code, name, minorUnits: String(minorUnits) });
  }

  protected toCreate(): CurrencyCreateRequest {
    const { code, minorUnits } = this.form.getRawValue();
    return {
      code: code?.trim().toUpperCase() ?? '',
      minorUnits: numberAttribute(minorUnits),
      ...this.toUpdate(),
    };
  }

  protected toUpdate(): Omit<CurrencyUpdateRequest, 'status'> {
    return { name: this.form.value.name?.trim() ?? '' };
  }

  protected unchanged({ name }: CurrencyView): Omit<CurrencyUpdateRequest, 'status'> {
    return { name };
  }
}
