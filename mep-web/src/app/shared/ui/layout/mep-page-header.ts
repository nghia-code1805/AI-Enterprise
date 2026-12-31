import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { Params, RouterLink, UrlTree } from '@angular/router';

/**
 * Đầu trang: tiêu đề, đường về danh sách, nhãn trạng thái và các nút.
 *
 * ```html
 * <mep-page-header title="KH-001 · Cơ khí A" backLink="/masterdata/customers" backLabel="Khách hàng">
 *   <mep-tag status label="Đang dùng" tone="good" />
 *   <button actions type="button" class="mep-button">Sửa</button>
 * </mep-page-header>
 * ```
 */
@Component({
  selector: 'mep-page-header',
  imports: [RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (backLink(); as link) {
      <a class="mep-page-back" [routerLink]="link" [queryParams]="backQuery()">‹ {{ backLabel() }}</a>
    }
    <div class="mep-page-row">
      <h1>{{ title() }}</h1>
      <ng-content select="[status]" />
      <span class="mep-page-actions"><ng-content select="[actions]" /></span>
    </div>
    <ng-content />
  `,
  styles: `
    :host {
      display: block;
      margin: 0.75rem 0 1rem;
    }
    .mep-page-back {
      color: var(--p-primary-color, #1d4ed8);
      text-decoration: none;
    }
    .mep-page-back:hover {
      text-decoration: underline;
    }
    .mep-page-row {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 0.5rem 0.75rem;
    }
    h1 {
      margin: 0;
      font-size: 1.5rem;
      overflow-wrap: anywhere;
    }
    .mep-page-actions {
      display: flex;
      flex-wrap: wrap;
      gap: 0.5rem;
      margin-left: auto;
    }
  `,
})
export class MepPageHeader {
  readonly title = input.required<string>();
  readonly backLink = input<string | UrlTree>();
  /** Tham số của đường về, ví dụ thẻ đang mở của danh sách. */
  readonly backQuery = input<Params | null>(null);
  readonly backLabel = input('Quay lại');
}
