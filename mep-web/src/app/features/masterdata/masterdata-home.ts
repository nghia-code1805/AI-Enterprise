import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { RouterLink } from '@angular/router';
import { APP_MODULES, visiblePages } from '@core/layout';
import { SessionStore } from '@core/session';

/** Trang đầu của phân hệ Danh mục: các trang người dùng mở được. */
@Component({
  selector: 'mep-masterdata-home',
  imports: [RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h1>Phân hệ Danh mục</h1>
    @if (pages().length > 0) {
      <ul>
        @for (page of pages(); track page.path) {
          <li>
            <a [routerLink]="page.path">{{ page.label }}</a>
          </li>
        }
      </ul>
    }
    <p>Chức năng của phân hệ này ở lõi làm từ GĐ 0; màn hình đang được thêm dần.</p>
  `,
})
export class MasterdataHome {
  private readonly session = inject(SessionStore);
  private readonly modules = inject(APP_MODULES);
  protected readonly pages = computed(() =>
    this.modules.filter((item) => item.code === 'masterdata').flatMap((item) => visiblePages(item, this.session)),
  );
}
