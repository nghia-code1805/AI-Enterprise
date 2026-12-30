import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import type { DocumentStatus } from '@shared/document';
import { MepDocumentStatus } from '../document-status/mep-document-status';
import { MepDocumentLink } from './mep-document-link';

/** Một chứng từ trong chuỗi mua, bán. `canOpen` là `false` khi người xem không có quyền mở loại đó: chỉ hiện số. */
export interface MepRelatedDocument {
  type: string;
  id: string;
  canOpen: boolean;
  status?: DocumentStatus;
}

/** Khối "Chứng từ liên quan" của một trang chứng từ, theo chiều đi của hàng (thiết kế C2 mục 6.3). Không có gì thì không hiện. */
@Component({
  selector: 'mep-related-documents',
  imports: [MepDocumentLink, MepDocumentStatus],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (documents().length > 0) {
      <h2>Chứng từ liên quan</h2>
      <ul class="mep-row-list" data-testid="related">
        @for (item of documents(); track item.id) {
          <li>
            <mep-document-link [type]="item.type" [id]="item.id" [canOpen]="item.canOpen" [status]="item.status" />
            @if (item.status !== undefined) {
              <mep-document-status [status]="item.status" />
            }
          </li>
        }
      </ul>
    }
  `,
})
export class MepRelatedDocuments {
  readonly documents = input.required<readonly MepRelatedDocument[]>();
}
