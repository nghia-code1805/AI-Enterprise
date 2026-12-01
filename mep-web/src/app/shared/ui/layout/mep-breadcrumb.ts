import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import { RouterLink } from '@angular/router';

/** Một mục của đường dẫn. Mục không có `routerLink` (hoặc là mục cuối) hiện là chữ, không phải liên kết. */
export interface MepBreadcrumbItem {
  label: string;
  routerLink?: string | string[];
}

interface Crumb {
  label: string;
  link: string | string[] | null;
  current: boolean;
}

/**
 * Đường dẫn trang: `<mep-breadcrumb [items]="crumbs()" />`. Là `<nav aria-label="Đường dẫn">` chứa danh sách có thứ
 * tự; các mục đầu là liên kết, **mục cuối là trang hiện tại** (chữ, `aria-current="page"`, không phải liên kết). Kiểu
 * mục riêng của `mep-ui`, không lộ `MenuItem` của PrimeNG. Danh sách rỗng không dựng gì.
 */
@Component({
  selector: 'mep-breadcrumb',
  imports: [RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (crumbs().length > 0) {
      <nav class="mep-breadcrumb" aria-label="Đường dẫn">
        <ol>
          @for (crumb of crumbs(); track $index) {
            <li>
              @if (crumb.link !== null) {
                <a [routerLink]="crumb.link">{{ crumb.label }}</a>
              } @else if (crumb.current) {
                <span aria-current="page">{{ crumb.label }}</span>
              } @else {
                <span>{{ crumb.label }}</span>
              }
            </li>
          }
        </ol>
      </nav>
    }
  `,
  styles: `
    ol {
      display: flex;
      flex-wrap: wrap;
      gap: 0.5rem;
      list-style: none;
      margin: 0;
      padding: 0;
      color: var(--p-text-muted-color, #64748b);
    }
    li + li::before {
      content: '›';
      margin-right: 0.5rem;
    }
    a {
      color: var(--p-primary-color, #1d4ed8);
      text-decoration: none;
    }
    a:hover {
      text-decoration: underline;
    }
    [aria-current='page'] {
      color: var(--p-text-color, inherit);
      font-weight: 600;
    }
  `,
})
export class MepBreadcrumb {
  readonly items = input<readonly MepBreadcrumbItem[]>([]);

  protected readonly crumbs = computed<Crumb[]>(() => {
    const items = this.items();
    return items.map((item, index) => {
      const current = index === items.length - 1;
      const link = item.routerLink;
      const linkable = !current && (typeof link === 'string' ? link !== '' : Array.isArray(link) && link.length > 0);
      return { label: item.label, link: linkable && link !== undefined ? link : null, current };
    });
  });
}
