package vn.mep.testsupport.sample;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Repository của {@link SampleVoucher}; chỉ dùng trong test. */
public interface SampleVoucherRepository extends JpaRepository<SampleVoucher, UUID> {

    /**
     * Nạp chứng từ để <b>sửa dòng</b> của nó: khóa {@code PESSIMISTIC_FORCE_INCREMENT} khóa dòng gốc và tăng {@code version}
     * ngay lúc nạp (xem Javadoc của {@code DocumentEntity}). Nhờ vậy {@code ETag} của chứng từ đổi khi một dòng đổi, và hai
     * lần sửa dòng đồng thời của cùng chứng từ xếp hàng ở khóa này (người đến sau thấy {@code version} mới nên nhận 409 từ
     * {@code ETags.requireVersion}) thay vì cùng giữ khóa {@code share} của trigger chặn dòng rồi deadlock {@code 40P01}.
     * Phải gọi trong transaction.
     */
    @Lock(LockModeType.PESSIMISTIC_FORCE_INCREMENT)
    @Query("select v from SampleVoucher v where v.id = :id")
    Optional<SampleVoucher> findForLineEdit(@Param("id") UUID id);
}
