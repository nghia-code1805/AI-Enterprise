import {
  ChangeDetectionStrategy,
  Component,
  computed,
  effect,
  inject,
  input,
  output,
  signal,
  untracked,
} from '@angular/core';
import { FormArray, FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import type { PostingRuleCreateRequest, PostingRuleLineView, PostingRuleView } from '@api/generated';
import { LinesForm } from '@core/forms';
import { vietnamToday } from '@shared/dates';
import { trimmedLength } from '@shared/forms';
import { Lookups } from '@shared/lookups';
import { optionsOf } from '@shared/records';
import { MepDateInput, MepField, MepLineColumn, MepLineGrid, MepSelect, MepTextInput } from '@ui';
import { PARTNER_NAME } from '../common/names';
import { RULE_EVENTS } from './posting-rule.store';
import { isBlankRuleLine, PATH_LENGTH, RuleLine, ruleLine, ruleLineRequest, SIDES } from './rule-lines';

/** Điều đã biết khi thêm quy tắc: loại chứng từ và ngày của sự kiện đang lỗi, hoặc quy tắc được chép. */
export interface RuleStart {
  eventCode: string | null;
  effectiveFrom: string | null;
  description: string | null;
  lines: readonly PostingRuleLineView[];
}

const NOTHING_KNOWN: RuleStart = { eventCode: null, effectiveFrom: null, description: null, lines: [] };

/** Form quy tắc hạch toán. Loại chứng từ và ngày hiệu lực chỉ chọn lúc thêm. */
@Component({
  selector: 'mep-posting-rule-form',
  imports: [MepDateInput, MepField, MepLineGrid, MepSelect, MepTextInput, ReactiveFormsModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <form [formGroup]="form" novalidate (ngSubmit)="submit()">
      <div class="mep-form-grid">
        @if (rule() === null) {
          <mep-field label="Loại chứng từ" required [control]="form.controls.eventCode">
            <mep-select formControlName="eventCode" [options]="events" />
          </mep-field>
          <mep-field
            label="Hiệu lực từ"
            required
            hint="Chứng từ có ngày từ hôm đó trở đi dùng quy tắc này."
            [control]="form.controls.effectiveFrom"
          >
            <mep-date-input formControlName="effectiveFrom" />
          </mep-field>
        }
        <mep-field class="mep-form-wide" label="Diễn giải" required [control]="form.controls.description">
          <mep-text-input formControlName="description" [maxLength]="500" />
        </mep-field>
      </div>
      <h2>Các dòng</h2>
      <p class="mep-form-hint">
        Mỗi dòng nêu số hiệu tài khoản cố định, hoặc tên trường chứa số hiệu, và tên trường chứa số tiền. Tên trường xem
        ở phần nội dung của một sự kiện cùng loại, trên trang Hạch toán lỗi.
      </p>
      <p>
        <label>
          <input type="checkbox" [checked]="advanced()" (change)="advanced.set(!advanced())" />
          Hiện các cột ít dùng (đơn vị, lệnh sản xuất, chứng từ được đóng công nợ)
        </label>
      </p>
      <mep-line-grid
        [keepWidths]="true"
        label="Các dòng của quy tắc"
        [lines]="lines"
        [columns]="columns()"
        [createLine]="newLine"
      />
      @if (linesError(); as text) {
        <p class="mep-form-error" role="alert">{{ text }}</p>
      }
      <div class="mep-form-actions">
        <button type="submit" class="mep-button" [disabled]="busy()">{{ busy() ? 'Đang lưu…' : 'Lưu' }}</button>
        <button type="button" class="mep-button mep-button-secondary" [disabled]="busy()" (click)="cancelled.emit()">
          Hủy bỏ
        </button>
      </div>
    </form>
  `,
})
export class PostingRuleForm extends LinesForm {
  /** Quy tắc đang sửa; `null` là thêm mới. */
  readonly rule = input<PostingRuleView | null>(null);
  readonly start = input<RuleStart>(NOTHING_KNOWN);
  readonly submitted = output<PostingRuleCreateRequest>();

  protected override readonly lineNoun = 'dòng của quy tắc';
  protected override readonly maxLines = 50;
  protected override readonly fieldOfCode = { 'MEP-ACC-POSTING-RULE-EXISTS': 'effectiveFrom' };

  private readonly lookups = inject(Lookups);
  protected readonly events = RULE_EVENTS;
  protected readonly newLine = (): RuleLine => ruleLine();
  protected readonly lines = new FormArray<RuleLine>([]);
  protected readonly form = new FormGroup({
    eventCode: new FormControl<string | null>(null, Validators.required),
    effectiveFrom: new FormControl<string | null>(null, Validators.required),
    description: new FormControl<string | null>(null, trimmedLength(1, 500)),
    lines: this.lines,
  });

  protected readonly advanced = signal(false);
  protected readonly columns = computed<readonly MepLineColumn[]>(() => [
    { field: 'side', header: 'Bên', kind: 'select', options: SIDES, required: true, width: '6rem' },
    {
      field: 'accountCode',
      header: 'Tài khoản',
      kind: 'lookup',
      width: '14rem',
      search: this.accounts,
      resolve: this.lookups.resolveAccount,
    },
    { field: 'accountField', header: 'hoặc trường số hiệu', kind: 'text', maxLength: PATH_LENGTH, width: '11rem' },
    {
      field: 'amountField',
      header: 'Trường số tiền',
      kind: 'text',
      maxLength: PATH_LENGTH,
      required: true,
      width: '11rem',
    },
    { field: 'foreachField', header: 'Lặp theo danh sách', kind: 'text', maxLength: PATH_LENGTH, width: '11rem' },
    { field: 'partnerType', header: 'Đối tượng', kind: 'select', options: this.partnerTypes, width: '9rem' },
    { field: 'partnerField', header: 'Trường đối tượng', kind: 'text', maxLength: PATH_LENGTH, width: '10rem' },
    ...(this.advanced() ? this.rareColumns : []),
  ]);
  private readonly accounts = this.lookups.accounts();
  private readonly partnerTypes = optionsOf(PARTNER_NAME);
  private readonly rareColumns: readonly MepLineColumn[] = [
    { field: 'settleDocType', header: 'Loại chứng từ được đóng', kind: 'text', maxLength: 30, width: '11rem' },
    {
      field: 'settleDocField',
      header: 'Trường chứng từ được đóng',
      kind: 'text',
      maxLength: PATH_LENGTH,
      width: '11rem',
    },
    { field: 'orgUnitField', header: 'Trường đơn vị', kind: 'text', maxLength: PATH_LENGTH, width: '10rem' },
    {
      field: 'productionOrderField',
      header: 'Trường lệnh sản xuất',
      kind: 'text',
      maxLength: PATH_LENGTH,
      width: '11rem',
    },
  ];

  constructor() {
    super();
    effect(() => {
      const rule = this.rule();
      const known = rule ?? this.start();
      untracked(() => {
        this.lines.clear();
        this.form.reset({
          eventCode: known.eventCode,
          effectiveFrom: known.effectiveFrom ?? vietnamToday(),
          description: known.description,
        });
        for (const line of known.lines) {
          this.lines.push(ruleLine(line));
        }
        if (this.lines.length === 0) {
          this.lines.push(ruleLine({ side: 'DEBIT' }));
          this.lines.push(ruleLine({ side: 'CREDIT' }));
        }
        this.advanced.set(
          known.lines.some(
            ({ settleDocType, orgUnitField, productionOrderField }) =>
              settleDocType !== null || orgUnitField !== null || productionOrderField !== null,
          ),
        );
      });
    });
  }

  protected isBlank(line: FormGroup): boolean {
    return isBlankRuleLine(line as RuleLine);
  }

  protected submit(): void {
    if (!this.complete()) {
      return;
    }
    const { eventCode, effectiveFrom, description } = this.form.getRawValue();
    this.submitted.emit({
      eventCode: eventCode ?? '',
      effectiveFrom: effectiveFrom ?? '',
      description: description?.trim() ?? '',
      lines: this.lines.controls.map(ruleLineRequest),
    });
  }
}
