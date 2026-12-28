import { computed } from '@angular/core';
import { signalStoreFeature, withComputed } from '@ngrx/signals';
import { DocumentStatus } from '@shared/document';
import { RecordConfig, RecordResult, RecordState, withRecord } from './with-record';

export { NothingToRetryError } from './with-record';

/** Ba thao tác chuyển trạng thái của `DocumentLifecycle` mà giao diện gọi (ghi sổ là việc của kế toán). */
export type DocumentTransition = 'submit' | 'approve' | 'returnToDraft';

/** Thân chứng từ cùng `ETag` nguyên dạng (`"3"`, có dấu nháy) của phản hồi. */
export type DocumentResult<T> = RecordResult<T>;

export type DocumentState<T> = RecordState<T>;

export type DocumentConfig<T, C, N = C> = RecordConfig<T, C, DocumentTransition, N>;

/**
 * `withRecord` cho chứng từ có vòng đời Nháp → Chờ duyệt → Đã duyệt → Đã ghi sổ: thêm bốn tín hiệu theo trạng thái. Cách tải, lưu,
 * chuyển trạng thái, xử lý xung đột và giữ bản đang sửa: xem `withRecord`.
 */
export function withDocument<T extends { id: string; status: DocumentStatus }, C = Partial<T>, N = C>(
  setup: () => DocumentConfig<T, C, N>,
) {
  return signalStoreFeature(
    withRecord<T, C, DocumentTransition, N>(setup),
    withComputed((store) => ({
      /** Chỉ chứng từ Nháp mới sửa được. */
      canEdit: computed(() => store.doc()?.status === 'DRAFT'),
      isPosted: computed(() => store.doc()?.status === 'POSTED'),
      /** Nên bật nút Lưu: Nháp, rảnh, không xung đột chờ tải lại. */
      canSave: computed(() => store.doc()?.status === 'DRAFT' && store.idle()),
      /** Nên bật các nút Gửi duyệt/Duyệt/Trả về: đã tải, rảnh, chưa ghi sổ, không xung đột chờ tải lại. */
      canTransition: computed(() => store.doc()?.status !== 'POSTED' && store.idle()),
    })),
  );
}
