import {
  ChangeDetectionStrategy,
  Component,
  computed,
  effect,
  inject,
  input,
  numberAttribute,
  output,
  signal,
  untracked,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { ApiClient, OperationData } from '@api/api-client';
import type {
  NettingVoucherView,
  NettingVoucherWriteRequest,
  OpenItemView,
  PageResultCustomerSupplierLinkView,
} from '@api/generated';
import { EntryForm } from '@core/forms';
import { relatedData } from '@core/state';
import { vietnamToday } from '@shared/dates';
import { compare, subtract } from '@shared/decimal/decimal';
import { formatVnd } from '@shared/format';
import { trimmedLength } from '@shared/forms';
import { Lookups } from '@shared/lookups';
import { MepDateInput, MepField, MepLookup, MepRef, MepTextInput } from '@ui';
import { forkJoin, map, Observable, of, switchMap } from 'rxjs';
import { choicePair, openItemsOf } from '../common/open-item-choice';
import { OpenItemTable } from '../common/open-item-table';

/** Lõi nhận tối đa chừng này dòng. */
const MAX_LINES = 200;

/** Nhà cung cấp nối với khách hàng, cùng các khoản còn mở của hai bên; `supplierId` là `null` khi chưa có liên kết. */
interface Pair {
  supplierId: string | null;
  receivables: readonly OpenItemView[];
  payables: readonly OpenItemView[];
}

/** Form bù trừ: chọn khách hàng là có nhà cung cấp tương ứng, rồi tích các khoản phải thu và phải trả bằng nhau. */
@Component({
  selector: 'mep-netting-form',
  imports: [MepDateInput, MepField, MepLookup, MepRef, MepTextInput, OpenItemTable, ReactiveFormsModule, RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <form [formGroup]="form" novalidate (ngSubmit)="submit()">
      <div class="mep-form-grid">
        <mep-field label="Khách hàng" required [control]="form.controls.customerId">
          <mep-lookup
            formControlName="customerId"
            placeholder="Gõ mã, tên hoặc mã số thuế"
            [search]="lookups.customers"
            [resolve]="resolveCustomer"
          />
        </mep-field>
        <div class="mep-netting-supplier" data-testid="linked-supplier">
          <span>Cũng là nhà cung cấp</span>
          @if (pair.data()?.supplierId; as supplierId) {
            <mep-ref kind="SUPPLIER" [id]="supplierId" />
          } @else {
            <span class="mep-form-hint">Lấy theo liên kết bù trừ của khách hàng</span>
          }
        </div>
        <mep-field label="Đơn vị" required [control]="form.controls.orgUnitId">
          <mep-lookup
            formControlName="orgUnitId"
            placeholder="Gõ mã hoặc tên đơn vị"
            [search]="lookups.orgUnits"
            [resolve]="resolveOrgUnit"
          />
        </mep-field>
        <mep-field label="Ngày chứng từ" required [control]="form.controls.docDate">
          <mep-date-input formControlName="docDate" />
        </mep-field>
        <mep-field label="Số biên bản bù trừ" required [control]="form.controls.minutesNo">
          <mep-text-input formControlName="minutesNo" [maxLength]="50" />
        </mep-field>
        <mep-field
          label="Ngày biên bản"
          required
          hint="Biên bản hai bên đã ký, không sau ngày chứng từ."
          [control]="form.controls.minutesDate"
        >
          <mep-date-input formControlName="minutesDate" />
        </mep-field>
        <mep-field class="mep-form-wide" label="Diễn giải" required [control]="form.controls.description">
          <mep-text-input formControlName="description" [maxLength]="1000" />
        </mep-field>
      </div>
      @if (customerId() === null) {
        <p class="mep-form-hint">Chọn khách hàng để thấy các khoản bù trừ được.</p>
      } @else if (pair.failed()) {
        <p class="mep-note" role="alert">
          Chưa tải được công nợ của hai bên.
          <button type="button" class="mep-link-button" (click)="pair.reload()">Thử lại</button>
        </p>
      } @else if (pair.data() === null) {
        <p role="status">Đang tải…</p>
      } @else if (pair.data()?.supplierId === null) {
        <p class="mep-note" role="alert" data-testid="no-link">
          Khách hàng này chưa có liên kết bù trừ đang hiệu lực với nhà cung cấp nào.
          <a routerLink="/masterdata/partner-links">Mở trang liên kết bù trừ</a>
        </p>
      } @else {
        <div class="mep-netting-sides">
          <mep-open-item-table
            heading="Khách hàng còn phải trả ta"
            emptyText="Khách hàng không còn khoản nào phải trả."
            [choice]="receivables"
          />
          <mep-open-item-table
            heading="Ta còn phải trả nhà cung cấp"
            emptyText="Không còn khoản nào phải trả nhà cung cấp."
            [choice]="payables"
          />
        </div>
        @if (problem(); as text) {
          <p [class]="refused() ? 'mep-form-error' : 'mep-form-hint'" role="status" data-testid="netting-problem">
            {{ text }}
          </p>
        }
      }
      <div class="mep-form-actions">
        <button type="submit" class="mep-button" [disabled]="busy()">{{ busy() ? 'Đang lưu…' : 'Lưu nháp' }}</button>
        <button type="button" class="mep-button mep-button-secondary" [disabled]="busy()" (click)="cancelled.emit()">
          Hủy bỏ
        </button>
      </div>
    </form>
  `,
  styles: `
    .mep-netting-supplier {
      display: flex;
      flex-direction: column;
      gap: 0.5rem;
    }
    .mep-netting-sides {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(min(100%, 38rem), 1fr));
      align-items: start;
      gap: 1.5rem;
    }
  `,
})
export class NettingForm extends EntryForm {
  /** Bản nháp đang sửa; `null` là lập mới. */
  readonly voucher = input<NettingVoucherView | null>(null);
  readonly submitted = output<NettingVoucherWriteRequest>();

  protected readonly lookups = inject(Lookups);
  private readonly api = inject(ApiClient);
  protected readonly resolveCustomer = this.lookups.resolve('CUSTOMER');
  protected readonly resolveOrgUnit = this.lookups.resolve('ORG_UNIT');

  private readonly sides = choicePair();
  protected readonly receivables = this.sides[0];
  protected readonly payables = this.sides[1];
  protected readonly form = new FormGroup({
    customerId: new FormControl<string | null>(null, Validators.required),
    orgUnitId: new FormControl<string | null>(null, Validators.required),
    docDate: new FormControl<string | null>(null, Validators.required),
    minutesNo: new FormControl<string | null>(null, trimmedLength(1, 50)),
    minutesDate: new FormControl<string | null>(null, Validators.required),
    description: new FormControl<string | null>(null, trimmedLength(1, 1000)),
    receivables: this.receivables.array,
    payables: this.payables.array,
  });

  protected readonly customerId = signal<string | null>(null);
  protected readonly pair = relatedData<{ id: string }, Pair | null>(
    computed(() => {
      const id = this.customerId();
      return id === null ? null : { id };
    }),
    [],
    null,
    ({ id }) => this.pairOf(id),
  );
  /** Đã bấm lưu mà hai bên chưa bằng nhau. */
  protected readonly refused = signal(false);
  protected readonly problem = computed(() => {
    const receivable = this.receivables.picked();
    const payable = this.payables.picked();
    const order = compare(receivable, payable);
    if (order === 0) {
      return compare(receivable, '0') === 0 ? 'Tích ít nhất một khoản ở mỗi bên.' : null;
    }
    return order > 0
      ? `Bên phải thu nhiều hơn ${formatVnd(subtract(receivable, payable))} đồng: hai bên phải bằng nhau.`
      : `Bên phải trả nhiều hơn ${formatVnd(subtract(payable, receivable))} đồng: hai bên phải bằng nhau.`;
  });

  constructor() {
    super();
    this.form.controls.customerId.valueChanges.pipe(takeUntilDestroyed()).subscribe((id) => this.customerId.set(id));
    effect(() => {
      const voucher = this.voucher();
      untracked(() => {
        this.form.reset({
          customerId: voucher?.customerId ?? null,
          orgUnitId: voucher?.orgUnitId ?? this.ownUnit('accounting.netting:create'),
          docDate: voucher?.docDate ?? vietnamToday(),
          minutesNo: voucher?.minutesNo ?? null,
          minutesDate: voucher?.minutesDate ?? null,
          description: voucher?.description ?? null,
        });
        this.refused.set(false);
        this.showItems();
      });
    });
    effect(() => {
      this.pair.data();
      untracked(() => this.showItems());
    });
  }

  protected submit(): void {
    this.refused.set(this.problem() !== null);
    const supplierId = this.pair.data()?.supplierId ?? null;
    if (!this.complete() || this.refused() || supplierId === null) {
      return;
    }
    const { customerId, orgUnitId, docDate, minutesNo, minutesDate, description } = this.form.getRawValue();
    const receivables = this.receivables.toRequest();
    const lines = [...receivables, ...this.payables.toRequest(receivables.length)];
    if (lines.length > MAX_LINES) {
      this.showErrors({
        code: '',
        detail: '',
        errors: [
          { field: 'description', message: `Mỗi chứng từ tối đa ${String(MAX_LINES)} khoản: hãy lập nhiều chứng từ.` },
        ],
      });
      return;
    }
    this.submitted.emit({
      customerId: customerId ?? '',
      supplierId,
      orgUnitId: orgUnitId ?? '',
      docDate: docDate ?? '',
      minutesNo: minutesNo?.trim() ?? '',
      minutesDate: minutesDate ?? '',
      description: description?.trim() ?? '',
      lines,
    });
  }

  /** `lines[3].openItemId` của lõi là ô số tiền của khoản đó, ở bảng bên trái hay bên phải. */
  protected override fieldOf(field: string): string {
    const line = /^lines\[(\d+)\]/.exec(field);
    if (line === null) {
      return field === 'supplierId' ? 'customerId' : field;
    }
    const index = numberAttribute(line[1]);
    const receivable = this.receivables.rowOf(index);
    return receivable === null
      ? `payables[${String(this.payables.rowOf(index) ?? 0)}].amount`
      : `receivables[${String(receivable)}].amount`;
  }

  /** Các khoản đã lưu trên bản nháp chỉ dùng khi khách hàng chưa đổi. */
  private showItems(): void {
    const voucher = this.voucher();
    const pair = this.pair.data();
    const saved = voucher !== null && voucher.customerId === this.customerId() ? voucher.lines : [];
    this.receivables.show(
      pair?.receivables ?? [],
      pair === null ? [] : saved.filter(({ partnerType }) => partnerType === 'CUSTOMER'),
    );
    this.payables.show(
      pair?.payables ?? [],
      pair === null ? [] : saved.filter(({ partnerType }) => partnerType === 'SUPPLIER'),
    );
  }

  private pairOf(customerId: string): Observable<Pair> {
    return this.api
      .get<OperationData, { 200: PageResultCustomerSupplierLinkView }>({
        url: '/api/customer-supplier-links',
        query: { customerId, status: 'ACTIVE', page: 0, size: 1 },
      })
      .pipe(
        switchMap(({ items: [link] }) =>
          link === undefined
            ? of({ supplierId: null, receivables: [], payables: [] })
            : forkJoin([
                openItemsOf(this.api, 'CUSTOMER', customerId, 'DEBIT'),
                openItemsOf(this.api, 'SUPPLIER', link.supplierId, 'CREDIT'),
              ]).pipe(
                map(([receivables, payables]) => ({
                  supplierId: link.supplierId,
                  receivables: receivables.items,
                  payables: payables.items,
                })),
              ),
        ),
      );
  }
}
