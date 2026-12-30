import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import type { DownloadedFile } from '@api/api-client';
import type {
  DocumentStatus,
  EInvoiceCancellationView,
  EInvoiceFailure,
  EInvoiceStatus,
  VatCategory,
} from '@api/generated';
import { compare } from '@shared/decimal/decimal';
import { VAT_CATEGORY } from '@shared/document';
import { formatQuantity } from '@shared/format';
import type { Question } from '@shared/notify/notifier';
import { MepDate, MepDownloadButton, MepOption, MepRef, MepTagView } from '@ui';
import type { Observable } from 'rxjs';

/** Việc phát hành hóa đơn điện tử của một chứng từ đã tới đâu; `null` là chưa duyệt đủ cấp nên chưa gửi. */
export type IssueState = 'SENDING' | 'ISSUED' | 'REJECTED' | 'UNDELIVERED' | 'CANCELLED';

export const ISSUE_STATE: Readonly<Record<IssueState, MepTagView>> = {
  SENDING: { label: 'Đang gửi', tone: 'waiting' },
  ISSUED: { label: 'Đã phát hành', tone: 'good' },
  REJECTED: { label: 'Bị từ chối', tone: 'bad' },
  UNDELIVERED: { label: 'Chưa gửi được', tone: 'bad' },
  CANCELLED: { label: 'Đã hủy', tone: 'neutral' },
};

/** Bộ lọc của danh sách theo trạng thái của lõi: lỗi gồm cả bị từ chối và chưa gửi được. */
export const ISSUE_FILTER: readonly (MepOption & { value: EInvoiceStatus })[] = [
  { value: 'PENDING_ISSUE', label: 'Đang gửi phát hành' },
  { value: 'ISSUED', label: 'Đã phát hành' },
  { value: 'FAILED', label: 'Bị từ chối, chưa gửi được' },
];

export const isEInvoiceStatus = (value: string | undefined): value is EInvoiceStatus =>
  ISSUE_FILTER.some((option) => option.value === value);

/**
 * Lỗi mà lõi không nói rõ bị từ chối thì coi là chưa gửi được: có thể hệ thống hóa đơn đã nhận, nên không mời hủy hay lập hóa đơn mới.
 */
export function issueState(
  document: { einvoiceStatus: EInvoiceStatus | null; einvoiceFailure: EInvoiceFailure | null },
  cancelled: boolean,
): IssueState | null {
  if (cancelled) {
    return 'CANCELLED';
  }
  switch (document.einvoiceStatus) {
    case null:
      return null;
    case 'PENDING_ISSUE':
      return 'SENDING';
    case 'ISSUED':
      return 'ISSUED';
    default:
      return document.einvoiceFailure === 'REJECTED' ? 'REJECTED' : 'UNDELIVERED';
  }
}

/** Ký hiệu và số của hóa đơn điện tử: `1C26TMP 125`; chưa phát hành thì trống. */
export const einvoiceNumber = ({
  einvoiceSeries,
  einvoiceNo,
}: {
  einvoiceSeries: string | null;
  einvoiceNo: string | null;
}): string => [einvoiceSeries, einvoiceNo].filter((part) => part !== null).join(' ');

/** Bị từ chối thì lõi lập nội dung mới theo danh mục hiện nay; chưa gửi được thì gửi lại đúng nội dung cũ để không phát hành hai lần. */
export const reissueQuestion = (state: IssueState | null): Question => ({
  title: 'Gửi lại hóa đơn điện tử?',
  message:
    state === 'REJECTED'
      ? 'Hệ thống lấy lại thông tin người bán, người mua và mặt hàng ở danh mục hiện nay rồi gửi. Hãy sửa danh mục trước.'
      : 'Hệ thống gửi lại đúng nội dung đã gửi. Nếu nơi nhận đã phát hành rồi thì chỉ trả lại kết quả, không phát hành hai lần.',
  acceptLabel: 'Gửi lại',
});

/** Trang thêm tiêu đề và câu nói hậu quả của loại chứng từ. */
export const CANCEL_QUESTION = {
  acceptLabel: 'Hủy chứng từ',
  danger: true,
  comment: { label: 'Lý do hủy', required: true, minLength: 10 },
} as const;

