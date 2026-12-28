import { ChangeDetectionStrategy, Component, computed, inject, input, OnInit, signal } from '@angular/core';
import type { MyDocument, MyDocumentState, PageResultMyDocument } from '@api/generated';
import { Feed, WorkFeed } from './work-feed';
import { draftRow, pendingRow, returnedRow, WorkList, WorkRow } from './work-list';

const FIRST = 5;
const MORE = 20;
const MAX = 200;

const VIEWS: Readonly<
  Record<MyDocumentState, { title: string; when: string; empty: string; row: (item: MyDocument) => WorkRow }>
> = {
  RETURNED: {
    title: 'Bị trả về, cần sửa',
    when: 'Người trả về',
    empty: 'Không có chứng từ nào của bạn bị trả về.',
    row: returnedRow,
  },
  DRAFT: {
    title: 'Bản nháp đang làm dở',
    when: 'Sửa lần cuối',
    empty: 'Bạn không có bản nháp nào.',
    row: draftRow,
  },
  PENDING: {
    title: 'Đang chờ người khác duyệt',
    when: 'Gửi duyệt lúc',
    empty: 'Bạn không có chứng từ nào đang chờ duyệt.',
    row: pendingRow,
  },
};

/** Một mục "chứng từ của tôi" trên trang chủ: năm dòng đầu, bấm để xem thêm. */
@Component({
  selector: 'mep-my-documents',
  imports: [WorkList],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section [attr.data-testid]="'mine-' + state()">
      <h2>
        {{ view().title }}
        @if (total() > 0) {
          ({{ total() }})
        }
      </h2>
      @if (feed.error(); as text) {
        <p role="alert">
          Không tải được. {{ text }}
          <button type="button" class="mep-link-button" (click)="feed.reload()">Thử lại</button>
        </p>
      }
      @if (rows(); as rows) {
        @if (rows.length === 0) {
          <p class="mep-muted">{{ view().empty }}</p>
        } @else {
          <mep-work-list [label]="view().title" [when]="view().when" [rows]="rows" />
          @if (total() > rows.length && rows.length < max) {
            <button type="button" class="mep-link-button" (click)="showMore()">Xem thêm</button>
          }
        }
      } @else if (feed.error() === null) {
        <p role="status">Đang tải…</p>
      }
    </section>
  `,
})
export class MyDocuments implements OnInit {
  readonly state = input.required<MyDocumentState>();

  private readonly work = inject(WorkFeed);
  private readonly size = signal(FIRST);
  protected feed!: Feed<PageResultMyDocument>;

  protected readonly max = MAX;
  protected readonly view = computed(() => VIEWS[this.state()]);
  protected readonly total = computed(() => this.feed.data()?.totalItems ?? 0);
  protected readonly rows = computed(() => this.feed.data()?.items.map(this.view().row) ?? null);

  ngOnInit(): void {
    this.feed = this.work.mine(this.state(), this.size);
  }

  protected showMore(): void {
    this.size.update((size) => Math.min(MAX, size + MORE));
    this.feed.reload();
  }
}
