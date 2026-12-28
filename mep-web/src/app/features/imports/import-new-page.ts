import { ChangeDetectionStrategy, Component, computed, effect, inject, input, untracked } from '@angular/core';
import { Router } from '@angular/router';
import { ErrorPresenter, isApiError } from '@core/errors';
import { formatQuantity } from '@shared/format';
import { MepDownloadButton, MepFileDrop, MepPageHeader, MepProblemNote } from '@ui';
import { importKindInfo } from './import-kinds';
import { ImportKinds, ImportUpload } from './import.store';

/** Hai bước đầu của một lần nhập: tải mẫu, chọn tệp. Nạp xong thì sang trang của lần nhập. */
@Component({
  selector: 'mep-import-new-page',
  imports: [MepDownloadButton, MepFileDrop, MepPageHeader, MepProblemNote],
  providers: [ImportKinds, ImportUpload],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header [title]="title()" backLink="/imports" backLabel="Nhập từ tệp">
      @if (info().note; as note) {
        <p class="mep-note">{{ note }}</p>
      }
    </mep-page-header>
    @if (detail(); as kind) {
      <h2>1. Tải mẫu</h2>
      <p>Điền dữ liệu vào mẫu, giữ nguyên dòng tiêu đề.</p>
      <div class="mep-form-actions">
        <mep-download-button label="Mẫu Excel" [load]="excel" (failed)="presenter.present($event)" />
        <mep-download-button label="Mẫu CSV" [load]="csv" (failed)="presenter.present($event)" />
      </div>
      <details>
        <summary>Các cột của mẫu</summary>
        <div class="mep-import-columns">
          <table>
            <thead>
              <tr>
                <th scope="col">Cột</th>
                <th scope="col">Bắt buộc</th>
                <th scope="col">Nội dung</th>
                <th scope="col">Ví dụ</th>
              </tr>
            </thead>
            <tbody>
              @for (column of kind.columns; track column.name) {
                <tr>
                  <th scope="row">{{ column.name }}</th>
                  <td>{{ column.required ? 'Có' : '' }}</td>
                  <td>{{ column.description }}</td>
                  <td>{{ column.example }}</td>
                </tr>
              }
            </tbody>
          </table>
        </div>
      </details>
      <h2>2. Chọn tệp</h2>
      <mep-file-drop
        accept=".xlsx,.csv"
        busyLabel="Đang tải lên và kiểm tra từng dòng…"
        [hint]="'Tệp .xlsx hoặc .csv, tối đa ' + maxRows() + ' dòng, 10 MB'"
        [busy]="upload.busy()"
        (picked)="send($event)"
      />
      <mep-problem-note [error]="refusal()" />
      @if (rejected(); as text) {
        <p class="mep-note" role="alert">{{ text }}</p>
      }
    } @else if (kinds.error(); as text) {
      <p role="alert">
        Không tải được thông tin của loại tệp này. {{ text }}
        <button type="button" class="mep-link-button" (click)="kinds.load()">Thử lại</button>
      </p>
    } @else if (kinds.list() === null) {
      <p role="status">Đang tải…</p>
    } @else {
      <p>Không có loại dữ liệu này, hoặc bạn không có quyền tạo nó.</p>
    }
  `,
  styles: `
    summary {
      margin: 0.75rem 0;
      color: var(--p-primary-color, #1d4ed8);
      cursor: pointer;
    }
    .mep-import-columns {
      overflow-x: auto;
    }
    table {
      border-collapse: collapse;
    }
    th,
    td {
      padding: 0.375rem 0.75rem;
      border-bottom: 1px solid var(--p-content-border-color, #e2e8f0);
      text-align: left;
      vertical-align: top;
    }
    tbody th {
      font-weight: 500;
      white-space: nowrap;
    }
  `,
})
export class ImportNewPage {
  /** Từ đường dẫn `:kind`. */
  readonly kind = input.required<string>();

  protected readonly kinds = inject(ImportKinds);
  protected readonly upload = inject(ImportUpload);
  protected readonly presenter = inject(ErrorPresenter);
  private readonly router = inject(Router);

  protected readonly detail = computed(() => this.kinds.find(this.kind()));
  protected readonly info = computed(() => importKindInfo(this.kind()));
  protected readonly title = computed(() => {
    const detail = this.detail();
    return detail === undefined ? 'Nhập từ tệp' : `Nhập từ tệp: ${detail.displayName}`;
  });
  protected readonly maxRows = computed(() => formatQuantity(String(this.detail()?.maxRows ?? 0)));
  protected readonly refusal = computed(() => {
    const problem = this.upload.problem();
    return isApiError(problem) ? problem : null;
  });
  protected readonly rejected = computed(() => {
    const problem = this.upload.problem();
    return typeof problem === 'string' ? problem : null;
  });

  protected readonly excel = () => this.kinds.template(this.kind(), 'XLSX');
  protected readonly csv = () => this.kinds.template(this.kind(), 'CSV');

  constructor() {
    // Hỏi hai lớp ngay khi mở: xác thực thì rời trang, tệp đã chọn sẽ mất.
    effect(() => {
      if (this.detail() !== undefined) {
        untracked(() => void this.kinds.ensureAccess(this.kind()));
      }
    });
  }

  protected async send(file: File): Promise<void> {
    const kind = this.kind();
    if (await this.kinds.ensureAccess(kind)) {
      await this.upload.send(kind, file, (id) => {
        // Thay địa chỉ: bấm Lùi từ trang kết quả thì về danh sách, không về ô chọn tệp trống.
        void this.router.navigate(['/imports', id], { replaceUrl: true });
      });
    }
  }
}