/** Có thuế suất thì chỉ cần con số; không chịu thuế, không kê khai thì phải nói tên. */
export const vatText = ({ vatCategory, vatRate }: { vatCategory: VatCategory; vatRate: string }): string =>
  compare(vatRate, '0') > 0 ? `${formatQuantity(vatRate)}%` : VAT_CATEGORY[vatCategory];

/** Phần hóa đơn điện tử của hóa đơn bán và của chứng từ trả lại, giảm giá. */
export interface EInvoiceDocument {
  status: DocumentStatus;
  einvoiceStatus: EInvoiceStatus | null;
  einvoiceFailure: EInvoiceFailure | null;
  einvoiceSeries: string | null;
  einvoiceNo: string | null;
  einvoiceDate: string | null;
  einvoiceLookupCode: string | null;
  einvoiceError: string | null;
  cancellation: EInvoiceCancellationView | null;
}

/** Một câu nói hóa đơn điện tử đã tới đâu và người dùng làm gì tiếp (thiết kế C2 mục 6.2). */
@Component({
  selector: 'mep-einvoice-note',
  imports: [MepDate, MepRef],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @let document = of();
    @switch (state()) {
      @case ('SENDING') {
        <p class="mep-note" role="status">Đang gửi phát hành {{ noun() }}. Trang tự đổi khi có kết quả.</p>
      }
      @case ('ISSUED') {
        <p class="mep-note" role="status">
          Đã phát hành số {{ document.einvoiceNo }}, ký hiệu {{ document.einvoiceSeries }}, ngày
          <mep-date [value]="document.einvoiceDate" />.
          @if (document.einvoiceLookupCode !== null) {
            Mã tra cứu {{ document.einvoiceLookupCode }}.
          }
          @if (document.status === 'APPROVED') {
            Đang chờ ghi sổ.
          }
        </p>
      }
      @case ('REJECTED') {
        <p class="mep-note" role="alert">
          Bị từ chối: {{ document.einvoiceError }} Sửa thông tin sai ở danh mục rồi gửi lại, hoặc hủy để lập chứng từ
          khác.
        </p>
      }
      @case ('UNDELIVERED') {
        <p class="mep-note" role="alert">
          Chưa gửi được: {{ document.einvoiceError }} Có thể nơi nhận đã phát hành mà chưa báo lại, nên bấm gửi lại,
          <strong>không lập chứng từ mới</strong>.
        </p>
      }
      @case ('CANCELLED') {
        <p class="mep-note">
          Đã hủy <mep-date [value]="document.cancellation?.cancelledAt ?? null" mode="datetime" />, người hủy:
          <mep-ref kind="USER" [id]="document.cancellation?.cancelledBy" />. Lý do: {{ document.cancellation?.reason }}
        </p>
      }
    }
  `,
})
export class EInvoiceNote {
  readonly of = input.required<EInvoiceDocument>();
  /** `hóa đơn điện tử`, hoặc `hóa đơn điều chỉnh`. */
  readonly noun = input('hóa đơn điện tử');
  protected readonly state = computed(() => issueState(this.of(), this.of().cancellation !== null));
}

/** Các nút của việc phát hành: gửi lại khi lỗi, hủy khi bị từ chối, tải tệp khi đã phát hành. */
@Component({
  selector: 'mep-einvoice-actions',
  imports: [MepDownloadButton],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (canManage() && (state() === 'REJECTED' || state() === 'UNDELIVERED')) {
      <button type="button" class="mep-button" [disabled]="!ready()" (click)="reissue.emit()">Gửi lại</button>
    }
    @if (canManage() && state() === 'REJECTED') {
      <button type="button" class="mep-button mep-button-secondary" [disabled]="!ready()" (click)="cancelIssue.emit()">
        Hủy
      </button>
    }
    @if (state() === 'ISSUED') {
      <mep-download-button label="Tải XML" [load]="xml()" (failed)="failed.emit($event)" />
    }
  `,
  styles: `
    :host {
      display: contents;
    }
  `,
})
export class EInvoiceActions {
  readonly state = input.required<IssueState | null>();
  /** Người xem duyệt được loại chứng từ này. */
  readonly canManage = input(false);
  readonly ready = input(true);
  readonly xml = input.required<() => Observable<DownloadedFile>>();
  readonly reissue = output();
  readonly cancelIssue = output();
  readonly failed = output<unknown>();
}
