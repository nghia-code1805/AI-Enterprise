import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { noLine } from '@core/documents';
import { vietnamToday } from '@shared/dates';
import { formatViDate, formatVnd } from '@shared/format';
import { MepLineColumn, MepLineGrid, MepMoney } from '@ui';
import { OpenItemChoice, OpenItemLine } from './open-item-choice';

const text = (value: unknown): string | null => (typeof value === 'string' ? value : null);
const date = (value: unknown): string => {
  const day = text(value);
  return day === null ? '—' : formatViDate(day);
};

/** Một bên của khớp tay hay bù trừ: tích khoản nào, bao nhiêu, và tổng đã chọn. */
@Component({
  selector: 'mep-open-item-table',
  imports: [MepLineGrid, MepMoney],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2>{{ heading() }}</h2>
    @if (choice().array.length > 0) {
      <mep-line-grid
        [label]="heading()"
        [lines]="choice().array"
        [columns]="columns"
        [createLine]="noLine"
        [canAdd]="false"
        [canRemove]="false"
      />
      <p class="mep-form-total">Đã chọn: <mep-money [value]="choice().picked()" /></p>
    } @else {
      <p class="mep-form-hint" data-testid="no-open-items">{{ emptyText() }}</p>
    }
  `,
})
export class OpenItemTable {
  readonly heading = input.required<string>();
  readonly choice = input.required<OpenItemChoice>();
  readonly emptyText = input.required<string>();

  protected readonly noLine = noLine;
  private readonly today = vietnamToday();
  protected readonly columns: readonly MepLineColumn[] = [
    { field: 'picked', header: 'Chọn', kind: 'check', width: '4rem' },
    { field: 'name', header: 'Chứng từ', kind: 'display', text: ({ name }) => text(name) ?? '' },
    { field: 'docDate', header: 'Ngày', kind: 'display', width: '7rem', text: ({ docDate }) => date(docDate) },
    {
      field: 'dueDate',
      header: 'Hạn',
      kind: 'display',
      width: '8rem',
      text: ({ dueDate }) => {
        const due = text(dueDate);
        return due !== null && due < this.today ? `${date(due)} (quá hạn)` : date(due);
      },
    },
    {
      field: 'openAmount',
      header: 'Còn mở',
      kind: 'display',
      numeric: true,
      width: '9rem',
      text: ({ openAmount }) => {
        const amount = text(openAmount);
        return amount === null ? 'Không còn mở, nên bỏ chọn' : formatVnd(amount);
      },
    },
    {
      field: 'amount',
      header: 'Lần này',
      kind: 'decimal',
      decimal: 'money',
      required: true,
      width: '10rem',
      when: (line) => (line as OpenItemLine).controls.picked.value,
    },
  ];
}
