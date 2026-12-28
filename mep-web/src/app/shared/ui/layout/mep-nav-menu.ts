import { NgTemplateOutlet } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, input, signal } from '@angular/core';
import { RouterLink, RouterLinkActive } from '@angular/router';

/**
 * Một mục của menu. Kiểu riêng của `mep-ui`, không phải `MenuItem` của PrimeNG (giao diện không biết thư viện bên dưới).
 * Mục không có `routerLink` hợp lệ và không có mục con hợp lệ bị ẩn; mục có mục con là một nhóm (`routerLink` của chính
 * nhóm không dùng).
 */
export interface MepMenuItem {
  label: string;
  /** Đích định tuyến: đường dẫn (`'/sales'`) hoặc các đoạn (`['/sales', 'orders']`); rỗng coi như không có. */
  routerLink?: string | string[];
  /** Lớp biểu tượng (ví dụ `pi pi-shopping-cart` của primeicons). Chỉ trang trí, ẩn với trình đọc màn hình. */
  icon?: string;
  /** Chỉ sáng khi đúng route (dùng cho "Trang chủ"); mặc định sáng cả khi đang ở route con. */
  exact?: boolean;
  /** Số nhỏ ở cuối dòng (việc đang chờ), và chữ đọc kèm cho trình đọc màn hình. Chỉ cho mục không có mục con. */
  badge?: { text: string; label: string };
  children?: MepMenuItem[];
}

interface MenuNode {
  key: string;
  label: string;
  icon: string | undefined;
  link: string | string[];
  exact: boolean;
  badge: { text: string; label: string } | undefined;
  children: MenuNode[];
}

function hasLink(link: MepMenuItem['routerLink']): link is string | string[] {
  return typeof link === 'string' ? link !== '' : Array.isArray(link) && link.length > 0;
}

/** Giữ các mục hiển thị được (có đích hoặc có con hiển thị được); `key` theo vị trí để trạng thái đóng/mở bền. */
function prune(items: readonly MepMenuItem[] | undefined, parent: string): MenuNode[] {
  const nodes: MenuNode[] = [];
  (items ?? []).forEach((item, index) => {
    const key = `${parent}/${String(index)}`;
    const children = prune(item.children, key);
    if (children.length > 0 || hasLink(item.routerLink)) {
      nodes.push({
        key,
        label: item.label,
        icon: item.icon,
        link: hasLink(item.routerLink) ? item.routerLink : '',
        exact: item.exact === true,
        badge: item.badge,
        children,
      });
    }
  });
  return nodes;
}

/**
 * Menu dọc của shell: `<mep-nav-menu [items]="menu()" />`. Là `<nav>` với danh sách liên kết thật (`routerLink`) nên
 * dùng được bằng bàn phím (Tab, Enter) và trình đọc màn hình; mục ở đúng route có class `mep-active` và
 * `aria-current="page"` (`RouterLinkActive`). Nhóm có nút bật tắt `aria-expanded`, mặc định mở.
 *
 * Tự dựng bằng HTML và biến giao diện của PrimeNG thay vì bọc `p-menu`/`p-panelmenu`: menu của PrimeNG chạy theo mô hình
 * `MenuItem` (có `command`, `url`…) mà `mep-ui` cố ý không để lộ, và HTML thuần cho kiểm soát đúng `aria-current`, thứ tự
 * focus và không kéo thêm PrimeNG vào gói khởi tạo của shell.
 */
@Component({
  selector: 'mep-nav-menu',
  imports: [NgTemplateOutlet, RouterLink, RouterLinkActive],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (nodes().length > 0) {
      <nav class="mep-nav" aria-label="Menu chính">
        <ng-container *ngTemplateOutlet="list; context: { $implicit: nodes() }" />
      </nav>
    }
    <ng-template #list let-nodes>
      <ul class="mep-nav-list">
        @for (node of nodes; track node.key) {
          <li>
            @if (node.children.length > 0) {
              <button
                type="button"
                class="mep-nav-item mep-nav-group"
                [attr.aria-expanded]="!isCollapsed(node.key)"
                (click)="toggle(node.key)"
              >
                @if (node.icon) {
                  <i [class]="node.icon" aria-hidden="true"></i>
                }
                <span>{{ node.label }}</span>
              </button>
              @if (!isCollapsed(node.key)) {
                <ng-container *ngTemplateOutlet="list; context: { $implicit: node.children }" />
              }
            } @else {
              <a
                class="mep-nav-item"
                [routerLink]="node.link"
                routerLinkActive="mep-active"
                ariaCurrentWhenActive="page"
                [routerLinkActiveOptions]="{ exact: node.exact }"
              >
                @if (node.icon) {
                  <i [class]="node.icon" aria-hidden="true"></i>
                }
                <span>{{ node.label }}</span>
                @if (node.badge) {
                  <span class="mep-nav-badge" data-testid="nav-badge">
                    {{ node.badge.text }}<span class="mep-visually-hidden"> {{ node.badge.label }}</span>
                  </span>
                }
              </a>
            }
          </li>
        }
      </ul>
    </ng-template>
  `,
  styles: `
    .mep-nav-list {
      list-style: none;
      margin: 0;
      padding: 0;
    }
    .mep-nav-list .mep-nav-list {
      padding-left: 1rem;
    }
    .mep-nav-item {
      display: flex;
      align-items: center;
      gap: 0.5rem;
      width: 100%;
      padding: 0.5rem 0.75rem;
      border: 0;
      border-radius: var(--p-content-border-radius, 6px);
      background: transparent;
      color: var(--p-text-color, inherit);
      font: inherit;
      text-align: left;
      text-decoration: none;
      cursor: pointer;
    }
    .mep-nav-badge {
      margin-left: auto;
      padding: 0 0.5rem;
      border-radius: 999px;
      background: var(--p-orange-100, #ffedd5);
      color: var(--p-orange-900, #7c2d12);
      font-size: 0.8125rem;
      font-weight: 600;
    }
    .mep-nav-item:hover {
      background: var(--p-content-hover-background, #f1f5f9);
    }
    .mep-nav-item:focus-visible {
      outline: 2px solid var(--p-primary-color, #3b82f6);
      outline-offset: 2px;
    }
    .mep-nav-item.mep-active {
      background: var(--p-highlight-background, #eff6ff);
      color: var(--p-highlight-color, var(--p-primary-color, #1d4ed8));
      font-weight: 600;
    }
  `,
})
export class MepNavMenu {
  readonly items = input<readonly MepMenuItem[]>([]);

  protected readonly nodes = computed(() => prune(this.items(), ''));
  private readonly collapsed = signal<ReadonlySet<string>>(new Set());

  protected isCollapsed(key: string): boolean {
    return this.collapsed().has(key);
  }

  protected toggle(key: string): void {
    this.collapsed.update((current) => {
      const next = new Set(current);
      if (!next.delete(key)) {
        next.add(key);
      }
      return next;
    });
  }
}
