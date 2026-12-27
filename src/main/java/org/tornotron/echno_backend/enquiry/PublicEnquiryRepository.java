package org.tornotron.echno_backend.enquiry;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface PublicEnquiryRepository extends JpaRepository<PublicEnquiry, UUID> {
}
