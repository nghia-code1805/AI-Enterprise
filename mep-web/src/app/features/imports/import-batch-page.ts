import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import type { ImportIssueView } from '@api/generated';
import { ErrorPresenter } from '@core/errors';
import { SessionStore } from '@core/session';
import { formatQuantity } from '@shared/format';
import { askThen } from '@shared/notify/ask-then';
import { Notifier } from '@shared/notify/notifier';
import {
  MepColumn,
  MepDataTable,
  MepDate,
  MepDownloadButton,
  MepPageHeader,
  MepProblemNote,
  MepRef,
  MepTag,
} from '@ui';
import { importKindInfo } from './import-kinds';
import { BATCH_STATUS, ImportBatchStore, ImportIssueStore, ImportKinds, IssueOwner } from './import.store';

const HAS_ERRORS = 'MEP-PLT-IMPORT-HAS-ERRORS';
/** `rows[14].don_vi`; lỗi của cả dòng thì không có tên cột. */
const ROW_FIELD = /^rows\[(\d+)\](?:\.(.+))?$/;

const rows = (count: number): string => formatQuantity(String(count));

/** Một lần nhập: xem dòng lỗi, ghi chính thức hoặc hủy. Tệp còn dòng lỗi thì không ghi dòng nào. */
@Component({
  selector: 'mep-import-batch-page',
  imports: [RouterLink, MepDataTable, MepDate, MepDownloadButton, MepPageHeader, MepProblemNote, MepRef, MepTag],
  providers: [ImportBatchStore, ImportIssueStore, ImportKinds, IssueOwner],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header [title]="title()" backLink="/imports" backLabel="Nhập từ tệp">
      @if (store.doc(); as batch) {
        <mep-tag status [label]="statuses[batch.status].label" [tone]="statuses[batch.status].tone" />
      }
      <ng-container actions>
        @if (can().commit) {
          <button type="button" class="mep-button" [disabled]="!store.idle()" (click)="commit()">
            {{ store.transitioning() ? 'Đang xử lý…' : 'Ghi ' + total() + ' dòng' }}
          </button>
        }
        @if (can().replace) {
          <button type="button" class="mep-button" [disabled]="!store.idle()" (click)="replace()">Nạp tệp khác</button>
        } @else if (can().cancel) {
          <button
            type="button"
            class="mep-button mep-button-secondary"
            [disabled]="!store.idle()"
            (click)="cancelBatch()"
          >
            Hủy lần nhập
          </button>
        }
      </ng-container>
      @if (staleRows(); as reasons) {
        <div class="mep-note" role="alert">
          Dữ liệu trong hệ thống đã đổi từ lúc nạp tệp, nên chưa ghi dòng nào. Hãy hủy lần nhập này, sửa tệp rồi nạp
          lại.
          <ul>
            @for (reason of reasons; track $index) {
              <li>{{ reason }}</li>
            }
          </ul>
        </div>
      } @else {
        <mep-problem-note [error]="store.error()" />
      }
      @if (store.doc(); as batch) {
        @switch (batch.status) {
          @case ('STAGED') {
            @if (batch.errorRows > 0) {
              <p class="mep-note">
                Tệp có {{ failed() }} dòng lỗi nên chưa ghi dòng nào. Hãy sửa trong tệp rồi nạp lại.
              </p>
            } @else if (staleRows() === null) {
              <p class="mep-note">
                Mọi dòng đều hợp lệ, chưa ghi vào hệ thống.
                @if (!mine()) {
                  Chỉ người tải tệp mới ghi được.
                }
                {{ info().note }}
              </p>
            }
          }
          @case ('COMMITTED') {
            <p class="mep-note mep-note-good">
              Đã ghi {{ total() }} dòng. {{ info().note }}
              @if (info().result; as result) {
                <a [routerLink]="result.path" [queryParams]="result.query">{{ result.label }}</a>
              }
            </p>
          }
          @case ('CANCELLED') {
            <p class="mep-note">
              Lần nhập này đã hủy, không dòng nào được ghi.
              @if (may('create')) {
                <a [routerLink]="['/imports/new', batch.kind]">Nạp tệp khác</a>
              }
            </p>
          }
        }
      }
    </mep-page-header>
    @if (store.doc(); as batch) {
      <dl class="mep-facts">
        <div>
          <dt>Tệp</dt>
          <dd>{{ batch.fileName }}</dd>
        </div>
        <div>
          <dt>Người tải</dt>
          <dd><mep-ref kind="USER" [id]="batch.createdBy" /></dd>
        </div>
        <div>
          <dt>Tải lúc</dt>
          <dd><mep-date [value]="batch.createdAt" mode="datetime" /></dd>
        </div>
        <div>
          <dt>Số dòng</dt>
          <dd>{{ total() }}</dd>
        </div>
        @if (batch.committedAt !== null) {
          <div>
            <dt>Ghi lúc</dt>
            <dd><mep-date [value]="batch.committedAt" mode="datetime" /></dd>
          </div>
        }
      </dl>
      @if (hasIssues()) {
        <h2>Các dòng lỗi</h2>
        @if (issuesOpen()) {
          <p>
            <mep-download-button label="Tải tệp lỗi" [load]="errorFile" (failed)="presenter.present($event)" />
          </p>
          <mep-data-table
            label="Các dòng lỗi"
            emptyText="Không có dòng lỗi nào."
            [columns]="issueColumns"
            [rows]="issues.items()"
            [totalItems]="issues.totalItems()"
            [page]="issues.page()"
            [size]="issues.size()"
            [loading]="issues.loading()"
            [error]="issues.error()?.detail ?? null"
            (pageChange)="issues.setPage($event.page, $event.size)"
            (retry)="issues.reload()"
          />
        } @else {
          <p>
            Nội dung các dòng này cần xác thực hai lớp mới xem được.
            <button type="button" class="mep-link-button" (click)="openIssues()">Xem các dòng lỗi</button>
          </p>
        }
      }
    } @else if (store.error() !== null) {
      <p>
        Không mở được lần nhập này.
        <button type="button" class="mep-link-button" (click)="store.reload()">Thử lại</button>
      </p>
    } @else {
      <p role="status">Đang tải…</p>
    }
  `,
  styles: `
    .mep-note-good {
      border-left-color: var(--p-green-500, #22c55e);
      background: var(--p-green-50, #f0fdf4);
    }
  `,
})
export class ImportBatchPage {
  /** Từ đường dẫn `:id`. */
  readonly id = input.required<string>();

  protected readonly store = inject(ImportBatchStore);
  protected readonly issues = inject(ImportIssueStore);
  protected readonly presenter = inject(ErrorPresenter);
  private readonly kinds = inject(ImportKinds);
  private readonly issueOwner = inject(IssueOwner);
  private readonly session = inject(SessionStore);
  private readonly notifier = inject(Notifier);
  private readonly router = inject(Router);

  protected readonly statuses = BATCH_STATUS;
  protected readonly issuesOpen = signal(false);
  protected readonly issueColumns: readonly MepColumn<ImportIssueView>[] = [
    { field: 'rowNo', header: 'Dòng trong tệp' },
    { field: 'column', header: 'Cột', emptyText: 'Cả dòng' },
    { field: 'value', header: 'Giá trị trong tệp' },
    { field: 'message', header: 'Lỗi' },
  ];

  protected readonly title = computed(() => {
    const batch = this.store.doc();
    return batch === null ? 'Nhập từ tệp' : `Nhập từ tệp: ${this.kinds.label(batch.kind)}`;
  });
  protected readonly info = computed(() => importKindInfo(this.store.doc()?.kind ?? ''));
  protected readonly total = computed(() => rows(this.store.doc()?.totalRows ?? 0));
  protected readonly failed = computed(() => rows(this.store.doc()?.errorRows ?? 0));
  protected readonly hasIssues = computed(() => {
    const batch = this.store.doc();
    return batch?.status === 'STAGED' && batch.errorRows > 0;
  });
  protected readonly mine = computed(() => {
    const me = this.session.me()?.userId ?? null;
    return me !== null && this.store.doc()?.createdBy === me;
  });
  protected readonly can = computed(() => {
    const staged = this.store.doc()?.status === 'STAGED';
    const cancel = staged && this.may('cancel');
    return {
      commit: staged && !this.hasIssues() && this.mine() && this.may('post'),
      cancel,
      replace: cancel && this.hasIssues() && this.mine() && this.may('create'),
    };
  });
  /** Lúc ghi lõi kiểm lại cả tệp: dòng đúng lúc nạp có thể đã sai vì dữ liệu khác vừa đổi. */
  protected readonly staleRows = computed(() => {
    const error = this.store.error();
    if (error?.code !== HAS_ERRORS || error.errors.length === 0) {
      return null;
    }
    return error.errors.map(({ field, message }) => {
      const [, row, column] = ROW_FIELD.exec(field) ?? [];
      return row === undefined ? message : `Dòng ${row}${column === undefined ? '' : `, cột ${column}`}: ${message}`;
    });
  });

  protected readonly errorFile = () => this.kinds.errorFile(this.id());

  constructor() {
    effect(() => {
      const id = this.id();
      untracked(() => {
        this.issueOwner.batchId.set(id);
        this.issuesOpen.set(false);
        this.store.load(id);
      });
    });
    effect(() => {
      if (this.hasIssues()) {
        untracked(() => void this.openIssues());
      }
    });
  }

  protected async openIssues(): Promise<void> {
    const batch = this.store.doc();
    if (batch !== null && (await this.kinds.ensureAccess(batch.kind))) {
      this.issuesOpen.set(true);
      this.issues.load();
    }
  }

  protected async commit(): Promise<void> {
    const batch = this.store.doc();
    if (batch === null || !(await this.kinds.ensureAccess(batch.kind))) {
      return;
    }
    const note = this.info().note;
    askThen(
      this.notifier,
      {
        title: `Ghi ${this.total()} dòng vào hệ thống?`,
        ...(note === undefined ? {} : { message: note }),
        acceptLabel: 'Ghi',
      },
      this.store.doc,
      this.store.idle,
      () => {
        this.store.transition('commit', {}, () => {
          this.notifier.info({ title: `Đã ghi ${this.total()} dòng` });
        });
      },
    );
  }

  protected cancelBatch(): void {
    askThen(
      this.notifier,
      {
        title: 'Hủy lần nhập này?',
        message: 'Chưa dòng nào được ghi. Muốn nhập thì phải nạp lại tệp.',
        acceptLabel: 'Hủy lần nhập',
        danger: true,
      },
      this.store.doc,
      this.store.idle,
      () => {
        this.store.transition('cancel', {}, () => {
          this.notifier.info({ title: 'Đã hủy lần nhập' });
        });
      },
    );
  }

  /** Tệp hỏng không còn dùng làm gì, nên hủy luôn mà không hỏi. */
  protected replace(): void {
    const kind = this.store.doc()?.kind;
    if (kind !== undefined) {
      this.store.transition('cancel', {}, () => {
        void this.router.navigate(['/imports/new', kind]);
      });
    }
  }

  protected may(action: string): boolean {
    return this.session.can(`platform.import-batch:${action}`);
  }
}
