import { inject, Injectable, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormArray, FormControl, FormGroup, Validators } from '@angular/forms';
import { ApiClient, OperationData } from '@api/api-client';
import type { OpenDebtView, SettledItemView } from '@api/generated';
import { compare, subtract, sum } from '@shared/decimal/decimal';
import { workTypeLabel } from '@shared/document';
import { decimalRange } from '@shared/forms';
import { catchError, EMPTY, Observable, of, Subject, switchMap, tap } from 'rxjs';

/** Khoản nợ mà phiếu đang lập sẽ đóng: bên nào nợ bên nào. */
export type DebtSide = 'CUSTOMER_DEBT' | 'SUPPLIER_CREDIT' | 'SUPPLIER_DEBT' | 'CUSTOMER_CREDIT';

/** Một dòng của phiếu đã lưu. */
export interface SettledLine {
  settleDocType: string;
  settleDocId: string;
  amount: string;
  /** Có khi dòng chỉ đích danh một khoản công nợ mở (nợ đầu kỳ, ghi tăng tài sản). */
  openItem: SettledItemView | null;
}

export type DebtLine = FormGroup<{
  picked: FormControl<boolean>;
  settleDocType: FormControl<string>;
  settleDocId: FormControl<string>;
  name: FormControl<string>;
  docDate: FormControl<string | null>;
  dueDate: FormControl<string | null>;
  openAmount: FormControl<string | null>;
  heldAmount: FormControl<string>;
  amount: FormControl<string | null>;
}>;

/** "Hóa đơn bán HDB-2026-000012", "Số dư đầu kỳ HD-0125". */
export const debtName = (docType: string, docNo: string | null): string =>
  docNo === null ? workTypeLabel(docType) : `${workTypeLabel(docType)} ${docNo}`;

const keyOf = ({ settleDocType, settleDocId }: { settleDocType: string; settleDocId: string }): string =>
  `${settleDocType}:${settleDocId}`;

function openDebts(api: ApiClient, side: DebtSide, partnerId: string): Observable<OpenDebtView[]> {
  switch (side) {
    case 'CUSTOMER_DEBT':
      return api.get<OperationData, { 200: OpenDebtView[] }>({
        url: '/api/receipts/open-debts',
        query: { customerId: partnerId },
      });
    case 'SUPPLIER_CREDIT':
      return api.get<OperationData, { 200: OpenDebtView[] }>({
        url: '/api/receipts/open-debts',
        query: { supplierId: partnerId },
      });
    case 'SUPPLIER_DEBT':
      return api.get<OperationData, { 200: OpenDebtView[] }>({
        url: '/api/payments/open-debts',
        query: { supplierId: partnerId },
      });
    case 'CUSTOMER_CREDIT':
      return api.get<OperationData, { 200: OpenDebtView[] }>({
        url: '/api/payments/customer-credits',
        query: { customerId: partnerId },
      });
  }
}

/**
 * Các khoản còn nợ của đối tác đang chọn, để tích khoản nào phiếu này đóng (TK-290). Cấp ở component của form. Lõi đã trừ phần phiếu khác
 * đang giữ, và kiểm lại lúc gửi duyệt lẫn lúc duyệt.
 */
@Injectable()
export class DebtLines {
  private readonly api = inject(ApiClient);
  readonly array = new FormArray<DebtLine>([]);
  /** Các khoản của đối tác đang chọn; `null` là chưa tải. */
  readonly debts = signal<readonly OpenDebtView[] | null>(null);
  readonly loading = signal(false);
  readonly failed = signal(false);
  /** Tổng số tiền của các khoản đang tích. */
  readonly allocated = signal('0');
  /** Số tiền điền sẵn khi tích một khoản còn đóng được `available`; form đổi được theo số tiền đã gõ. */
  fill: (available: string) => string = (available) => available;

  private readonly requests = new Subject<{ side: DebtSide; partnerId: string } | null>();
  private asked: { side: DebtSide; partnerId: string } | null = null;
  private saved: { partnerId: string | null; lines: readonly SettledLine[] } = { partnerId: null, lines: [] };
  private wanted: string | null = null;
  /** Dòng thứ mấy trên màn hình ứng với từng dòng đã gửi: lõi báo lỗi theo dòng đã gửi. */
  private sent: number[] = [];

  constructor() {
    this.requests
      .pipe(
        tap((wanted) => {
          this.debts.set(null);
          this.failed.set(false);
          this.loading.set(wanted !== null);
          this.rebuild();
        }),
        switchMap((wanted) =>
          wanted === null
            ? of(null)
            : openDebts(this.api, wanted.side, wanted.partnerId).pipe(
                catchError(() => {
                  this.loading.set(false);
                  this.failed.set(true);
                  return EMPTY;
                }),
              ),
        ),
        takeUntilDestroyed(),
      )
      .subscribe((found) => {
        this.loading.set(false);
        this.debts.set(found);
        this.rebuild();
      });
    this.array.valueChanges.pipe(takeUntilDestroyed()).subscribe(() => this.count());
  }

