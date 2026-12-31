import { ChangeDetectionStrategy, Component, computed, inject, numberAttribute, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { OpeningBalanceCheckView, OpeningBalanceView } from '@api/generated';
import { DocumentDesk, DocumentPage } from '@core/approvals';
import { UnsavedChanges } from '@core/forms';
import { subtract } from '@shared/decimal/decimal';
import { MepDate, MepDocumentFrame, MepLifecycleCan, MepMoney, MepRef, MepTabs, MepTag } from '@ui';
import { OpeningLines } from './opening-lines';
import { OPENING_CREATE, OPENING_PATH } from './opening-page';
import { OpeningStore, SECTIONS } from './opening.store';

const AREA: Readonly<Record<string, string>> = {
  BALANCE: 'Tổng dư Nợ và tổng dư Có',
  OPEN_ITEM: 'Công nợ theo hóa đơn',
  ASSET_COST: 'Nguyên giá tài sản',
  ASSET_ACCUMULATED: 'Hao mòn tài sản',
  DEFERRED_EXPENSE: 'Chi phí chờ phân bổ',
  WORK_IN_PROGRESS: 'Sản xuất dở dang',
};

/** Chứng từ số dư đầu kỳ: năm phần, tệp nhập của từng phần, và đối chiếu tổng với chi tiết. */
@Component({
  selector: 'mep-opening-balance-page',
  imports: [MepDate, MepDocumentFrame, MepMoney, MepRef, MepTabs, MepTag, OpeningLines, RouterLink],
  providers: [OpeningStore, DocumentDesk, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-document-frame
      noun="Số dư đầu kỳ"
      listLink="/accounting"
      listLabel="Kế toán"
      [store]="store"
      [desk]="desk"
      [can]="can()"
    >
      @if (store.doc(); as opening) {
        @if (store.error(); as error) {
          <div class="mep-note" role="alert" data-testid="opening-problems">
            {{ error.detail }}
            <ul>
              @for (problem of problems(); track $index) {
                <li>{{ problem }}</li>
              }
            </ul>
          </div>
        } @else if (opening.status === 'DRAFT') {
          <p class="mep-note" data-testid="opening-next">{{ nextStep() }}</p>
        }
        <dl class="mep-facts">
          <div>
            <dt>Ngày chuyển đổi</dt>
            <dd><mep-date [value]="opening.docDate" /></dd>
          </div>
          <div>
            <dt>Đơn vị</dt>
            <dd><mep-ref kind="ORG_UNIT" [id]="opening.orgUnitId" /></dd>
          </div>
          <div>
            <dt>Diễn giải</dt>
            <dd>{{ opening.description }}</dd>
          </div>
        </dl>
        <h2>Đối chiếu</h2>
        @if (opening.checks.length === 0) {
          <p>Chưa có số liệu để đối chiếu.</p>
        } @else {
          <div class="mep-opening-checks">
            <table aria-label="Đối chiếu số dư với chi tiết">
              <thead>
                <tr>
                  <th scope="col">Phần</th>
                  <th scope="col">Tài khoản</th>
                  <th scope="col" class="mep-number">Số dư</th>
                  <th scope="col" class="mep-number">Tổng chi tiết</th>
                  <th scope="col" class="mep-number">Lệch</th>
                  <th scope="col">Kết quả</th>
                </tr>
              </thead>
              <tbody>
                @for (check of opening.checks; track $index) {
                  <tr>
                    <td>{{ areaOf(check) }}</td>
                    <td>{{ check.accountCode ?? '—' }}</td>
                    <td class="mep-number"><mep-money [value]="check.ledger" /></td>
                    <td class="mep-number"><mep-money [value]="check.detail" /></td>
                    <td class="mep-number"><mep-money [value]="gapOf(check)" /></td>
                    <td>
                      <mep-tag [label]="check.matches ? 'Khớp' : 'Lệch'" [tone]="check.matches ? 'good' : 'bad'" />
                    </td>
                  </tr>
                }
              </tbody>
            </table>
          </div>
        }
        <h2>Năm phần số dư</h2>
        <mep-tabs label="Phần số dư" [tabs]="tabs()" [active]="active().key" (activeChange)="open($event)" />
        <section role="tabpanel" [id]="'panel-' + active().key" [attr.aria-labelledby]="'tab-' + active().key">
          <p class="mep-form-hint">{{ active().hint }}</p>
          @if (canImport()) {
            <p>
              <a class="mep-button mep-button-secondary" [routerLink]="'/imports/new/' + active().importKind">{{
                counts()[active().key] === 0 ? 'Nhập từ tệp' : 'Nhập lại từ tệp'
              }}</a>
              @if (counts()[active().key] !== 0) {
                <span class="mep-form-hint"> Tệp mới thay toàn bộ các dòng đang có của phần này.</span>
              }
            </p>
          }
          @for (section of shown(); track section.key) {
            <mep-opening-lines [documentId]="opening.id" [section]="section" />
          }
        </section>
      }
    </mep-document-frame>
  `,
  styles: `
    .mep-opening-checks {
      overflow-x: auto;
    }
    table {
      width: 100%;
      border-collapse: collapse;
    }
    th,
    td {
      padding: 0.375rem 0.75rem;
      border-bottom: 1px solid var(--p-content-border-color, #e2e8f0);
      text-align: left;
      vertical-align: top;
    }
    .mep-number {
      text-align: right;
      white-space: nowrap;
    }
  `,
})
export class OpeningBalancePage extends DocumentPage<OpeningBalanceView, never> {
  protected readonly store = inject(OpeningStore);
  /** Không có form sửa: dòng vào bằng tệp. */
  protected readonly form = signal(undefined);

  private readonly tab = signal<string>('ACCOUNT');
  protected readonly active = computed(() => SECTIONS.find(({ key }) => key === this.tab()) ?? SECTIONS[0]!);
  protected readonly shown = computed(() => [this.active()]);
  protected readonly counts = computed<Readonly<Record<string, number>>>(() => {
    const counts = this.store.doc()?.lineCounts ?? {};
    return Object.fromEntries(SECTIONS.map(({ key }) => [key, counts[key] ?? 0]));
  });
  protected readonly tabs = computed(() =>
    SECTIONS.map(({ key, label }) => ({ key, label: `${label} (${String(this.counts()[key] ?? 0)})` })),
  );
  protected readonly nextStep = computed(() => {
    if (this.counts()['ACCOUNT'] === 0) {
      return 'Bắt đầu bằng tệp số dư tài khoản, rồi tới các phần chi tiết.';
    }
    return this.store.doc()?.reconciled === true
      ? 'Mọi phần đã khớp với số dư tài khoản. Xem lại rồi gửi duyệt.'
      : 'Còn chỗ lệch giữa số dư tài khoản và chi tiết: xem bảng đối chiếu, sửa tệp rồi nhập lại phần đó. Khớp hết mới gửi duyệt được.';
  });
  /** Lỗi của lõi nêu dòng theo thứ tự từ 0 của từng danh sách; ở đây nói theo tên phần và số dòng người dùng thấy. */
  protected readonly problems = computed(() =>
    (this.store.error()?.errors ?? []).map(({ field, message }) => {
      const line = /^(\w+)\[(\d+)\]/.exec(field);
      const section = SECTIONS.find((candidate) => candidate.field === line?.[1]);
      return section === undefined || line?.[2] === undefined
        ? message
        : `${section.label}, dòng ${String(numberAttribute(line[2]) + 1)}: ${message}`;
    }),
  );

  private readonly canWrite = computed(() => this.session.can(OPENING_CREATE));
  protected readonly can = computed<MepLifecycleCan>(() => ({
    ...this.approvalCan(),
    edit: false,
    submit: this.canWrite() && this.store.doc()?.reconciled === true,
    delete: this.canWrite(),
  }));
  protected readonly canImport = computed(
    () => this.store.doc()?.status === 'DRAFT' && this.canWrite() && this.session.can('platform.import-batch:create'),
  );

  constructor() {
    super();
    this.openDesk({
      type: 'OPENING_BALANCE',
      noun: 'số dư đầu kỳ',
      list: OPENING_PATH,
      history: (id) => this.store.history(id),
      approveQuestion: () => ({
        message:
          'Duyệt xong thì ghi sổ và tạo các thẻ tài sản, chi phí ngay. Số dư đầu kỳ không có phiếu đảo: phát hiện sai về sau thì sửa bằng phiếu kế toán.',
      }),
    });
  }

  protected open(key: string): void {
    this.tab.set(key);
  }

  protected areaOf({ area }: OpeningBalanceCheckView): string {
    return AREA[area] ?? area;
  }

  protected gapOf({ ledger, detail }: OpeningBalanceCheckView): string {
    return subtract(ledger, detail);
  }
}
