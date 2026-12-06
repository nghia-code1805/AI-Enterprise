import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { FormControl, ReactiveFormsModule, Validators } from '@angular/forms';
import { IdempotentCommand } from '@core/http';
import { DOCUMENT_STATUSES, type ApprovalHistoryEntry, type DocumentStatus } from '@shared/document';
import { Notifier } from '@shared/notify/notifier';
import {
  MepApprovalHistory,
  MepDataTable,
  MepDate,
  MepDocumentStatus,
  MepFieldError,
  MepLifecycleActions,
  MepLookup,
  MepMoney,
  MepQuantity,
  type LookupOption,
  type MepColumn,
  type MepLifecycleCan,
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

const HISTORY: readonly ApprovalHistoryEntry[] = [
  {
    id: '0193a000-0000-7000-8000-0000000000e1',
    step: 1,
    actorId: '0193a000-0000-7000-8000-0000000000a1',
    actorName: 'Nhân viên bán hàng A',
    decidedAt: '2026-11-30T02:15:00Z',
    decision: 'SUBMITTED',
    comment: null,
  },
  {
    id: '0193a000-0000-7000-8000-0000000000e2',
    step: 1,
    actorId: '0193a000-0000-7000-8000-0000000000a2',
    actorName: 'Trưởng bộ phận bán hàng',
    decidedAt: '2026-11-30T03:40:00Z',
    decision: 'RETURNED',
    comment: 'Thiếu điều khoản thanh toán.',
  },
  {
    id: '0193a000-0000-7000-8000-0000000000e3',
    step: 1,
    actorId: '0193a000-0000-7000-8000-0000000000a2',
    actorName: 'Trưởng bộ phận bán hàng',
    decidedAt: '2026-12-01T01:05:00Z',
    decision: 'APPROVED',
    comment: 'Đã bổ sung, đồng ý.',
  },
];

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
    MepDataTable,
    MepDate,
    MepDocumentStatus,
    MepFieldError,
    MepLifecycleActions,
    MepLookup,
    MepMoney,
    MepQuantity,
  ],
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
        <p>
          Người lập đang xem chứng từ chờ duyệt (không tự duyệt):
          <mep-lifecycle-actions status="PENDING_APPROVAL" [can]="allCan" [isCreator]="true" />
        </p>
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

      <section data-testid="showcase-notify">
        <h2>Thông báo</h2>
        <button type="button" class="mep-button" (click)="showError()">Hiện lỗi mẫu</button>
        <button type="button" class="mep-button" (click)="showInfo()">Hiện thông tin mẫu</button>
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
    returnToDraft: true,
    delete: true,
    reverse: true,
  };
  protected readonly history = HISTORY;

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

  protected showInfo(): void {
    this.notifier.info({ title: 'Thông tin mẫu', detail: 'Thao tác đã hoàn tất.' });
  }
}
