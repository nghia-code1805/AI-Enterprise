import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import type { FormGroup } from '@angular/forms';
import { noLine } from '@core/documents';
import { compare, subtract } from '@shared/decimal/decimal';
import { vietnamToday } from '@shared/dates';
import { formatViDate, formatVnd } from '@shared/format';
import { MepLineColumn, MepLineGrid } from '@ui';
import { DebtLine, DebtLines } from './debt-lines';

const text = (value: unknown): string | null => (typeof value === 'string' ? value : null);

/** Bảng tích khoản nợ, cùng câu nói phần tiền thừa hoặc thiếu so với số tiền của phiếu. */
@Component({
  selector: 'mep-debt-table',
  imports: [MepLineGrid],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (debts.failed()) {
      <p class="mep-note" role="alert">
        Chưa tải được các khoản còn nợ.
        <button type="button" class="mep-link-button" (click)="debts.reload()">Thử lại</button>
      </p>
    } @else if (debts.debts() === null) {
      <p class="mep-form-hint" role="status">{{ debts.loading() ? 'Đang tải các khoản còn nợ…' : prompt() }}</p>
    } @else {
      @if (debts.debts()?.length === 0) {
        <p class="mep-form-hint" data-testid="no-debts">{{ emptyText() }}</p>
      }
      @if (debts.array.length > 0) {
        <mep-line-grid
          label="Các khoản còn nợ"
          [lines]="debts.array"
          [columns]="columns"
          [createLine]="noLine"
          [canAdd]="false"
          [canRemove]="false"
        />
      }
    }
    @if (error(); as message) {
      <p class="mep-form-error" role="alert">{{ message }}</p>
    }
    @if (over(); as amount) {
      <p class="mep-form-error" role="alert" data-testid="debts-over">
        Các khoản đã chọn nhiều hơn số tiền của phiếu {{ amount }} đồng. Bớt số ở một khoản, hoặc sửa số tiền.
      </p>
    } @else if (extra(); as amount) {
      <p class="mep-note" role="status" data-testid="debts-extra">{{ amount }} đồng {{ extraText() }}</p>
    }
  `,
})
export class DebtTable {
  /** Số tiền của phiếu; `null` là chưa nhập. */
  readonly amount = input.required<string | null>();
  /** Câu mời khi chưa chọn đối tác. */
  readonly prompt = input.required<string>();
  readonly emptyText = input.required<string>();
  /** Nói về phần tiền chưa đóng khoản nào: "là tiền khách trả trước." */
  readonly extraText = input('');
  readonly error = input<string | null>(null);

  protected readonly debts = inject(DebtLines);
  protected readonly noLine = noLine;
  private readonly today = vietnamToday();

  protected readonly columns: readonly MepLineColumn[] = [
    { field: 'picked', header: 'Chọn', kind: 'check', width: '4rem' },
    { field: 'name', header: 'Khoản nợ', kind: 'display', width: '16rem', text: ({ name }) => text(name) ?? '' },
    { field: 'docDate', header: 'Ngày', kind: 'display', width: '7rem', text: ({ docDate }) => date(docDate) },
    {
      field: 'dueDate',
      header: 'Hạn',
      kind: 'display',
      width: '11rem',
      text: ({ dueDate }) => {
        const due = text(dueDate);
        return due !== null && due < this.today ? `${date(due)} (quá hạn)` : date(due);
      },
    },
    {
      field: 'openAmount',
      header: 'Còn nợ',
      kind: 'display',
      numeric: true,
      width: '10rem',
      text: ({ openAmount }) => money(openAmount),
    },
    {
      field: 'amount',
      header: 'Đóng lần này',
      kind: 'decimal',
      decimal: 'money',
      required: true,
      width: '12rem',
      when: (line) => (line as DebtLine).controls.picked.value,
    },
    { field: 'note', header: 'Ghi chú', kind: 'display', width: '14rem', text: noteOf },
  ];

  /** Số thiếu, số thừa đã viết thành chữ; `null` khi không có. */
  protected readonly over = computed(() => this.gap(-1));
  protected readonly extra = computed(() => (this.extraText() === '' ? null : this.gap(1)));

  private gap(sign: 1 | -1): string | null {
    const amount = this.amount();
    if (amount === null || this.debts.debts() === null) {
      return null;
    }
    const allocated = this.debts.allocated();
    return compare(amount, allocated) === sign
      ? formatVnd(sign === 1 ? subtract(amount, allocated) : subtract(allocated, amount))
      : null;
  }
}

const date = (value: unknown): string => {
  const day = text(value);
  return day === null ? '—' : formatViDate(day);
};
const money = (value: unknown): string => {
  const amount = text(value);
  return amount === null ? '—' : formatVnd(amount);
};

function noteOf({ openAmount, heldAmount }: ReturnType<FormGroup['getRawValue']>): string {
  if (openAmount === null) {
    return 'Không còn trong sổ công nợ, nên bỏ chọn';
  }
  const held = text(heldAmount) ?? '0';
  return compare(held, '0') > 0 ? `Phiếu khác đang giữ ${formatVnd(held)}` : '';
}
