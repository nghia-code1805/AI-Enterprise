import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import type { JournalVoucherLineView } from '@api/generated';
import { isValidDecimal, sum } from '@shared/decimal/decimal';
import { formatUnitPrice } from '@shared/format';
import { MepMoney } from '../money/mep-money';
import { MepDocumentLink } from '../ref/mep-document-link';
import { MepRef } from '../ref/mep-ref';

/** Một dòng định khoản: của phiếu kế toán hoặc của bút toán trong sổ cái. */
export type MepLedgerLine = JournalVoucherLineView;

const amountOf = (text: string): string => (isValidDecimal(text) ? text : '0');

/** Bảng định khoản khi chỉ xem: tài khoản, Nợ, Có, đối tượng, đơn vị, lệnh sản xuất, số ngoại tệ. */
@Component({
  selector: 'mep-ledger-lines',
  imports: [MepDocumentLink, MepMoney, MepRef],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="mep-ledger">
      <table [attr.aria-label]="label()">
        <thead>
          <tr>
            <th scope="col">Tài khoản</th>
            <th scope="col">Diễn giải</th>
            <th scope="col">Đối tượng</th>
            <th scope="col">Đơn vị</th>
            <th scope="col" class="mep-ledger-number">Nợ</th>
            <th scope="col" class="mep-ledger-number">Có</th>
          </tr>
        </thead>
        <tbody>
          @for (line of lines(); track line.lineNo) {
            <tr>
              <td>{{ line.accountCode }}</td>
              <td>
                {{ line.description }}
                @if (foreignOf(line); as text) {
                  <span class="mep-ledger-more">{{ text }}</span>
                }
              </td>
              <td>
                @if (line.partnerType !== null) {
                  <mep-ref [kind]="line.partnerType" [id]="line.partnerId" />
                }
                @if (line.productionOrderId !== null) {
                  <mep-document-link type="PRODUCTION_ORDER" [id]="line.productionOrderId" />
                }
              </td>
              <td>
                @if (line.orgUnitId !== null) {
                  <mep-ref kind="ORG_UNIT" [id]="line.orgUnitId" />
                }
              </td>
              <td class="mep-ledger-number">
                @if (line.debit !== '0') {
                  <mep-money [value]="line.debit" />
                }
              </td>
              <td class="mep-ledger-number">
                @if (line.credit !== '0') {
                  <mep-money [value]="line.credit" />
                }
              </td>
            </tr>
          }
        </tbody>
        <tfoot>
          <tr>
            <th scope="row" colspan="4">Cộng</th>
            <td class="mep-ledger-number"><mep-money [value]="debit()" /></td>
            <td class="mep-ledger-number"><mep-money [value]="credit()" /></td>
          </tr>
        </tfoot>
      </table>
    </div>
  `,
  styles: `
    .mep-ledger {
      overflow-x: auto;
    }
    table {
      width: 100%;
      border-collapse: collapse;
    }
    th,
    td {
      padding: 0.5rem 0.75rem 0.5rem 0;
      border-bottom: 1px solid var(--p-content-border-color, #e2e8f0);
      text-align: left;
      vertical-align: top;
    }
    .mep-ledger-number {
      width: 10rem;
      text-align: right;
    }
    .mep-ledger-more {
      display: block;
      color: var(--p-text-muted-color, #64748b);
      font-size: 0.875rem;
    }
    tfoot td {
      font-weight: 600;
    }
  `,
})
export class MepLedgerLines {
  readonly label = input.required<string>();
  readonly lines = input.required<readonly MepLedgerLine[]>();

  protected readonly debit = computed(() => sum(this.lines().map((line) => amountOf(line.debit))));
  protected readonly credit = computed(() => sum(this.lines().map((line) => amountOf(line.credit))));

  /** "1.000 USD, tỷ giá 25.400"; dòng chỉ chỉnh chênh lệch tỷ giá thì số ngoại tệ là 0. */
  protected foreignOf({ currency, fxAmount, fxRate }: MepLedgerLine): string | null {
    return currency === null || fxAmount === null || fxRate === null
      ? null
      : `${formatUnitPrice(fxAmount)} ${currency}, tỷ giá ${formatUnitPrice(fxRate)}`;
  }
}
