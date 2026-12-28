import { ChangeDetectionStrategy, Component, computed, inject, linkedSignal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { NavigationEnd, Router, RouterLink, RouterOutlet } from '@angular/router';
import { MepBreadcrumb, MepNavMenu } from '@ui/shell';
import { filter, map } from 'rxjs';
import { InboxCount } from '../approvals/inbox-count';
import { AuthService } from '../auth/auth.service';
import { AppBootstrap } from '../bootstrap/app-bootstrap';
import { SessionStore } from '../session/session.store';
import { UpdatesService } from '../updates/updates.service';
import { APP_MODULES } from './app-module';
import { buildBreadcrumbs } from './breadcrumb';
import { buildMenu, workMenu } from './menu';

/** `0193a000-0000-7000-8000-00000000000a` thành `0193a000…000a`: đủ để nhận ra tenant; mã đầy đủ ở `title`. */
function shortTenant(id: string): string {
  return id.length > 12 ? `${id.slice(0, 8)}…${id.slice(-4)}` : id;
}

/**
 * Khung của ứng dụng sau đăng nhập: header (tenant, người dùng, "Đăng xuất"), menu theo quyền, breadcrumb theo `data`
 * của route, băng "Mất kết nối" và vùng nội dung. Chỉ dựng khung khi phiên (`GET /api/me`) đã sẵn sàng; đang tải thì
 * báo đang tải, tải lỗi thì có nút "Tải lại" (không để trang trắng); cả hai trạng thái đó đều có "Đăng xuất" để đổi tài
 * khoản khi `/api/me` hỏng. Mất đăng nhập giữa chừng (refresh token bị từ chối, hết SSO, đăng xuất ở tab khác) thì hiện
 * "Phiên đăng nhập đã kết thúc" với nút "Đăng nhập lại" (không có request nào gây 401 để guard tự chuyển đi).
 *
 * Header hiện tên doanh nghiệp (`tenantName` của `/api/me`, từ `plt.tenant`); thiếu tên thì rơi về mã tenant rút gọn. Mã
 * đầy đủ luôn ở `title`.
 *
 * Không chứa `<mep-notify-host>`: nơi duy nhất là component gốc `App`, để thông báo hiện được cả ở các trang ngoài shell
 * (lỗi đăng nhập, 404, showcase).
 */
@Component({
  selector: 'mep-shell',
  imports: [RouterLink, RouterOutlet, MepNavMenu, MepBreadcrumb],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (logoutFailed()) {
      <main class="mep-standalone" data-testid="logout-failed">
        <h1>Không đăng xuất được</h1>
        <p>Chưa hoàn tất việc đăng xuất khỏi máy chủ đăng nhập. Hãy thử lại hoặc đăng nhập lại.</p>
        <button type="button" class="mep-button" (click)="logout()">Thử đăng xuất lại</button>
        <button type="button" class="mep-button" (click)="signInAgain()">Đăng nhập lại</button>
      </main>
    } @else if (sessionEnded()) {
      <main class="mep-standalone" data-testid="session-ended">
        <h1>Phiên đăng nhập đã kết thúc</h1>
        <p>
          Phiên làm việc không còn hiệu lực (hết hạn, bị thu hồi hoặc đã đăng xuất ở nơi khác). Hãy đăng nhập lại để
          tiếp tục; trang đang xem được giữ nguyên.
        </p>
        <button type="button" class="mep-button" (click)="signInAgain()">Đăng nhập lại</button>
      </main>
    } @else if (signingOut()) {
      <p class="mep-standalone" role="status" data-testid="signing-out">Đang đăng xuất…</p>
    } @else {
      @switch (session.status()) {
        @case ('ready') {
          <header class="mep-shell-header">
            <button
              type="button"
              class="mep-button mep-button-secondary mep-shell-toggle"
              aria-controls="mep-shell-side"
              [attr.aria-expanded]="menuOpen()"
              (click)="menuOpen.set(!menuOpen())"
            >
              Menu
            </button>
            <a routerLink="/" class="mep-shell-brand">MEP</a>
            <span class="mep-shell-spacer"></span>
            @if (tenantLabel(); as tenant) {
              <span class="mep-shell-tenant" data-testid="tenant" [attr.title]="session.tenantId()">{{ tenant }}</span>
            }
            <span class="mep-shell-user" data-testid="user-name">{{ session.displayName() }}</span>
            <button type="button" class="mep-button" data-testid="logout" (click)="logout()">Đăng xuất</button>
          </header>
          @if (updates.connectionLost()) {
            <div class="mep-shell-banner" role="status" data-testid="connection-lost">
              Mất kết nối tới máy chủ. Đang thử lại; dữ liệu trên màn hình có thể chưa mới nhất.
            </div>
          }
          <div class="mep-shell-body">
            <aside id="mep-shell-side" class="mep-shell-side" [class.mep-shell-side-open]="menuOpen()">
              <mep-nav-menu [items]="menu()" />
            </aside>
            <main class="mep-shell-main">
              <mep-breadcrumb [items]="crumbs()" />
              <router-outlet />
            </main>
          </div>
        }
        @case ('error') {
          <main class="mep-standalone" data-testid="session-error">
            <h1>Không tải được thông tin tài khoản</h1>
            <p>Chưa lấy được thông tin phiên làm việc từ máy chủ. Kiểm tra kết nối rồi thử lại.</p>
            <button type="button" class="mep-button" (click)="reload()">Tải lại</button>
            <button type="button" class="mep-button" (click)="logout()">Đăng xuất</button>
          </main>
        }
        @default {
          <div class="mep-standalone">
            <p role="status" data-testid="session-loading">Đang tải thông tin tài khoản…</p>
            <button type="button" class="mep-button" (click)="logout()">Đăng xuất</button>
          </div>
        }
      }
    }
  `,
  styles: `
    :host {
      display: block;
    }
    .mep-shell-header {
      display: flex;
      align-items: center;
      gap: 1rem;
      padding: 0.5rem 1rem;
      border-bottom: 1px solid var(--p-content-border-color, #e2e8f0);
      background: var(--p-content-background, #fff);
    }
    .mep-shell-brand {
      font-weight: 700;
      color: var(--p-primary-color, #1d4ed8);
      text-decoration: none;
    }
    .mep-shell-spacer {
      flex: 1;
    }
    .mep-shell-tenant {
      color: var(--p-text-muted-color, #64748b);
      font-variant-numeric: tabular-nums;
    }
    .mep-shell-banner {
      padding: 0.5rem 1rem;
      background: var(--p-orange-100, #ffedd5);
      color: var(--p-orange-900, #7c2d12);
    }
    .mep-shell-body {
      display: flex;
      align-items: flex-start;
      gap: 1rem;
      padding: 1rem;
    }
    .mep-shell-side {
      flex: 0 0 15rem;
    }
    .mep-shell-main {
      flex: 1;
      min-width: 0;
    }
    .mep-shell-toggle {
      display: none;
    }
    @media (max-width: 767px) {
      .mep-shell-toggle {
        display: inline-block;
      }
      .mep-shell-tenant,
      .mep-shell-side:not(.mep-shell-side-open) {
        display: none;
      }
      .mep-shell-body {
        flex-direction: column;
        align-items: stretch;
      }
      .mep-shell-side {
        flex: none;
      }
    }
  `,
})
export class Shell {
  protected readonly session = inject(SessionStore);
  protected readonly updates = inject(UpdatesService);
  private readonly auth = inject(AuthService);
  private readonly bootstrap = inject(AppBootstrap);
  private readonly router = inject(Router);
  private readonly modules = inject(APP_MODULES);
  private readonly inbox = inject(InboxCount);

  protected readonly tenantLabel = computed(() => {
    const id = this.session.tenantId();
    if (id === null) {
      return null;
    }
    return this.session.tenantName() ?? shortTenant(id);
  });

  protected readonly menu = computed(() => [
    ...workMenu(
      this.inbox.isApprover() ? this.inbox.text() : undefined,
      this.session.can('platform.import-batch:read'),
    ),
    ...buildMenu(this.modules, this.session),
  ]);

  protected readonly crumbs = toSignal(
    this.router.events.pipe(
      filter((event) => event instanceof NavigationEnd),
      map(() => buildBreadcrumbs(this.router.routerState.snapshot.root)),
    ),
    { initialValue: buildBreadcrumbs(this.router.routerState.snapshot.root) },
  );

  /** Màn hình hẹp hơn 768 điểm: menu ẩn sau nút "Menu", chuyển trang xong thì tự đóng. Màn hình rộng luôn hiện menu. */
  protected readonly menuOpen = linkedSignal({ source: this.crumbs, computation: () => false });

  /** Đăng xuất không xong (lỗi hoặc trang không chuyển): hiện lỗi thay vì kẹt "Đang đăng xuất". */
  protected readonly logoutFailed = computed(() => this.auth.logoutFailed());

  /** Mất phiên giữa chừng (không phải do người dùng bấm đăng xuất): `AppBootstrap` đã xóa phiên nên trạng thái là `idle`. */
  protected readonly sessionEnded = computed(() => !this.auth.isAuthenticated() && !this.auth.loggingOut());

  /** Đăng xuất chủ động đang chuyển tới `end_session_endpoint`: không chạy đăng nhập chồng lên. */
  protected readonly signingOut = computed(() => !this.auth.isAuthenticated() && this.auth.loggingOut());

  /** Nút của người dùng: vượt cửa sổ chống lặp, quay về đúng trang đang xem. */
  protected signInAgain(): void {
    this.auth.retryLogin(this.router.url);
  }

  protected logout(): void {
    void this.auth.logout();
  }

  protected reload(): void {
    void this.bootstrap.reloadSession();
  }
}
