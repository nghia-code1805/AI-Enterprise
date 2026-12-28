import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { RouterLink } from '@angular/router';
import { SessionStore } from '../session/session.store';
import { APP_MODULES } from './app-module';
import { visiblePages } from './menu';

/** Các trang của một phân hệ mà người dùng mở được, cho trang đầu của phân hệ: `<mep-module-pages code="sales" />`. */
@Component({
  selector: 'mep-module-pages',
  imports: [RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (pages().length > 0) {
      <ul>
        @for (page of pages(); track page.path) {
          <li>
            <a [routerLink]="['/', code(), page.path]">{{ page.label }}</a>
          </li>
        }
      </ul>
    }
  `,
})
export class ModulePages {
  readonly code = input.required<string>();
  private readonly session = inject(SessionStore);
  private readonly modules = inject(APP_MODULES);
  protected readonly pages = computed(() =>
    this.modules.filter((item) => item.code === this.code()).flatMap((item) => visiblePages(item, this.session)),
  );
}
