import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { FormArray, FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { ApiClient } from '@api/api-client';
import type { DocumentApproval, DocumentHistoryEntry } from '@api/generated';
import { IdempotentCommand } from '@core/http';
import { DOCUMENT_STATUSES, type DocumentStatus } from '@shared/document';
import { LabelStore } from '@shared/labels';
import { Notifier } from '@shared/notify/notifier';
import {
  MepApprovalHistory,
  MepApprovalNote,
  MepDataTable,
  MepDate,
  MepDateInput,
  MepDecimalInput,
  MepDocumentStatus,
  MepField,
  MepFieldError,
  MepFilterBar,
  MepLifecycleActions,
  MepLineGrid,
  MepLookup,
  MepMoney,
  MepQuantity,
  MepRef,
  MepSelect,
  MepTabs,
  MepTag,
  MepTextInput,
  type LookupOption,
  type MepColumn,
  type MepLifecycleCan,
  type MepLineColumn,
  type MepOption,
  type MepPageChange,
} from '@ui';
import { delay, Observable, of } from 'rxjs';

interface FakeOrder {
  id: string;
  code: string;
  customer: string;
  amount: string;
  quantity: string;
  orderDate: string;
  status: DocumentStatus;
}

const CUSTOMER_NAMES = ['Công ty An Phát', 'Công ty Bình Minh', 'Cửa hàng Cường Thịnh', 'Doanh nghiệp Dũng Lạc'];

/** 45 dòng giả, dữ liệu cố định: tiền và số lượng là chuỗi như JSON của lõi. */
const FAKE_ORDERS: readonly FakeOrder[] = Array.from({ length: 45 }, (_, index): FakeOrder => {
  const serial = index + 1;
  return {
    id: `0193a000-0000-7000-8000-${String(serial).padStart(12, '0')}`,
    code: `DH-${String(serial).padStart(4, '0')}`,
    customer: CUSTOMER_NAMES[index % CUSTOMER_NAMES.length] ?? '',
    amount: `${serial * 1250000}`,
    quantity: `${serial}.5000`,
    orderDate: `2026-11-${String((index % 28) + 1).padStart(2, '0')}`,
    status: DOCUMENT_STATUSES[index % DOCUMENT_STATUSES.length] ?? 'DRAFT',
  };
});

const CUSTOMERS: readonly LookupOption[] = [
  { id: 'c-1', label: 'Công ty An Phát', description: 'MST 0100000001' },
  { id: 'c-2', label: 'Công ty Bình Minh', description: 'MST 0100000002' },
  { id: 'c-3', label: 'Cửa hàng Cường Thịnh', description: 'MST 0100000003' },
  { id: 'c-4', label: 'Doanh nghiệp Dũng Lạc', description: 'MST 0100000004' },
];

const HISTORY: readonly DocumentHistoryEntry[] = [
  {
    levelNo: 1,
    separationException: false,
    actorId: '0193a000-0000-7000-8000-0000000000a1',
    occurredAt: '2026-11-30T02:15:00Z',
    action: 'SUBMIT',
    comment: null,
  },
  {
    levelNo: 1,
    separationException: false,
    actorId: '0193a000-0000-7000-8000-0000000000a2',
    occurredAt: '2026-11-30T03:40:00Z',
    action: 'RETURN',
    comment: 'Thiếu điều khoản thanh toán.',
  },
  {
    levelNo: 1,
    separationException: false,
    actorId: '0193a000-0000-7000-8000-0000000000a2',
    occurredAt: '2026-12-01T01:05:00Z',
    action: 'APPROVE',
    comment: 'Đã bổ sung, đồng ý.',
  },
];

const NAMES: Readonly<Record<string, string>> = {
  '0193a000-0000-7000-8000-0000000000a1': 'Nhân viên bán hàng A',
  '0193a000-0000-7000-8000-0000000000a2': 'Trưởng bộ phận bán hàng',
};

/** Thay cho `GET /api/labels/{loại}`. */
function fakeLabels({ query }: { query: { ids: string[] } }): Observable<unknown> {
  return of(query.ids.map((id) => ({ id, code: id.slice(-4), name: NAMES[id] ?? `Mẫu ${id}`, inactive: false })));
}

/**
 * Trang trình bày mọi thành phần `mep-ui` với dữ liệu giả, để xem và thử bằng mắt (`/dev/showcase`). **Chỉ có ở bản
 * dev/test**: bản production thay `dev-routes.ts` bằng mảng rỗng, và `check:dist` đỏ nếu dấu `data-mep-showcase` còn
 * trong gói. Không gọi API thật.
 */
@Component({
  selector: 'mep-showcase-page',
  imports: [
    ReactiveFormsModule,
    MepApprovalHistory,
    MepApprovalNote,
    MepDataTable,
    MepDate,
    MepDocumentStatus,
    MepFieldError,
    MepLifecycleActions,
    MepLookup,
    MepMoney,
    MepQuantity,
    MepDateInput,
    MepDecimalInput,
    MepField,
    MepFilterBar,
    MepLineGrid,
    MepRef,
    MepSelect,
    MepTabs,
    MepTag,
    MepTextInput,
  ],
  // Tên người và tên hàng cũng là dữ liệu giả: trang này không gọi lõi.
  providers: [LabelStore, { provide: ApiClient, useValue: { get: fakeLabels } }],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="mep-standalone showcase" data-mep-showcase>
      <h1>Thư viện thành phần mep-ui</h1>
      <p>Trang chỉ có ở bản dev. Dữ liệu giả, không gọi máy chủ.</p>

      <section data-testid="showcase-money">
        <h2>Tiền, số lượng, ngày</h2>
        <p>Số lớn hơn 2^53 vẫn đủ chữ số vì tiền luôn là chuỗi:</p>
        <ul>
          <li>Lớn hơn 2^53: <mep-money value="9007199254740993" /></li>
          <li>Số âm: <mep-money value="-1250000" /></li>
          <li>Rỗng: <mep-money [value]="null" /></li>
          <li>Số lượng 4 số lẻ: <mep-quantity value="12.5" /></li>
          <li>
            Ngày: <mep-date value="2026-11-30" /> / ngày giờ: <mep-date value="2026-11-30T03:15:00Z" mode="datetime" />
          </li>
        </ul>
      </section>

      <section data-testid="showcase-status">
        <h2>Bốn trạng thái chứng từ</h2>
        <p>
          @for (status of statuses; track status) {
            <mep-document-status [status]="status" />
          }
        </p>
      </section>

      <section data-testid="showcase-table">
        <h2>Bảng phân trang giả (phía máy chủ)</h2>
        <mep-data-table
          [columns]="columns"
          [rows]="pageRows()"
          [totalItems]="orders.length"
          [page]="page()"
          [size]="size()"
          [sort]="sort()"
          label="Đơn bán hàng giả"
          (pageChange)="onPage($event)"
          (sortChange)="sort.set($event)"
        />
      </section>

      <section data-testid="showcase-lookup">
        <h2>Tra cứu từ xa giả</h2>
        <label for="showcase-customer">Khách hàng</label>
        <mep-lookup
          inputId="showcase-customer"
          [formControl]="customer"
          [search]="searchCustomers"
          [resolve]="resolveCustomer"
        />
        <p>Giá trị của form (id): {{ customer.value ?? 'chưa chọn' }}</p>
        <label for="showcase-name">Tên (bắt buộc)</label>
        <input id="showcase-name" type="text" [formControl]="name" />
        <mep-field-error [control]="name" />
      </section>

      <section data-testid="showcase-lifecycle">
        <h2>Thanh thao tác theo trạng thái</h2>
        @for (status of statuses; track status) {
          <p>
            <mep-document-status [status]="status" />
            <mep-lifecycle-actions [status]="status" [can]="allCan" />
          </p>
        }
        <mep-approval-note [approval]="approval" />
      </section>

      <section data-testid="showcase-approval">
        <h2>Lịch sử duyệt mẫu</h2>
        <mep-approval-history [entries]="history" />
      </section>

      <section data-testid="showcase-command">
        <h2>Lệnh ghi có khóa chống gửi trùng</h2>
        <p>
          Nút tắt trong lúc lệnh đang chạy (<code>IdempotentCommand.pending</code>), nên bấm nhanh hai lần chỉ gửi một
          lần.
        </p>
        <button
          type="button"
          class="mep-button"
          data-testid="fake-submit"
          [disabled]="command.pending()"
          (click)="send()"
        >
          {{ command.pending() ? 'Đang gửi…' : 'Gửi (giả)' }}
        </button>
        <p>
          Số lần đã gửi: <span data-testid="fake-count">{{ sent() }}</span>, khóa gần nhất: {{ lastKey() ?? 'chưa có' }}
        </p>
      </section>

      <section data-testid="showcase-form">
        <h2>Form</h2>
        <form class="mep-form-grid" [formGroup]="form">
          <mep-field label="Tên" required hint="Tên trên hóa đơn" [control]="form.controls.name">
            <mep-text-input formControlName="name" [maxLength]="200" />
          </mep-field>
          <mep-field label="Hạn mức (VND)" [control]="form.controls.limit">
            <mep-decimal-input formControlName="limit" kind="money" />
          </mep-field>
          <mep-field label="Ngày" [control]="form.controls.day">
            <mep-date-input formControlName="day" />
          </mep-field>
          <mep-field label="Loại" [control]="form.controls.kind">
            <mep-select formControlName="kind" emptyLabel="Chưa chọn" [options]="kinds" />
          </mep-field>
        </form>
      </section>

      <section data-testid="showcase-lines">
        <h2>Bảng dòng hàng</h2>
        <p>Enter xuống dòng (dòng cuối thì thêm dòng), Ctrl+Delete xóa dòng, Esc trả lại giá trị cũ.</p>
        <mep-line-grid label="Dòng hàng mẫu" [lines]="lines" [columns]="lineColumns" [createLine]="createLine" />
      </section>

      <section data-testid="showcase-parts">
        <h2>Thanh lọc, thẻ, nhãn, tên từ id</h2>
        <mep-filter-bar placeholder="Tìm mã, tên" />
        <mep-tabs label="Thẻ mẫu" [tabs]="tabs" [active]="tab()" (activeChange)="tab.set($event)" />
        <section role="tabpanel" [id]="'panel-' + tab()" [attr.aria-labelledby]="'tab-' + tab()">
          <mep-tag label="Đang dùng" tone="good" /> <mep-tag label="Chờ duyệt" tone="waiting" />
          <mep-tag label="Từ chối" tone="bad" /> <mep-tag label="Ngừng dùng" />
          <mep-ref kind="USER" id="0193a000-0000-7000-8000-0000000000a1" />
        </section>
      </section>

      <section data-testid="showcase-notify">
        <h2>Thông báo</h2>
        <button type="button" class="mep-button" (click)="showError()">Hiện lỗi mẫu</button>
        <button type="button" class="mep-button" (click)="showInfo()">Hiện thông tin mẫu</button>
        <button type="button" class="mep-button" (click)="showQuestion()">Hỏi kèm ý kiến</button>
      </section>
    </div>
  `,
  styles: `
    .showcase {
      max-width: 72rem;
    }
    section {
      margin: 2rem 0;
    }
  `,
})
export class ShowcasePage {
  private readonly notifier = inject(Notifier);

  protected readonly statuses = DOCUMENT_STATUSES;
  protected readonly allCan: MepLifecycleCan = {
    edit: true,
    submit: true,
    approve: true,
    approveByException: true,
    returnToDraft: true,
    delete: true,
    reverse: true,
  };
  protected readonly history = HISTORY;
  /** Người lập đang xem chứng từ của mình: lõi trả lời là không duyệt được, và vì sao. */
  protected readonly approval: DocumentApproval = {
    status: 'PENDING_APPROVAL',
    createdBy: HISTORY[0]?.actorId ?? '',
    submittedBy: HISTORY[0]?.actorId ?? null,
    submittedAt: HISTORY[0]?.occurredAt ?? null,
    currentLevel: 1,
    totalLevels: 2,
    levelRoleName: 'Trưởng phòng kinh doanh',
    canApprove: false,
    canReturn: false,
    blockedReason: 'SELF',
    exceptionAllowed: false,
    mfaRequired: false,
  };

  protected readonly orders = FAKE_ORDERS;
  protected readonly columns: MepColumn<FakeOrder>[] = [
    { field: 'code', header: 'Số', sortable: true },
    { field: 'customer', header: 'Khách hàng' },
    { field: 'orderDate', header: 'Ngày', type: 'date', sortable: true },
    { field: 'quantity', header: 'Số lượng', type: 'quantity' },
    { field: 'amount', header: 'Thành tiền', type: 'money' },
    { field: 'status', header: 'Trạng thái', type: 'status' },
  ];
  protected readonly page = signal(0);
  protected readonly size = signal(20);
  protected readonly sort = signal<string | null>('code,asc');
  protected readonly pageRows = computed(() => {
    const [field, direction] = (this.sort() ?? 'code,asc').split(',');
    const sign = direction === 'desc' ? -1 : 1;
    const key: 'code' | 'orderDate' = field === 'orderDate' ? 'orderDate' : 'code';
    const sorted = [...this.orders].sort((a, b) => sign * a[key].localeCompare(b[key]));
    const start = this.page() * this.size();
    return sorted.slice(start, start + this.size());
  });

  protected readonly customer = new FormControl<string | null>(null);
  protected readonly name = new FormControl('', { nonNullable: true, validators: [Validators.required] });
  protected readonly searchCustomers = (term: string): Observable<LookupOption[]> =>
    of(CUSTOMERS.filter((item) => item.label.toLowerCase().includes(term.trim().toLowerCase()))).pipe(delay(150));
  protected readonly resolveCustomer = (id: string): Observable<LookupOption | null> =>
    of(CUSTOMERS.find((item) => item.id === id) ?? null);

  protected readonly form = new FormGroup({
    name: new FormControl<string | null>(null, Validators.required),
    limit: new FormControl<string | null>('1250000'),
    day: new FormControl<string | null>('2026-12-28'),
    kind: new FormControl<string | null>(null),
  });
  protected readonly kinds: readonly MepOption[] = [
    { value: 'A', label: 'Loại A' },
    { value: 'B', label: 'Loại B' },
  ];
  protected readonly createLine = (): FormGroup =>
    new FormGroup({
      customerId: new FormControl<string | null>(null, Validators.required),
      quantity: new FormControl<string | null>(null, Validators.required),
      note: new FormControl<string | null>(null),
    });
  protected readonly lines = new FormArray<FormGroup>([this.createLine(), this.createLine()]);
  protected readonly lineColumns: readonly MepLineColumn[] = [
    {
      kind: 'lookup',
      field: 'customerId',
      header: 'Khách hàng',
      required: true,
      refKind: 'CUSTOMER',
      search: (term) => this.searchCustomers(term),
      resolve: (id) => this.resolveCustomer(id),
    },
    { kind: 'decimal', field: 'quantity', header: 'Số lượng', decimal: 'quantity', width: '9rem', required: true },
    { kind: 'text', field: 'note', header: 'Ghi chú', maxLength: 200 },
  ];
  protected readonly tabs = [
    { key: 'one', label: 'Thẻ một' },
    { key: 'two', label: 'Thẻ hai' },
  ];
  protected readonly tab = signal('one');

  protected readonly sent = signal(0);
  protected readonly lastKey = signal<string | null>(null);
  protected readonly command = new IdempotentCommand<string>((key) => {
    this.lastKey.set(key);
    return of('ok').pipe(delay(1500));
  });

  protected onPage(change: MepPageChange): void {
    this.page.set(change.page);
    this.size.set(change.size);
  }

  protected send(): void {
    if (this.command.pending()) {
      return;
    }
    this.command.execute().subscribe(() => this.sent.update((count) => count + 1));
  }

  protected showError(): void {
    this.notifier.error({
      title: 'Lỗi mẫu',
      detail: 'Đây là thông báo lỗi giả để xem giao diện.',
      traceId: '4bf92f3577b34da6a3ce929d0e0e4736',
    });
  }

  protected showQuestion(): void {
    this.notifier
      .ask({
        title: 'Từ chối đề nghị mẫu?',
        acceptLabel: 'Từ chối',
        danger: true,
        comment: { label: 'Lý do', required: true, minLength: 10 },
      })
      .subscribe((answer) =>
        this.notifier.info({ title: answer === null ? 'Đã quay lại' : 'Đã từ chối', detail: answer?.comment ?? '' }),
      );
  }

  protected showInfo(): void {
    this.notifier.info({ title: 'Thông tin mẫu', detail: 'Thao tác đã hoàn tất.' });
  }
}
