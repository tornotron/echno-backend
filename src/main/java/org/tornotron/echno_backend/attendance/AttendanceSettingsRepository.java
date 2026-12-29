package org.tornotron.echno_backend.attendance;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

public interface AttendanceSettingsRepository extends JpaRepository<AttendanceSettings, Long> {

    Optional<AttendanceSettings> findByOrganizationIdAndProjectIdIsNullAndIsActiveTrue(Long organizationId);

    /** Whether the organization has attendance settings of any kind, its own or a project's, active or not. */
    boolean existsByOrganizationId(Long organizationId);

    Optional<AttendanceSettings> findByIdAndOrganization_Id(Long id, Long organizationId);

    Optional<AttendanceSettings> findByOrganizationIdAndProjectIdAndIsActiveTrue(Long organizationId, Long projectId);

    List<AttendanceSettings> findByOrganizationIdAndIsActiveTrue(Long organizationId);

    /**
     * Every organization, not switched off, that marks absences automatically: it has active
     * settings, its own or a project's, with {@code autoMarkAbsentEnabled} on. Read
     * across tenants on purpose, by the auto-absent sweep, to find which organizations to visit;
     * it reads ids and nothing else.
     */
    @Query("""
            SELECT DISTINCT s.organization.id FROM AttendanceSettings s
            WHERE s.isActive = true AND s.autoMarkAbsentEnabled = true
              AND (s.organization.isActive IS NULL OR s.organization.isActive = true)
            ORDER BY s.organization.id ASC
            """)
    List<Long> findOrganizationIdsWithAutoAbsentEnabled();
}
