import { ChangeDetectionStrategy, Component, computed, input, output, signal } from '@angular/core';
import { RouterLink, UrlTree } from '@angular/router';
import { MepTag, MepTagView } from '../tag/mep-tag';

/** Một dòng, theo thứ tự đọc của cây (`flattenTree`). */
export interface MepTreeRow {
  id: string;
  depth: number;
  /** Mã, là liên kết mở bản ghi; `link` là `null` khi dòng không có trang riêng. */
  code: string;
  link: string | UrlTree | null;
  /** Chữ của các cột tiếp theo, đúng thứ tự `headers`. */
  cells: readonly string[];
  /** Trạng thái; `null` cho dòng không có trạng thái (tài khoản do luật quy định). */
  tag: MepTagView | null;
  /** Đường dẫn từ gốc, hiện dưới mã khi danh sách đang phẳng (đang tìm). */
  path?: string;
  /** Mở form thêm cấp dưới; không có thì dòng này không thêm được. */
  addLink?: UrlTree;
}

/**
 * Bảng thụt dòng cho dữ liệu dạng cây: cơ cấu tổ chức, vị trí kho. Thu gọn được từng nhánh; không kéo thả, vì chuyển một đơn vị đổi cả
 * phạm vi quyền của người dưới nó nên phải làm ở form.
 */
@Component({
  selector: 'mep-tree-table',
  imports: [MepTag, RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (error(); as text) {
      <p role="alert" [class.mep-note]="rows().length > 0">
        {{ rows().length > 0 ? 'Chưa tải lại được, bảng dưới đây có thể đã cũ.' : 'Không tải được danh sách.' }}
        {{ text }}
        <button type="button" class="mep-link-button" (click)="retry.emit()">Thử lại</button>
      </p>
    }
    <div class="mep-tree-scroll">
      <table [attr.aria-label]="label()" [attr.aria-busy]="loading()">
        <thead>
          <tr>
            <th scope="col">Mã</th>
            @for (header of headers(); track header) {
              <th scope="col">{{ header }}</th>
            }
            <th scope="col">Trạng thái</th>
            @if (canAdd()) {
              <th scope="col"><span class="mep-visually-hidden">Thêm cấp dưới</span></th>
            }
          </tr>
        </thead>
        <tbody>
          @for (row of visible(); track row.id) {
            <tr>
              <td>
                <span class="mep-tree-code" [style.padding-left.rem]="row.depth * 1.5">
                  @if (row.expandable) {
                    <button
                      type="button"
                      class="mep-tree-toggle"
                      [attr.aria-expanded]="!row.collapsed"
                      [attr.aria-label]="(row.collapsed ? 'Mở ' : 'Thu gọn ') + row.code"
                      (click)="toggle(row.id)"
                    >
                      {{ row.collapsed ? '▸' : '▾' }}
                    </button>
                  } @else {
                    <span class="mep-tree-toggle"></span>
                  }
                  @if (row.link !== null) {
                    <a [routerLink]="row.link">{{ row.code }}</a>
                  } @else {
                    {{ row.code }}
                  }
                </span>
                @if (row.path) {
                  <span class="mep-tree-path">{{ row.path }}</span>
                }
              </td>
              @for (cell of row.cells; track $index) {
                <td>{{ cell }}</td>
              }
              <td>
                @if (row.tag !== null) {
                  <mep-tag [label]="row.tag.label" [tone]="row.tag.tone" />
                }
              </td>
              @if (canAdd()) {
                <td>
                  @if (row.addLink; as add) {
                    <a [routerLink]="add" [attr.aria-label]="'Thêm cấp dưới của ' + row.code">+ Thêm cấp dưới</a>
                  }
                </td>
              }
            </tr>
          } @empty {
            @if (error() === null) {
              <tr>
                <td [attr.colspan]="headers().length + 3">{{ loading() ? 'Đang tải…' : emptyText() }}</td>
              </tr>
            }
          }
        </tbody>
      </table>
    </div>
  `,
  styles: `
    .mep-tree-scroll {
      overflow-x: auto;
    }
    table {
      width: 100%;
      border-collapse: collapse;
    }
    th,
    td {
      padding: 0.5rem 0.75rem;
      border-bottom: 1px solid var(--p-content-border-color, #e2e8f0);
      text-align: left;
      vertical-align: top;
    }
    tbody tr:hover > td {
      background: var(--p-content-hover-background, #f1f5f9);
    }
    a {
      color: var(--p-primary-color, #1d4ed8);
      text-decoration: none;
      white-space: nowrap;
    }
    a:hover {
      text-decoration: underline;
    }
    .mep-tree-code {
      display: flex;
      align-items: baseline;
    }
    .mep-tree-toggle {
      flex: none;
      width: 1.5rem;
      padding: 0;
      border: 0;
      background: none;
      color: inherit;
      font: inherit;
      text-align: center;
    }
    button.mep-tree-toggle {
      cursor: pointer;
    }
    .mep-tree-path {
      display: block;
      padding-left: 1.5rem;
      color: var(--p-text-muted-color, #64748b);
      font-size: 0.875rem;
    }
  `,
})
export class MepTreeTable {
  /** Tên của bảng cho trình đọc màn hình. */
  readonly label = input.required<string>();
  /** Tiêu đề các cột giữa cột mã và cột trạng thái. */
  readonly headers = input.required<readonly string[]>();
  readonly rows = input.required<readonly MepTreeRow[]>();
  readonly loading = input(false);
  readonly error = input<string | null>(null);
  readonly emptyText = input('Không có dữ liệu');

  readonly retry = output();

  private readonly collapsed = signal<ReadonlySet<string>>(new Set());
  protected readonly canAdd = computed(() => this.rows().some((row) => row.addLink !== undefined));

  protected readonly visible = computed(() => {
    const collapsed = this.collapsed();
    const rows = this.rows();
    const shown = [];
    /** Cấp của nhánh đang thu gọn; các dòng sâu hơn bị ẩn. */
    let hiddenBelow: number | null = null;
    for (const [index, row] of rows.entries()) {
      if (hiddenBelow !== null && row.depth > hiddenBelow) {
        continue;
      }
      const expandable = (rows[index + 1]?.depth ?? 0) > row.depth;
      const isCollapsed = expandable && collapsed.has(row.id);
      hiddenBelow = isCollapsed ? row.depth : null;
      shown.push({ ...row, expandable, collapsed: isCollapsed });
    }
    return shown;
  });

  protected toggle(id: string): void {
    this.collapsed.update((ids) => {
      const next = new Set(ids);
      if (!next.delete(id)) {
        next.add(id);
      }
      return next;
    });
  }
}
