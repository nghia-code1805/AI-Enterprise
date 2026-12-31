import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { MepDocumentLink, MepMoney } from '@ui';
import { debtName, SettledLine } from './debt-lines';

/** Các khoản một phiếu đã đóng, khi chỉ xem. Nợ đầu kỳ thì nêu số hóa đơn cũ, còn lại là liên kết tới chứng từ. */
@Component({
  selector: 'mep-settled-lines',
  imports: [MepDocumentLink, MepMoney],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <table [attr.aria-label]="label()">
      <thead>
        <tr>
          <th scope="col">Khoản nợ</th>
          <th scope="col" class="mep-settled-number">Số tiền đóng</th>
        </tr>
      </thead>
      <tbody>
        @for (line of lines(); track line.settleDocType + line.settleDocId) {
          <tr>
            <td>
              @if (line.openItem; as item) {
                {{ name(item.sourceDocType, item.docNo) }}
              } @else {
                <mep-document-link [type]="line.settleDocType" [id]="line.settleDocId" />
              }
            </td>
            <td class="mep-settled-number"><mep-money [value]="line.amount" /></td>
          </tr>
        }
      </tbody>
    </table>
  `,
  styles: `
    table {
      width: 100%;
      max-width: 48rem;
      border-collapse: collapse;
    }
    th,
    td {
      padding: 0.5rem 0.75rem 0.5rem 0;
      border-bottom: 1px solid var(--p-content-border-color, #e2e8f0);
      text-align: left;
    }
    .mep-settled-number {
      text-align: right;
    }
  `,
})
export class SettledLines {
  readonly label = input.required<string>();
  readonly lines = input.required<readonly SettledLine[]>();
  protected readonly name = debtName;
}