  /** Bắt đầu một form: các dòng đã lưu của bản nháp, hoặc chứng từ cần tích sẵn khi lập từ hóa đơn. */
  begin(partnerId: string | null, lines: readonly SettledLine[], settleDocId: string | null = null): void {
    this.saved = { partnerId, lines };
    this.wanted = settleDocId;
    this.asked = null;
  }

  /** Đối tác đang chọn trên form. Gọi lại với cùng đối tác thì không tải lại. */
  show(side: DebtSide, partnerId: string | null): void {
    if (this.asked?.side === side && this.asked.partnerId === partnerId) {
      return;
    }
    this.asked = partnerId === null ? null : { side, partnerId };
    this.requests.next(this.asked);
  }

  reload(): void {
    this.requests.next(this.asked);
  }

  /** Các khoản đang tích, đúng dạng thân gửi lõi. */
  toRequest(): { settleDocType: string; settleDocId: string; amount: string }[] {
    this.sent = this.array.controls.flatMap(({ controls }, index) => (controls.picked.value ? [index] : []));
    return this.sent.map((row) => {
      const { settleDocType, settleDocId, amount } = this.array.at(row).getRawValue();
      return { settleDocType, settleDocId, amount: amount ?? '' };
    });
  }

  /** Lỗi `lines[k]` của lõi về đúng dòng trên màn hình. */
  fieldOf(field: string): string {
    return field.replace(/^lines\[(\d+)\]/, (whole, index: string) => {
      const row = this.sent.find((_row, position) => String(position) === index);
      return row === undefined ? whole : `lines[${String(row)}]`;
    });
  }

  private rebuild(): void {
    this.array.clear();
    const debts = this.debts();
    if (debts !== null) {
      const own = this.asked?.partnerId === this.saved.partnerId ? this.saved.lines : [];
      const saved = new Map(own.map((line) => [keyOf(line), line]));
      for (const debt of debts) {
        this.array.push(this.line(debt, saved.get(keyOf(debt))));
        saved.delete(keyOf(debt));
      }
      for (const line of saved.values()) {
        this.array.push(this.goneLine(line));
      }
    }
    this.count();
  }

  private line(debt: OpenDebtView, saved: SettledLine | undefined): DebtLine {
    const line = lineOf({
      ...debt,
      name: debtName(debt.sourceDocType, debt.docNo),
      picked: saved !== undefined,
      amount: saved?.amount ?? null,
      limit: debt.availableAmount,
    });
    const { picked, amount } = line.controls;
    if (saved === undefined && compare(debt.availableAmount, '0') === 0) {
      picked.disable({ emitEvent: false });
    }
    picked.valueChanges.subscribe((on) => {
      amount.reset(on ? this.fill(debt.availableAmount) : null, { emitEvent: false });
      setEnabled(amount, on);
    });
    if (saved === undefined && picked.enabled && debt.sourceDocId === this.wanted) {
      picked.setValue(true);
    }
    return line;
  }

  /** Khoản của bản nháp mà nay không còn nợ, hoặc chứng từ của nó chưa vào sổ. */
  private goneLine(saved: SettledLine): DebtLine {
    const { openItem } = saved;
    const line = lineOf({
      ...saved,
      name: openItem === null ? workTypeLabel(saved.settleDocType) : debtName(openItem.sourceDocType, openItem.docNo),
      docDate: openItem?.docDate ?? null,
      dueDate: openItem?.dueDate ?? null,
      openAmount: null,
      heldAmount: '0',
      picked: true,
      limit: null,
    });
    line.controls.picked.valueChanges.subscribe((on) => setEnabled(line.controls.amount, on));
    return line;
  }

  private count(): void {
    this.allocated.set(
      sum(this.array.controls.map(({ controls }) => (controls.picked.value ? (controls.amount.value ?? '0') : '0'))),
    );
  }
}

const setEnabled = (control: FormControl, on: boolean): void =>
  on ? control.enable({ emitEvent: false }) : control.disable({ emitEvent: false });

function lineOf(from: {
  picked: boolean;
  settleDocType: string;
  settleDocId: string;
  name: string;
  docDate: string | null;
  dueDate: string | null;
  openAmount: string | null;
  heldAmount: string;
  amount: string | null;
  limit: string | null;
}): DebtLine {
  const fixed = <T>(value: T) => new FormControl<T>(value, { nonNullable: true });
  const amount = new FormControl<string | null>(from.amount, [
    Validators.required,
    decimalRange('1', from.limit ?? from.amount ?? '1'),
  ]);
  setEnabled(amount, from.picked);
  return new FormGroup({
    picked: fixed(from.picked),
    settleDocType: fixed(from.settleDocType),
    settleDocId: fixed(from.settleDocId),
    name: fixed(from.name),
    docDate: new FormControl(from.docDate),
    dueDate: new FormControl(from.dueDate),
    openAmount: new FormControl(from.openAmount),
    heldAmount: fixed(from.heldAmount),
    amount,
  });
}

/** Số điền sẵn khi tích một khoản: cả khoản, hoặc phần còn lại của số tiền người dùng đã gõ. */
export function filledAmount(available: string, total: string | null, allocated: string): string {
  const rest = total === null ? '0' : subtract(total, allocated);
  return compare(rest, '0') > 0 && compare(rest, available) < 0 ? rest : available;
}
