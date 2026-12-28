import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { workTypeLabel } from '@shared/document';
import { MepPageHeader, MepSelect } from '@ui';
import { WorkFeed } from './work-feed';
import { inboxRow, WorkList } from './work-list';

/** Lõi trả tối đa chừng này việc một lần. */
const LIMIT = 200;

/** Hàng chờ duyệt: mọi việc người đang đăng nhập duyệt được ngay, việc chờ lâu nhất đứng đầu. Loại đang lọc nằm trên địa chỉ trang. */
@Component({
  selector: 'mep-approvals-page',
  imports: [FormsModule, MepPageHeader, MepSelect, WorkList],
  providers: [WorkFeed],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Chờ duyệt">
      <p>Các việc bạn duyệt được ngay, việc chờ lâu nhất đứng đầu. Bấm vào từng việc để xem rồi duyệt.</p>
    </mep-page-header>
    @if (inbox.error(); as text) {
      <p role="alert">
        Không tải được hàng chờ. {{ text }}
        <button type="button" class="mep-link-button" (click)="inbox.reload()">Thử lại</button>
      </p>
    }
    @if (inbox.data(); as data) {
      @if (data.items.length === 0) {
        <p>Không có việc nào chờ bạn duyệt.</p>
      } @else {
        <div class="mep-approvals-filter">
          <mep-select
            ariaLabel="Loại việc"
            emptyLabel="Mọi loại việc"
            [options]="types()"
            [ngModel]="active()"
            (ngModelChange)="filterBy($event)"
          />
        </div>
        <mep-work-list label="Chờ duyệt" when="Người gửi" [rows]="rows()" />
        @if (data.more || data.total > data.items.length) {
          <p class="mep-note">Còn việc nữa chưa hiện ở đây. Duyệt bớt các việc đầu thì các việc sau sẽ hiện ra.</p>
        }
      }
    } @else if (inbox.error() === null) {
      <p role="status">Đang tải…</p>
    }
  `,
  styles: `
    .mep-approvals-filter {
      max-width: 20rem;
      margin-bottom: 0.75rem;
    }
  `,
})
export class ApprovalsPage {
  /** Từ `?type=`. */
  readonly type = input<string>();

  private readonly router = inject(Router);
  protected readonly inbox = inject(WorkFeed).inbox(LIMIT);
  private readonly items = computed(() => this.inbox.data()?.items ?? []);

  protected readonly types = computed(() => {
    const counts = new Map<string, number>();
    for (const { type } of this.items()) {
      counts.set(type, (counts.get(type) ?? 0) + 1);
    }
    return [...counts]
      .map(([value, count]) => ({ value, label: `${workTypeLabel(value)} (${String(count)})` }))
      .sort((a, b) => a.label.localeCompare(b.label, 'vi'));
  });
  /** Loại vừa duyệt hết thì trở về xem mọi loại. */
  protected readonly active = computed(() => this.types().find(({ value }) => value === this.type())?.value ?? null);
  protected readonly rows = computed(() => {
    const active = this.active();
    return this.items()
      .filter((item) => active === null || item.type === active)
      .map(inboxRow);
  });

  protected filterBy(type: string | null): void {
    void this.router.navigate([], { queryParams: { type }, queryParamsHandling: 'merge', replaceUrl: true });
  }
}
