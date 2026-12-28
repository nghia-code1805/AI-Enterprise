import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { RouterLink } from '@angular/router';
import { InboxCount } from '@core/approvals';
import { SessionStore } from '@core/session';
import { MyDocuments } from './my-documents';
import { PeopleWaiting } from './people-waiting';
import { WorkFeed } from './work-feed';
import { inboxRow, WorkList } from './work-list';

const FIRST = 5;

/** Trang chủ: việc của người đang đăng nhập. Mục "Chờ bạn duyệt" chỉ có khi họ giữ một quyền duyệt. */
@Component({
  selector: 'mep-home-page',
  imports: [RouterLink, MyDocuments, PeopleWaiting, WorkList],
  providers: [WorkFeed],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h1>Việc của bạn</h1>
    @if (assignsRoles) {
      <mep-people-waiting />
    }
    @if (inbox; as inbox) {
      <section data-testid="home-inbox">
        <h2>
          Chờ bạn duyệt
          @if (count.text(); as text) {
            ({{ text }})
          }
        </h2>
        @if (inbox.error(); as text) {
          <p role="alert">
            Không tải được. {{ text }}
            <button type="button" class="mep-link-button" (click)="inbox.reload()">Thử lại</button>
          </p>
        }
        @if (rows(); as rows) {
          @if (rows.length === 0) {
            <p class="mep-muted">Không có việc nào chờ bạn duyệt.</p>
          } @else {
            <mep-work-list label="Chờ bạn duyệt" when="Người gửi" [rows]="rows" />
            @if (inbox.data(); as data) {
              @if (data.more || data.total > rows.length) {
                <a class="mep-home-all" routerLink="/approvals">Xem tất cả việc chờ duyệt</a>
              }
            }
          }
        } @else if (inbox.error() === null) {
          <p role="status">Đang tải…</p>
        }
      </section>
    }
    <mep-my-documents state="RETURNED" />
    <mep-my-documents state="DRAFT" />
    <mep-my-documents state="PENDING" />
  `,
  styles: `
    .mep-home-all {
      display: inline-block;
      margin-top: 0.5rem;
    }
  `,
})
export class HomePage {
  protected readonly count = inject(InboxCount);
  private readonly session = inject(SessionStore);
  protected readonly assignsRoles = ['user:read', 'user-role:read', 'user-role:create'].every((code) =>
    this.session.can(`platform.${code}`),
  );
  /** Khung chỉ dựng trang khi phiên đã sẵn sàng nên quyền đã biết từ đầu. */
  protected readonly inbox = this.count.isApprover() ? inject(WorkFeed).inbox(FIRST) : null;
  protected readonly rows = computed(() => this.inbox?.data()?.items.map(inboxRow) ?? null);
}
