/**
 * Kết chuyển xác định kết quả kinh doanh cuối tháng ACC-CLOSE (ADR 0042): chứng từ {@code CLOSING_RUN} do người dùng lập cho một tháng,
 * hệ thống tính dòng từ số dư sổ cái cuối tháng, duyệt đủ cấp thì ghi bút toán nguồn {@code CLOSING}: 521 sang doanh thu, doanh thu và
 * chi phí sang 911, 911 sang 4212. Một tháng có thể có nhiều chứng từ (chứng từ bổ sung kết chuyển phần ghi thêm), mỗi lần một chứng
 * từ đang làm; chống kết chuyển hai lần bằng cách so lại số dư lúc trình và duyệt. Khóa kỳ bị chặn khi còn số dư chưa kết chuyển.
 */
@NullMarked
package vn.mep.accounting.internal.closing;

import org.jspecify.annotations.NullMarked;
