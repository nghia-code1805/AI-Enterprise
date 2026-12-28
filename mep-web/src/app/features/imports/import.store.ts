import { DestroyRef, inject, Injectable, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ApiClient, DownloadedFile, OperationData } from '@api/api-client';
import type {
  ImportBatchStatus,
  ImportBatchView,
  ImportFormat,
  ImportIssueView,
  ImportKindView,
  PageResultImportBatchView,
  PageResultImportIssueView,
} from '@api/generated';
import { ApiError, ErrorPresenter, policyKindFor } from '@core/errors';
import { withIdempotencyKey } from '@core/http';
import { MfaGate, SessionStore } from '@core/session';
import { toListParams, toStoreError, withPagedList, withRecord } from '@core/state';
import { signalStore } from '@ngrx/signals';
import { Notifier } from '@shared/notify/notifier';
import type { MepTagView } from '@ui';
import { Observable, throwError } from 'rxjs';
import { importKindInfo } from './import-kinds';

/** Bằng giới hạn của lõi (`mep.imports.max-bytes`); lõi vẫn kiểm. */
export const MAX_FILE_BYTES = 10 * 1024 * 1024;

const DUPLICATE_FILE = 'MEP-PLT-IMPORT-DUPLICATE-FILE';

const CONTENT_TYPES: Readonly<Record<ImportFormat, string>> = {
  XLSX: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
  CSV: 'text/csv',
};

export const BATCH_STATUS: Readonly<Record<ImportBatchStatus, MepTagView>> = {
  STAGED: { label: 'Chưa ghi', tone: 'waiting' },
  COMMITTED: { label: 'Đã ghi', tone: 'good' },
  CANCELLED: { label: 'Đã hủy', tone: 'neutral' },
};

export function isBatchStatus(value: unknown): value is ImportBatchStatus {
  return typeof value === 'string' && Object.hasOwn(BATCH_STATUS, value);
}

export interface BatchFilter {
  kind?: string;
  status?: ImportBatchStatus;
}

/** Các lần nhập mà người xem được thấy, mới nhất trước. */
export const ImportBatchListStore = signalStore(
  withPagedList<ImportBatchView, BatchFilter>(() => {
    const api = inject(ApiClient);
    return {
      defaultSort: 'createdAt,desc',
      url: {
        filterKeys: ['kind', 'status'],
        sorts: ['createdAt', 'status'],
        readFilter: ({ kind, status }) => ({
          ...(kind === undefined ? {} : { kind }),
          ...(isBatchStatus(status) ? { status } : {}),
        }),
      },
      load: (query) =>
        api.get<OperationData, { 200: PageResultImportBatchView }>({
          url: '/api/import-batches',
          query: toListParams(query),
        }),
    };
  }),
);

export type BatchAction = 'commit' | 'cancel';

const ACTIONS = {
  commit: { url: '/api/import-batches/{id}/commit' },
  cancel: { url: '/api/import-batches/{id}/cancel' },
} as const satisfies Record<BatchAction, { url: string }>;

/** Một lần nhập đang mở. */
export const ImportBatchStore = signalStore(
  withRecord<ImportBatchView, never, BatchAction, never>(() => {
    const api = inject(ApiClient);
    return {
      load: (id) =>
        api.getWithETag<OperationData, { 200: ImportBatchView }>({ url: '/api/import-batches/{id}', path: { id } }),
      save: () => throwError(() => new Error('Lần nhập không sửa được, phải sửa trong tệp rồi nạp lại.')),
      transition: (id, action, ifMatch, key) =>
        api.postWithETag<OperationData, { 200: ImportBatchView }>(
          { ...ACTIONS[action], path: { id } },
          { context: withIdempotencyKey(key), ...(ifMatch === null ? {} : { ifMatch }) },
        ),
    };
  }),
);

/** Lần nhập mà bảng lỗi đang xem. */
@Injectable()
export class IssueOwner {
  readonly batchId = signal('');
}

/** Lỗi từng dòng của `IssueOwner.batchId`, theo thứ tự trong tệp. */
export const ImportIssueStore = signalStore(
  withPagedList<ImportIssueView, object>(() => {
    const api = inject(ApiClient);
    const owner = inject(IssueOwner);
    return {
      defaultSize: 50,
      load: ({ page, size }) =>
        api.get<OperationData, { 200: PageResultImportIssueView }>({
          url: '/api/import-batches/{id}/issues',
          path: { id: owner.batchId() },
          query: { page, size },
        }),
    };
  }),
);

/** Các loại tệp người đang đăng nhập nhập được. Cấp ở component của trang. */
@Injectable()
export class ImportKinds {
  private readonly api = inject(ApiClient);
  private readonly destroyRef = inject(DestroyRef);
  private readonly session = inject(SessionStore);
  private readonly gate = inject(MfaGate);

  /** `null` khi chưa tải xong. */
  readonly list = signal<readonly ImportKindView[] | null>(null);
  readonly error = signal<string | null>(null);

