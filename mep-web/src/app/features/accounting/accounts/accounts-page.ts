import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { SessionStore } from '@core/session';
import { MASTER_STATUS } from '@shared/records';
import { matchesText } from '@shared/text';
import { flattenTree, pathTo } from '@shared/tree';
import { MepFilterBar, MepPageHeader, MepSelect, MepTreeRow, MepTreeTable } from '@ui';
import { AccountNode, accountNodes } from './account-nodes';
import { AccountTree, REPORT_TAG } from './account.store';

const OWN = 'own';

/** Hệ thống tài khoản dạng cây: danh mục theo Thông tư 99 và các tài khoản chi tiết doanh nghiệp tự mở. */
@Component({
  selector: 'mep-accounts-page',
  imports: [FormsModule, MepFilterBar, MepPageHeader, MepSelect, MepTreeTable, RouterLink],
  providers: [AccountTree],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Hệ thống tài khoản">
      @if (canCreate()) {
        <a actions class="mep-button" routerLink="new">Mở tài khoản chi tiết</a>
      }
      <p>
        Các tài khoản không có trạng thái là danh mục theo Thông tư 99, không sửa được. Công nợ, tài sản, lệnh sản xuất
        theo dõi theo từng đối tượng nên không cần mở tài khoản riêng.
      </p>
    </mep-page-header>
    <mep-filter-bar
      placeholder="Tìm số hiệu, tên tài khoản"
      [search]="q() ?? null"
      [active]="filtered()"
      (searchChange)="go({ q: $event })"
      (cleared)="go({ q: null, show: null })"
    >
      <mep-select
        ariaLabel="Phạm vi"
        emptyLabel="Mọi tài khoản"
        [options]="scopes"
        [ngModel]="show() ?? null"
        (ngModelChange)="go({ show: $event })"
      />
    </mep-filter-bar>
    <mep-tree-table
      label="Hệ thống tài khoản"
      [headers]="headers"
      [rows]="rows()"
      [loading]="tree.details.loading()"
      [error]="error()"
      [emptyText]="filtered() ? 'Không có tài khoản nào khớp.' : 'Chưa có tài khoản nào.'"
      (retry)="tree.load()"
    />
  `,
})
export class AccountsPage {
  /** Từ `?q=`, `?show=`. */
  readonly q = input<string>();
  readonly show = input<string>();

  protected readonly tree = inject(AccountTree);
  private readonly session = inject(SessionStore);
  private readonly router = inject(Router);

  protected readonly headers = ['Tên', 'Lên báo cáo ở'];
  protected readonly scopes = [{ value: OWN, label: 'Chỉ tài khoản chi tiết đã mở' }];
  protected readonly canCreate = computed(() => this.session.can('accounting.account:create'));
  protected readonly filtered = computed(() => this.q() !== undefined || this.show() !== undefined);
  protected readonly error = computed(() =>
    this.tree.catalog.failed() ? 'Chưa tải được danh mục tài khoản.' : (this.tree.details.error()?.detail ?? null),
  );

  private readonly nodes = computed(() => accountNodes(this.tree.catalog.data(), this.tree.details.items()));
  protected readonly rows = computed<MepTreeRow[]>(() => {
    const nodes = this.nodes();
    if (!this.filtered()) {
      return flattenTree(nodes, byCode).map(({ item, depth }) => this.rowOf(item, depth));
    }
    const byId = new Map(nodes.map((node) => [node.id, node]));
    const q = this.q() ?? '';
    return nodes
      .filter(({ code, name, detail }) => (this.show() !== OWN || detail !== null) && matchesText(`${code} ${name}`, q))
      .sort(byCode)
      .map((node) => ({
        ...this.rowOf(node, 0),
        path: pathTo(byId, node.id)
          .map(({ code }) => code)
          .join(' › '),
      }));
  });

  constructor() {
    this.tree.load();
  }

  protected go(queryParams: { q?: string | null; show?: string | null }): void {
    void this.router.navigate([], { queryParams, queryParamsHandling: 'merge', replaceUrl: true });
  }

  private rowOf({ id, code, name, detail, opensDetail }: AccountNode, depth: number): MepTreeRow {
    const tag = detail?.reportTag ?? null;
    return {
      id,
      depth,
      code,
      link: detail === null ? null : `/accounting/accounts/${detail.id}`,
      cells: [name, tag === null ? '' : REPORT_TAG[tag]],
      tag: detail === null ? null : MASTER_STATUS[detail.status],
      ...(opensDetail && this.canCreate()
        ? { addLink: this.router.createUrlTree(['/accounting/accounts/new'], { queryParams: { under: code } }) }
        : {}),
    };
  }
}

const byCode = (a: AccountNode, b: AccountNode): number => a.code.localeCompare(b.code);
