import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { ApiClient } from '@api/api-client';
import type { AwaitingSalesInvoicesView, AwaitingSalesInvoiceView } from '@api/generated';
import { SessionStore } from '@core/session';
import { relatedData } from '@core/state';
import { MepDate, MepRef } from '@ui';
import { awaitingInvoices, INVOICE_TOPIC } from './invoice.store';

/** Hàng đã giao chưa có hóa đơn, mỗi dòng một khách hàng ở một đơn vị, chờ lâu nhất đứng trước (TK-271). */
@Component({
  selector: 'mep-awaiting-sales-invoices',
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
        <table aria-label="Hàng chờ lập hóa đơn">
          <thead>
            <tr>
              <th>Khách hàng</th>
              <th>Đơn vị bán</th>
              <th>Đang chờ</th>
              <th>Giao từ ngày</th>
              <th><span class="mep-visually-hidden">Việc</span></th>
            </tr>
          </thead>
          <tbody>
            @for (row of found.items; track row.customerId + row.orgUnitId) {
              <tr>
                <td><mep-ref kind="CUSTOMER" [id]="row.customerId" /></td>
                <td><mep-ref kind="ORG_UNIT" [id]="row.orgUnitId" show="name" /></td>
                <td>{{ row.deliveries }} lần giao, {{ row.lines }} dòng hàng</td>
                <td><mep-date [value]="row.oldest" /></td>
                <td class="mep-awaiting-action">
                  @if (canCreate()) {
                    <a routerLink="/sales/invoices/new" [queryParams]="start(row)">Lập hóa đơn</a>
                  }
                </td>
              </tr>
            }
          </tbody>
        </table>
        @if (found.more) {
          <p class="mep-note">Còn khách hàng khác đang chờ, chưa hiện hết ở đây.</p>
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

  protected readonly canCreate = computed(() => this.session.can('sales.invoice:create'));
  /** Danh sách không thuộc bản ghi nào: một bản ghi giữ chỗ, tải lại khi có hóa đơn hay phiếu xuất mới. */
  protected readonly waiting = relatedData<{ id: string }, AwaitingSalesInvoicesView | null>(
    signal({ id: 'awaiting' }),
    [INVOICE_TOPIC, 'inv.stock_move'],
    null,
    () => awaitingInvoices(this.api),
  );

  protected start({ customerId, orgUnitId }: AwaitingSalesInvoiceView): Record<string, string> {
    return { kind: 'GOODS', customerId, orgUnitId };
  }
}
