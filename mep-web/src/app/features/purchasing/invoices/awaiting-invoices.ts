import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { ApiClient } from '@api/api-client';
import type { AwaitingInvoicesView, AwaitingInvoiceView } from '@api/generated';
import { SessionStore } from '@core/session';
import { relatedData } from '@core/state';
import { MepDate, MepRef } from '@ui';
import { awaitingInvoices, INVOICE_TOPIC } from './invoice.store';

/** Hàng đã nhận chưa có hóa đơn, mỗi dòng một nhà cung cấp ở một đơn vị, chờ lâu nhất đứng trước (TK-271). */
@Component({
  selector: 'mep-awaiting-invoices',
  imports: [RouterLink, MepDate, MepRef],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (waiting.failed()) {
      <p class="mep-note" role="alert">
        Chưa tải được hàng đang chờ hóa đơn.
        <button type="button" class="mep-link-button" (click)="waiting.reload()">Thử lại</button>
      </p>
    }
    @if (waiting.data(); as found) {
      @if (found.items.length === 0) {
        <p>Không có hàng nào đang chờ hóa đơn.</p>
      } @else {
        <table aria-label="Hàng chờ hóa đơn">
          <thead>
            <tr>
              <th>Nhà cung cấp</th>
              <th>Đơn vị nhận</th>
              <th>Đang chờ</th>
              <th>Nhận từ ngày</th>
              <th><span class="mep-visually-hidden">Việc</span></th>
            </tr>
          </thead>
          <tbody>
            @for (row of found.items; track row.supplierId + row.orgUnitId) {
              <tr>
                <td><mep-ref kind="SUPPLIER" [id]="row.supplierId" /></td>
                <td><mep-ref kind="ORG_UNIT" [id]="row.orgUnitId" show="name" /></td>
                <td>{{ row.receipts }} lần nhận, {{ row.lines }} dòng hàng</td>
                <td><mep-date [value]="row.oldest" /></td>
                <td class="mep-awaiting-action">
                  @if (canCreate()) {
                    <a routerLink="/purchasing/invoices/new" [queryParams]="start(row)">Lập hóa đơn</a>
                  }
                </td>
              </tr>
            }
          </tbody>
        </table>
        @if (found.more) {
          <p class="mep-note">Còn nhà cung cấp khác đang chờ, chưa hiện hết ở đây.</p>
        }
      }
    } @else if (!waiting.failed()) {
      <p role="status">Đang tải…</p>
    }
  `,
  styles: `
    table {
      width: 100%;
      border-collapse: collapse;
    }
    th,
    td {
      padding: 0.5rem 0.75rem 0.5rem 0;
      border-bottom: 1px solid var(--p-content-border-color, #e2e8f0);
      text-align: left;
    }
    .mep-awaiting-action {
      text-align: right;
    }
  `,
})
export class AwaitingInvoices {
  private readonly api = inject(ApiClient);
  private readonly session = inject(SessionStore);

  protected readonly canCreate = computed(
    () => this.session.can('purchasing.supplier-invoice:create') && this.session.can('purchasing.price:read'),
  );
  /** Danh sách không thuộc bản ghi nào: một bản ghi giữ chỗ, tải lại khi có hóa đơn hay phiếu nhập mới. */
  protected readonly waiting = relatedData<{ id: string }, AwaitingInvoicesView | null>(
    signal({ id: 'awaiting' }),
    [INVOICE_TOPIC, 'inv.stock_move'],
    null,
    () => awaitingInvoices(this.api),
  );

  protected start({ supplierId, orgUnitId }: AwaitingInvoiceView): Record<string, string> {
    return { kind: 'GOODS', supplierId, orgUnitId };
  }
}
