import { ChangeDetectionStrategy, Component, effect, inject, input, output, untracked } from '@angular/core';
import { FormArray, FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import type { AssetDisposalKind, AssetDisposalLineView, AssetDisposalRequest, AssetDisposalView } from '@api/generated';
import { LinesForm } from '@core/forms';
import { vietnamToday } from '@shared/dates';
import { trimmedLength } from '@shared/forms';
import { Lookups } from '@shared/lookups';
import { optionsOf } from '@shared/records';
import { MepDateInput, MepField, MepLineColumn, MepLineGrid, MepLookup, MepSelect, MepTextInput } from '@ui';
import { DISPOSAL_CREATE } from '../cards/card';
import { cardKey, CardLookup, cardOf } from './card-lookup';
import { DISPOSAL_KIND } from './disposal.store';

type LineForm = FormGroup<{ card: FormControl<string | null>; writeOffAccount: FormControl<string | null> }>;

/** Form ghi giảm: chọn thẻ; khấu hao còn thiếu và giá trị còn lại do hệ thống tính khi lưu. */
@Component({
  selector: 'mep-disposal-form',
  imports: [MepDateInput, MepField, MepLineGrid, MepLookup, MepSelect, MepTextInput, ReactiveFormsModule],
  providers: [CardLookup],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <form [formGroup]="form" novalidate (ngSubmit)="submit()">
      <div class="mep-form-grid">
        <mep-field label="Hình thức" required [control]="form.controls.kind">
          <mep-select formControlName="kind" [options]="kinds" emptyLabel="Chọn hình thức" />
        </mep-field>
        <mep-field label="Đơn vị" required [control]="form.controls.orgUnitId">
          <mep-lookup
            formControlName="orgUnitId"
            placeholder="Gõ mã hoặc tên đơn vị"
            [search]="lookups.orgUnits"
            [resolve]="resolveOrgUnit"
          />
        </mep-field>
        <mep-field
          label="Ngày ghi giảm"
          required
          hint="Khấu hao của tài sản tính tới hết tháng này."
          [control]="form.controls.docDate"
        >
          <mep-date-input formControlName="docDate" />
        </mep-field>
        <mep-field label="Số biên bản" required [control]="form.controls.minutesNo">
          <mep-text-input formControlName="minutesNo" [maxLength]="50" />
        </mep-field>
        <mep-field label="Ngày biên bản" required hint="Không sau ngày ghi giảm." [control]="form.controls.minutesDate">
          <mep-date-input formControlName="minutesDate" />
        </mep-field>
        <mep-field class="mep-form-wide" label="Lý do" required [control]="form.controls.reason">
          <mep-text-input formControlName="reason" [maxLength]="500" />
        </mep-field>
      </div>
      <h2>Thẻ ghi giảm</h2>
      <p class="mep-form-hint">
        Chọn thẻ tài sản cố định hoặc thẻ chi phí chờ phân bổ. Lưu xong hệ thống tính khấu hao còn thiếu và giá trị còn
        lại. Để trống tài khoản thì giá trị còn lại của tài sản ghi vào 811, phần chưa phân bổ ghi vào tài khoản chi phí
        của thẻ. Tài sản mất chưa rõ nguyên nhân thì chọn 1381.
      </p>
      <mep-line-grid label="Thẻ ghi giảm" [lines]="lines" [columns]="columns" [createLine]="createLine" />
      @if (linesError(); as text) {
        <p class="mep-form-error" role="alert">{{ text }}</p>
      }
      <div class="mep-form-actions">
        <button type="submit" class="mep-button" [disabled]="busy()">{{ busy() ? 'Đang lưu…' : 'Lưu nháp' }}</button>
        <button type="button" class="mep-button mep-button-secondary" [disabled]="busy()" (click)="cancelled.emit()">
          Hủy bỏ
        </button>
      </div>
    </form>
  `,
})
export class DisposalForm extends LinesForm {
  /** Bản nháp đang sửa; `null` là lập mới. */
  readonly disposal = input<AssetDisposalView | null>(null);
  /** Thẻ chọn sẵn khi lập mới, dạng `cardKey`. */
  readonly startWith = input<string | null>(null);
  readonly submitted = output<AssetDisposalRequest>();

  protected override readonly lineNoun = 'thẻ';
  protected readonly lookups = inject(Lookups);
  private readonly cards = inject(CardLookup);
  protected readonly resolveOrgUnit = this.lookups.resolve('ORG_UNIT');
  protected readonly kinds = optionsOf(DISPOSAL_KIND);
  protected readonly createLine = (): LineForm => lineForm(null, null);
  protected readonly columns: readonly MepLineColumn[] = [
    {
      field: 'card',
      header: 'Thẻ',
      kind: 'lookup',
      required: true,
      search: this.cards.search,
      resolve: this.cards.resolve,
    },
    {
      field: 'writeOffAccount',
      header: 'Giá trị còn lại vào tài khoản',
      kind: 'lookup',
      width: '20rem',
      search: this.lookups.accounts('811', '1381', '627', '641', '642'),
      resolve: this.lookups.resolveAccount,
    },
  ];

  protected readonly lines = new FormArray<LineForm>([]);
  protected readonly form = new FormGroup({
    kind: new FormControl<AssetDisposalKind | null>(null, Validators.required),
    orgUnitId: new FormControl<string | null>(null, Validators.required),
    docDate: new FormControl<string | null>(null, Validators.required),
    minutesNo: new FormControl<string | null>(null, trimmedLength(1, 50)),
    minutesDate: new FormControl<string | null>(null, Validators.required),
    reason: new FormControl<string | null>(null, trimmedLength(10, 500)),
    lines: this.lines,
  });

  constructor() {
    super();
    effect(() => {
      const disposal = this.disposal();
      const startWith = this.startWith();
      untracked(() => {
        this.lines.clear();
        this.lines.push(
          disposal === null
            ? lineForm(startWith, null)
            : disposal.lines.map((line) => lineForm(keyOfLine(line), line.writeOffAccount)),
        );
        this.form.reset({
          kind: disposal?.kind ?? null,
          orgUnitId: disposal?.orgUnitId ?? this.ownUnit(DISPOSAL_CREATE),
          docDate: disposal?.docDate ?? vietnamToday(),
          minutesNo: disposal?.minutesNo ?? null,
          minutesDate: disposal?.minutesDate ?? null,
          reason: disposal?.reason ?? null,
          lines: this.lines.getRawValue(),
        });
      });
    });
  }

  protected isBlank(line: FormGroup): boolean {
    return (line as LineForm).controls.card.value === null;
  }

  protected submit(): void {
    if (!this.complete()) {
      return;
    }
    const { kind, orgUnitId, docDate, minutesNo, minutesDate, reason, lines } = this.form.getRawValue();
    this.submitted.emit({
      kind: kind ?? 'SCRAP',
      orgUnitId: orgUnitId ?? '',
      docDate: docDate ?? '',
      minutesNo: minutesNo?.trim() ?? '',
      minutesDate: minutesDate ?? '',
      reason: reason?.trim() ?? '',
      lines: lines.map(({ card, writeOffAccount }) => {
        const chosen = cardOf(card);
        return {
          fixedAssetId: chosen?.kind === 'FIXED_ASSET' ? chosen.id : null,
          deferredExpenseId: chosen?.kind === 'DEFERRED_EXPENSE' ? chosen.id : null,
          writeOffAccount,
        };
      }),
    });
  }

  /** Lõi nói về cả dòng (`lines[2]`): câu đó thuộc về thẻ của dòng. */
  protected override fieldOf(field: string): string {
    return /^lines\[\d+\]$/.test(field) ? `${field}.card` : field;
  }
}

export const keyOfLine = ({ fixedAssetId, deferredExpenseId }: AssetDisposalLineView): string =>
  fixedAssetId !== null ? cardKey('FIXED_ASSET', fixedAssetId) : cardKey('DEFERRED_EXPENSE', deferredExpenseId ?? '');

const lineForm = (card: string | null, writeOffAccount: string | null): LineForm =>
  new FormGroup({
    card: new FormControl<string | null>(card, Validators.required),
    writeOffAccount: new FormControl<string | null>(writeOffAccount),
  });
