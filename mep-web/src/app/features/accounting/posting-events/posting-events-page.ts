import { ChangeDetectionStrategy, Component, computed, DestroyRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { ApiClient, OperationData } from '@api/api-client';
import type { PostingEventSummaryView, PostingEventView } from '@api/generated';
import { IdempotentCommand, withIdempotencyKey } from '@core/http';
import { SessionStore } from '@core/session';
import { workTypeLabel } from '@shared/document';
import { Notifier } from '@shared/notify/notifier';
import { MepColumn, MepDataTable, MepFilterBar, MepPageHeader, MepSelect } from '@ui';
import { catchError, concatMap, from, map, of, toArray } from 'rxjs';
import { changeFilter, FilterChange } from '../common/filters';
import { EVENT_NAME, eventName } from '../common/names';
import { EVENT_STATUS, EventFilter, EventState, isEventState, PostingEventListStore } from './posting-event.store';

type EventRow = PostingEventSummaryView & { document: string; eventText: string };

const STATES: readonly { value: EventState; label: string }[] = [
  { value: 'POSTED', label: EVENT_STATUS.POSTED.label },
  { value: 'IGNORED', label: EVENT_STATUS.IGNORED.label },
  { value: 'ALL', label: 'Mọi tình trạng' },
];

/** Các chứng từ mà kế toán chưa ghi sổ được, vì sao, và chạy lại khi đã sửa xong. */
@Component({
  selector: 'mep-posting-events-page',
  imports: [FormsModule, MepDataTable, MepFilterBar, MepPageHeader, MepSelect],
  providers: [PostingEventListStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @let filter = store.filter();
    <mep-page-header title="Hạch toán lỗi">
      <ng-container actions>
        @if (canRetry() && failing().length > 0) {
          <button type="button" class="mep-button" [disabled]="running()" (click)="retryAll()">
            {{ running() ? 'Đang chạy lại…' : 'Chạy lại ' + failing().length + ' dòng đang hiện' }}
          </button>
        }
      </ng-container>
      <p>
        Các chứng từ đã duyệt xong nhưng chưa vào được sổ cái. Mở từng dòng để biết sửa ở đâu; sửa xong thì chạy lại.
        Còn dòng lỗi thì chưa khóa được kỳ.
      </p>
    </mep-page-header>
    <mep-filter-bar
      placeholder="Tìm số chứng từ"
      [search]="filter.q ?? null"
      [active]="filtered()"
      (searchChange)="set({ q: $event })"
      (cleared)="store.setFilter({})"
    >
      <mep-select
        ariaLabel="Tình trạng"
        emptyLabel="Chưa vào sổ"
        [options]="states"
        [ngModel]="filter.state ?? null"
        (ngModelChange)="set({ state: isState($event) ? $event : null })"
      />
      <mep-select
        ariaLabel="Loại sự kiện"
        emptyLabel="Mọi loại sự kiện"
        [options]="codes"
        [ngModel]="filter.eventCode ?? null"
        (ngModelChange)="set({ eventCode: $event })"
      />
    </mep-filter-bar>
    <mep-data-table
      label="Sự kiện hạch toán"
      emptyText="Mọi chứng từ đã vào sổ."
      [columns]="columns"
      [rows]="rows()"
      [totalItems]="store.totalItems()"
      [page]="store.page()"
      [size]="store.size()"
      [sort]="store.sort()"
      [loading]="store.loading()"
      [rowLink]="linkOf"
      [filtered]="filtered()"
      [error]="store.error()?.detail ?? null"
      (pageChange)="store.setPage($event.page, $event.size)"
      (sortChange)="store.setSort($event)"
      (retry)="store.reload()"
      (clearFilter)="store.setFilter({})"
    />
  `,
})
export class PostingEventsPage {
  protected readonly store = inject(PostingEventListStore);
  private readonly api = inject(ApiClient);
  private readonly session = inject(SessionStore);
  private readonly notifier = inject(Notifier);
  private readonly destroyRef = inject(DestroyRef);

  protected readonly states = STATES;
  protected readonly isState = isEventState;
  protected readonly codes = Object.entries(EVENT_NAME)
    .map(([value, label]) => ({ value, label }))
    .sort((a, b) => a.label.localeCompare(b.label, 'vi'));
  protected readonly columns: readonly MepColumn<EventRow>[] = [
    { field: 'document', header: 'Chứng từ' },
    { field: 'docDate', header: 'Ngày', type: 'date', sortable: true },
    { field: 'eventText', header: 'Nội dung' },
    { field: 'errorDetail', header: 'Lý do' },
    { field: 'createdAt', header: 'Nhận lúc', type: 'date', dateMode: 'datetime', sortable: true },
    { field: 'status', header: 'Tình trạng', type: 'tag', tags: EVENT_STATUS },
  ];
  protected readonly linkOf = ({ id }: EventRow): string => `/accounting/posting-events/${id}`;

  protected readonly rows = computed<readonly EventRow[]>(() =>
    this.store.items().map((event) => ({
      ...event,
      document: documentText(event),
      eventText: eventName(event.eventCode),
    })),
  );
  protected readonly failing = computed(() => this.store.items().filter(({ status }) => status === 'ERROR'));
  protected readonly filtered = computed(() => Object.keys(this.store.filter()).length > 0);
  protected readonly canRetry = computed(() => this.session.can('accounting.posting-event:post'));
  protected readonly running = signal(false);

  constructor() {
    this.store.load();
  }

  protected set(change: FilterChange<EventFilter>): void {
    changeFilter(this.store, change);
  }

  /** Lần lượt từng dòng: dòng sau có thể cần bút toán của dòng trước, và lỗi ở một dòng không cản các dòng khác. */
  protected retryAll(): void {
    this.running.set(true);
    from([...this.failing()].reverse())
      .pipe(
        concatMap((event) =>
          new IdempotentCommand((key) => this.retry(event, key)).execute().pipe(
            map(({ status }) => status === 'POSTED'),
            catchError(() => of(false)),
          ),
        ),
        toArray(),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe((results) => {
        this.running.set(false);
        const posted = results.filter(Boolean).length;
        const left = results.length - posted;
        this.notifier.info({
          title: posted === 0 ? 'Chưa dòng nào vào sổ được' : `${String(posted)} dòng đã vào sổ`,
          ...(left === 0 ? {} : { detail: `Còn ${String(left)} dòng lỗi, xem lý do mới ở danh sách.` }),
        });
        this.store.reload();
      });
  }

  private retry({ id, version }: PostingEventSummaryView, key: string) {
    return this.api.post<OperationData, { 200: PostingEventView }>(
      { url: '/api/posting-events/{id}/retry', path: { id } },
      { context: withIdempotencyKey(key), ifMatch: `"${String(version)}"` },
    );
  }
}

/** "Hóa đơn bán HDB-2026-000012"; sự kiện chưa đọc được chứng từ thì nói vậy. */
export const documentText = ({
  documentType,
  docNo,
}: Pick<PostingEventSummaryView, 'documentType' | 'docNo'>): string =>
  documentType === null ? 'Không đọc được chứng từ' : `${workTypeLabel(documentType)} ${docNo ?? ''}`.trim();