  constructor() {
    this.load();
  }

  load(): void {
    this.error.set(null);
    this.api
      .get<OperationData, { 200: ImportKindView[] }>({ url: '/api/import-kinds' })
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (kinds) => this.list.set(kinds),
        error: (failure: unknown) => this.error.set(toStoreError(failure).detail),
      });
  }

  find(kind: string): ImportKindView | undefined {
    return this.list()?.find((item) => item.kind === kind);
  }

  /** Tên gọi; chưa biết tên thì là mã. */
  label(kind: string): string {
    return this.find(kind)?.displayName ?? kind;
  }

  /** Hỏi xác thực hai lớp trước nếu loại này cần. `false` là chưa làm tiếp được. */
  async ensureAccess(kind: string): Promise<boolean> {
    const needed = this.session.me()?.mfa?.permissions ?? [];
    const permission = importKindInfo(kind).permissions.find((code) => needed.includes(code));
    return permission === undefined || (await this.gate.ensure(permission));
  }

  template(kind: string, format: ImportFormat): Observable<DownloadedFile> {
    return this.api.download({
      url: '/api/import-templates/{kind}',
      path: { kind },
      query: { format: format.toLowerCase() },
    });
  }

  errorFile(batchId: string): Observable<DownloadedFile> {
    return this.api.download({ url: '/api/import-batches/{id}/errors', path: { id: batchId } });
  }
}

function formatOf(fileName: string): ImportFormat | null {
  const name = fileName.toLowerCase();
  return name.endsWith('.xlsx') ? 'XLSX' : name.endsWith('.csv') ? 'CSV' : null;
}

/** Vì sao chưa gửi được tệp này, xét ngay ở trình duyệt; `null` là gửi được. */
function rejection(file: File): string | null {
  if (formatOf(file.name) === null) {
    return file.name.toLowerCase().endsWith('.xls')
      ? 'Tệp .xls là dạng cũ của Excel. Hãy mở tệp, chọn Lưu thành, chọn dạng .xlsx rồi nạp lại.'
      : 'Chỉ nhận tệp Excel (.xlsx) hoặc CSV (.csv).';
  }
  return file.size > MAX_FILE_BYTES ? 'Tệp lớn hơn 10 MB. Hãy chia thành nhiều tệp nhỏ hơn.' : null;
}

/**
 * Nạp một tệp vào vùng tạm. Lõi nhận ra tệp trùng theo nội dung chứ không theo khóa của lần gửi (ADR 0030): mạng đứt giữa chừng thì
 * gửi lại chính tệp đó, đã tới nơi từ lần trước thì trang mở đúng lần nhập ấy.
 */
@Injectable()
export class ImportUpload {
  private readonly api = inject(ApiClient);
  private readonly presenter = inject(ErrorPresenter);
  private readonly notifier = inject(Notifier);
  private readonly destroyRef = inject(DestroyRef);

  readonly busy = signal(false);
  /** Vì sao tệp vừa chọn không nạp được. */
  readonly problem = signal<ApiError | string | null>(null);

  async send(kind: string, file: File, done: (batchId: string) => void): Promise<void> {
    if (this.busy()) {
      return;
    }
    const rejected = rejection(file);
    this.problem.set(rejected);
    if (rejected !== null) {
      return;
    }
    this.busy.set(true);
    let content: ArrayBuffer;
    try {
      // Đọc hẳn vào bộ nhớ trước: gửi thẳng tệp mà người dùng vừa lưu lại từ Excel thì trình duyệt báo như mất mạng.
      content = await file.arrayBuffer();
    } catch {
      this.busy.set(false);
      this.problem.set('Không đọc được tệp. Có thể tệp vừa bị sửa hoặc đang bị khóa: hãy lưu, đóng tệp rồi chọn lại.');
      return;
    }
    this.post(kind, file.name, content, done);
  }

  private post(kind: string, fileName: string, content: ArrayBuffer, done: (batchId: string) => void): void {
    this.busy.set(true);
    this.problem.set(null);
    this.api
      .upload<OperationData, { 201: ImportBatchView }>(
        { url: '/api/import-batches', query: { kind, fileName } },
        content,
        CONTENT_TYPES[formatOf(fileName) ?? 'CSV'],
      )
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: ({ id }) => {
          this.busy.set(false);
          done(id);
        },
        error: (failure: unknown) => {
          this.busy.set(false);
          const error = toStoreError(failure);
          const existing = error.errors.find(({ field }) => field === 'existingBatchId')?.message;
          if (error.code === DUPLICATE_FILE && existing !== undefined) {
            this.notifier.info({ title: 'Tệp này đã được nạp trước đó', detail: 'Đây là lần nhập của tệp đó.' });
            done(existing);
          } else if (error.status < 500 && policyKindFor(error) === 'show-detail') {
            this.problem.set(error);
          } else {
            this.presenter.present(error, { retry: () => this.post(kind, fileName, content, done) });
          }
        },
      });
  }
}
