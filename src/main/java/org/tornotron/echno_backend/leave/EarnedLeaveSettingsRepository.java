package org.tornotron.echno_backend.leave;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface EarnedLeaveSettingsRepository extends JpaRepository<EarnedLeaveSettings, UUID> {

    Optional<EarnedLeaveSettings> findByOrganizationId(Long organizationId);

    /** The organizations whose Earned Leave accrues by days worked, for the accrual job to visit. */
    @Query("SELECT s.organization.id FROM EarnedLeaveSettings s "
            + "WHERE s.accrualEnabled = true AND s.leavePolicy IS NOT NULL")
    List<Long> findOrganizationIdsWithAccrualEnabled();
}
