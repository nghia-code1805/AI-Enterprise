package vn.mep.testsupport.sample;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Repository của {@link SampleDocument}; chỉ dùng trong test. */
public interface SampleDocumentRepository extends JpaRepository<SampleDocument, UUID> {}
