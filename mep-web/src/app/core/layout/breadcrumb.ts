import type { ActivatedRouteSnapshot } from '@angular/router';
import type { MepBreadcrumbItem } from '@ui/shell';

/**
 * Đường dẫn trang từ cây route đang kích hoạt: mỗi route khai `data.breadcrumb` (chuỗi không rỗng) là một mục, liên
 * kết là đường dẫn tích lũy tới route đó. Đọc `routeConfig.data` chứ không `snapshot.data`: route con có đường dẫn rỗng
 * kế thừa `data` của cha nên sẽ lặp lại mục của cha.
 */
export function buildBreadcrumbs(root: ActivatedRouteSnapshot): MepBreadcrumbItem[] {
  const items: MepBreadcrumbItem[] = [];
  const segments: string[] = [];
  for (let node: ActivatedRouteSnapshot | null = root; node !== null; node = node.firstChild) {
    segments.push(...node.url.map((segment) => segment.path));
    const label: unknown = node.routeConfig?.data?.['breadcrumb'];
    if (typeof label === 'string' && label !== '') {
      items.push({ label, routerLink: `/${segments.join('/')}` });
    }
  }
  return items;
}
