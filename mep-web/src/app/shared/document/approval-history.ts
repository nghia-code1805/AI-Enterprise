/**
 * Quyết định ghi ở một bước của luồng duyệt: gửi duyệt, duyệt, hoặc trả về Nháp để sửa.
 * Chưa chốt cuối cùng: tập giá trị thật là các hành động của `plt.document_event` (ADR 0022).
 */
export type ApprovalDecision = 'SUBMITTED' | 'APPROVED' | 'RETURNED';

/**
 * Một dòng lịch sử duyệt của chứng từ: "mỗi lần duyệt ghi người, thời điểm, quyết định và ý kiến" (mục 10.4 của
 * đặc tả, `plt.document_event`).
 *
 * Bản chép tay, tạm thời (quyết định 8 của ADR 0018): chưa có endpoint lịch sử duyệt nên chưa có kiểu sinh ra.
 * Hình dạng chọn theo mục 10.4 và có thể đổi khi GĐ 0 làm bảng luồng duyệt; khi đó thay bằng kiểu sinh ra và thêm
 * test gán được.
 */
export interface ApprovalHistoryEntry {
  /** Mã dòng lịch sử (UUID). */
  id: string;
  /** Cấp duyệt (từ 1); lần gửi duyệt và trả về ghi cấp đang xét. */
  step: number;
  /** Người thực hiện (UUID). */
  actorId: string;
  /** Tên hiển thị của người thực hiện; `null` khi lõi không tra được. */
  actorName: string | null;
  /** Thời điểm quyết định, ISO-8601 có múi giờ (chuỗi, không ép sang `Date` khi chưa cần hiển thị). */
  decidedAt: string;
  decision: ApprovalDecision;
  /** Ý kiến người duyệt; `null` khi không có. */
  comment: string | null;
}
