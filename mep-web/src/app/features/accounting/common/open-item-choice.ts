import { signal } from '@angular/core';
import { FormArray, FormControl, FormGroup, Validators } from '@angular/forms';
import { ApiClient, OperationData } from '@api/api-client';
import type { ItemSide, OpenItemSourceView, OpenItemView, PageResultOpenItemView, PartnerType } from '@api/generated';
import { FIRST_PAGE } from '@core/documents';
import { compare, subtract, sum } from '@shared/decimal/decimal';
import { workTypeLabel } from '@shared/document';
import { decimalRange } from '@shared/forms';
import type { Observable } from 'rxjs';

export type OpenItemLine = FormGroup<{
  picked: FormControl<boolean>;
  openItemId: FormControl<string>;
  name: FormControl<string>;
  docDate: FormControl<string>;
  dueDate: FormControl<string | null>;
  /** `null` là khoản đã lưu trên bản nháp mà nay không còn mở. */
  openAmount: FormControl<string | null>;
  amount: FormControl<string | null>;
}>;

/** Một dòng đã lưu của bản nháp bù trừ. */
export interface SavedChoice {
  openItemId: string;
  amount: string;
  openItem: OpenItemSourceView;
}

/** "Hóa đơn bán HDB-2026-000012", "Số dư đầu kỳ HD-0125". */
export const openItemName = ({ sourceDocType }: { sourceDocType: string }, docNo: string | null): string =>
  `${workTypeLabel(sourceDocType)} ${docNo ?? ''}`.trim();

/** Các khoản còn mở của một đối tác, cũ nhất trước. */
export const openItemsOf = (
  api: ApiClient,
  partnerType: PartnerType,
  partnerId: string,
  side?: ItemSide,
): Observable<PageResultOpenItemView> =>
  api.get<OperationData, { 200: PageResultOpenItemView }>({
    url: '/api/open-items',
    query: {
      partnerType,
      partnerId,
      status: 'OPEN',
      sort: 'docDate,asc',
      ...FIRST_PAGE,
      ...(side === undefined ? {} : { side }),
    },
  });

/** Các khoản mở của một bên để tích: khoản nào, bao nhiêu. Khớp tay và bù trừ đều có hai bên như vậy, và hai bên phải bằng nhau. */
export class OpenItemChoice {
  readonly array = new FormArray<OpenItemLine>([]);
  /** Tổng số tiền của các khoản đang tích. */
  readonly picked = signal('0');
  /** Bên kia, để tích một khoản thì điền sẵn đúng phần còn thiếu. */
  other: OpenItemChoice | null = null;
  /** Dòng thứ mấy trên màn hình ứng với từng dòng đã gửi: lõi báo lỗi theo dòng đã gửi. */
  private sent: number[] = [];
  private before = 0;

  constructor() {
    this.array.valueChanges.subscribe(() => this.count());
  }

  /** Thay cả danh sách; các dòng đã lưu được tích sẵn. */
  show(items: readonly OpenItemView[], saved: readonly SavedChoice[] = []): void {
    this.array.clear({ emitEvent: false });
    const own = new Map(saved.map((line) => [line.openItemId, line]));
    for (const item of items) {
      this.array.push(this.line(item, own.get(item.id)), { emitEvent: false });
      own.delete(item.id);
    }
    for (const { openItemId, amount, openItem } of own.values()) {
      this.array.push(
        lineOf({
          openItemId,
          name: openItemName(openItem, openItem.docNo),
          docDate: openItem.docDate,
          dueDate: openItem.dueDate,
          openAmount: null,
          picked: true,
          amount,
        }),
        { emitEvent: false },
      );
    }
    // Báo một lần khi đã đủ dòng: lưới vẽ lại và tổng tính lại theo sự kiện này.
    this.array.updateValueAndValidity();
  }

  /** Các khoản đang tích, đúng dạng thân gửi lõi. `before` là số dòng của bên kia đứng trước trong cùng thân. */
  toRequest(before = 0): { openItemId: string; amount: string }[] {
    this.sent = this.array.controls.flatMap(({ controls }, index) => (controls.picked.value ? [index] : []));
    this.before = before;
    return this.sent.map((row) => {
      const { openItemId, amount } = this.array.at(row).getRawValue();
      return { openItemId, amount: amount ?? '' };
    });
  }

  /** Dòng trên màn hình của phần tử thứ `index` trong thân đã gửi; `null` khi phần tử đó thuộc bên kia. */
  rowOf(index: number): number | null {
    return this.sent[index - this.before] ?? null;
  }

  private line(item: OpenItemView, saved: SavedChoice | undefined): OpenItemLine {
    const line = lineOf({
      openItemId: item.id,
      name: openItemName(item, item.sourceDocNo),
      docDate: item.docDate,
      dueDate: item.dueDate,
      openAmount: item.openAmount,
      picked: saved !== undefined,
      amount: saved?.amount ?? null,
    });
    const { picked, amount } = line.controls;
    picked.valueChanges.subscribe((on) => {
      amount.reset(on ? this.fill(item.openAmount) : null, { emitEvent: false });
      setEnabled(amount, on);
    });
    return line;
  }

  /** Phần bên kia còn thừa, khi ít hơn cả khoản; không thì cả khoản. */
  private fill(openAmount: string): string {
    const missing = subtract(this.other?.picked() ?? '0', this.picked());
    return compare(missing, '0') > 0 && compare(missing, openAmount) < 0 ? missing : openAmount;
  }

  private count(): void {
    this.picked.set(
      sum(this.array.controls.map(({ controls }) => (controls.picked.value ? (controls.amount.value ?? '0') : '0'))),
    );
  }
}

/** Hai bên biết nhau. */
export function choicePair(): [OpenItemChoice, OpenItemChoice] {
  const [first, second] = [new OpenItemChoice(), new OpenItemChoice()];
  first.other = second;
  second.other = first;
  return [first, second];
}

const setEnabled = (control: FormControl, on: boolean): void =>
  on ? control.enable({ emitEvent: false }) : control.disable({ emitEvent: false });

function lineOf(from: {
  openItemId: string;
  name: string;
  docDate: string;
  dueDate: string | null;
  openAmount: string | null;
  picked: boolean;
  amount: string | null;
}): OpenItemLine {
  const fixed = <T>(value: T) => new FormControl<T>(value, { nonNullable: true });
  const amount = new FormControl<string | null>(from.amount, [
    Validators.required,
    decimalRange('1', from.openAmount ?? from.amount ?? '1'),
  ]);
  setEnabled(amount, from.picked);
  const line: OpenItemLine = new FormGroup({
    picked: fixed(from.picked),
    openItemId: fixed(from.openItemId),
    name: fixed(from.name),
    docDate: fixed(from.docDate),
    dueDate: new FormControl(from.dueDate),
    openAmount: new FormControl(from.openAmount),
    amount,
  });
  if (from.openAmount === null) {
    line.controls.picked.valueChanges.subscribe((on) => setEnabled(amount, on));
  }
  return line;
}
