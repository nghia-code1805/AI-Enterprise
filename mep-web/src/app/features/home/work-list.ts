import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { ApprovalInboxItem, DocumentParty, MyDocument } from '@api/generated';
import { WorkLink, workLink, workTypeLabel } from '@shared/document';
import type { LabelKind } from '@shared/labels';
import { MepDate, MepMoney, MepRef } from '@ui';

/** Một việc trong danh sách, chung cho hàng chờ duyệt và chứng từ của tôi. */
export interface WorkRow {
  key: string;
  typeLabel: string;
  /** `null`: loại này chưa có màn hình. */
  link: WorkLink | null;
  summary: string | null;
  party: { kind: LabelKind; id: string } | null;
  docDate: string | null;
  amount: string | null;
  /** Người và lúc của mốc đang nói tới: ai gửi duyệt, ai trả về. */
  actorId: string | null;
  at: string | null;
  /** Dòng phụ: cấp đang chờ, hoặc ý kiến lúc trả về. */
  note: string | null;
}

const PARTY_KINDS: ReadonlySet<string> = new Set<LabelKind>(['CUSTOMER', 'SUPPLIER', 'EMPLOYEE', 'ITEM']);

function partyOf(party: DocumentParty | null): WorkRow['party'] {
  return party !== null && PARTY_KINDS.has(party.kind) ? { kind: party.kind as LabelKind, id: party.id } : null;
}

function rowOf(work: ApprovalInboxItem | MyDocument): Omit<WorkRow, 'actorId' | 'at' | 'note'> {
  return {
    key: `${work.type}:${work.id}`,
    typeLabel: workTypeLabel(work.type),
    link: workLink(work),
    summary: work.summary,
    party: partyOf(work.party),
    docDate: work.docDate,
    amount: work.amount,
  };
}

export function inboxRow(item: ApprovalInboxItem): WorkRow {
  const { currentLevel, totalLevels } = item;
  const levels = currentLevel !== null && totalLevels !== null && totalLevels > 1;
  return {
    ...rowOf(item),
    actorId: item.requestedBy,
    at: item.requestedAt,
    note: levels ? `Cấp ${String(currentLevel)}/${String(totalLevels)}` : null,
  };
}

export function returnedRow(item: MyDocument): WorkRow {
  return { ...rowOf(item), actorId: item.returnedBy, at: item.returnedAt, note: item.returnComment };
}

export function draftRow(item: MyDocument): WorkRow {
  return { ...rowOf(item), actorId: null, at: item.updatedAt, note: null };
}

export function pendingRow(item: MyDocument): WorkRow {
  return { ...rowOf(item), actorId: null, at: item.submittedAt, note: null };
}

/**
 * Danh sách việc. Trên màn hình rộng là bảng; dưới 768 điểm mỗi việc thành một thẻ, đủ để duyệt bằng điện thoại. Loại chứng từ chưa có
 * màn hình thì hiện chữ thường, không có liên kết.
 */
@Component({
  selector: 'mep-work-list',
  imports: [RouterLink, MepDate, MepMoney, MepRef],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <table [attr.aria-label]="label()">
      <thead>
        <tr>
          <th>Việc</th>
          <th>Đối tượng</th>
          <th>Ngày</th>
          <th class="mep-work-amount">Số tiền</th>
          <th>{{ when() }}</th>
        </tr>
      </thead>
      <tbody>
        @for (row of rows(); track row.key) {
          <tr>
            <td>
              @if (row.link; as link) {
                <a [routerLink]="link.path" [queryParams]="link.query">{{ row.typeLabel }}</a>
              } @else {
                {{ row.typeLabel }} <span class="mep-muted">(chưa có màn hình)</span>
              }
              @if (row.summary) {
                <div>{{ row.summary }}</div>
              }
              @if (row.note) {
                <div class="mep-work-remark">{{ row.note }}</div>
              }
            </td>
            <td data-label="Đối tượng" [class.mep-work-none]="row.party === null">
              @if (row.party; as party) {
                <mep-ref [kind]="party.kind" [id]="party.id" />
              }
            </td>
            <td data-label="Ngày" [class.mep-work-none]="row.docDate === null">
              @if (row.docDate) {
                <mep-date [value]="row.docDate" />
              }
            </td>
            <td data-label="Số tiền" class="mep-work-amount" [class.mep-work-none]="row.amount === null">
              @if (row.amount) {
                <mep-money [value]="row.amount" />
              }
            </td>
            <td [attr.data-label]="when()">
              @if (row.actorId) {
                <mep-ref kind="USER" [id]="row.actorId" />,
              }
              <mep-date [value]="row.at" mode="datetime" />
            </td>
          </tr>
        }
      </tbody>
    </table>
  `,
  styles: `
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
      overflow-wrap: anywhere;
    }
    th {
      font-weight: 600;
      white-space: nowrap;
    }
    a {
      color: var(--p-primary-color, #1d4ed8);
      font-weight: 600;
    }
    .mep-work-amount {
      text-align: right;
      font-variant-numeric: tabular-nums;
      white-space: nowrap;
    }
    .mep-work-remark {
      margin-top: 0.25rem;
      color: var(--p-orange-900, #7c2d12);
      white-space: pre-line;
    }
    @media (max-width: 767px) {
      table,
      tbody,
      tr,
      td {
        display: block;
      }
      thead,
      .mep-work-none {
        display: none;
      }
      tr {
        margin-bottom: 0.75rem;
        padding: 0.75rem;
        border: 1px solid var(--p-content-border-color, #e2e8f0);
        border-radius: var(--p-content-border-radius, 6px);
      }
      td,
      .mep-work-amount {
        padding: 0.125rem 0;
        border: 0;
        text-align: left;
      }
      td mep-money {
        display: inline;
      }
      td[data-label]::before {
        content: attr(data-label) ': ';
        color: var(--p-text-muted-color, #64748b);
      }
      a {
        display: inline-block;
        padding: 0.375rem 0;
      }
    }
  `,
})
export class WorkList {
  readonly rows = input.required<readonly WorkRow[]>();
  readonly label = input.required<string>();
  /** Tiêu đề cột cuối: mốc thời gian của danh sách này. */
  readonly when = input.required<string>();
}
