package org.tornotron.echno_backend.labour;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.tornotron.echno_backend.labour.mapper.LabourMapper;
import org.tornotron.echno_backend.common.exception.DuplicateResourceException;
import org.tornotron.echno_backend.common.exception.ResourceNotFoundException;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.multitenancy.TenantEntityHelper;
import org.tornotron.echno_backend.labour.dto.LabourCreationDto;
import org.tornotron.echno_backend.labour.dto.LabourDto;
import org.tornotron.echno_backend.labour.dto.LabourSimpleDto;
import org.tornotron.echno_backend.labour.dto.LabourUpdateDto;
import org.tornotron.echno_backend.labour.enums.EmploymentType;
import org.tornotron.echno_backend.labour.enums.SkillLevel;
import org.tornotron.echno_backend.labour.enums.Status;
import org.tornotron.echno_backend.organization.Organization;
import org.tornotron.echno_backend.project.ProjectRepository;

/**
 * CRUD for on-site labour records, scoped to the current organization.
 *
 * <p>Creating or updating a worker resolves and attaches the current project as their active
 * assignment. Updates are partial: only the fields supplied on the update DTO are applied.
 * Lookups are constrained to the caller's organization.
 */
@Service
public class LabourService {

    /**
     * Stands in for "this worker does not exist yet" in the duplicate checks below, which all
     * exclude one id so an update that resends a worker's own details does not clash with
     * itself. On a create there is no id to exclude, and no row can carry a negative one.
     */
    private static final long NO_EXISTING_WORKER = -1L;

    private final LabourRepository labourRepository;
    private final TenantEntityHelper tenantEntityHelper;
    private final ProjectRepository projectRepository;
    private final LabourMapper labourMapper;

    public LabourService(LabourRepository labourRepository, TenantEntityHelper tenantEntityHelper, ProjectRepository projectRepository, LabourMapper labourMapper) {
        this.labourRepository = labourRepository;
        this.tenantEntityHelper = tenantEntityHelper;
        this.projectRepository = projectRepository;
        this.labourMapper = labourMapper;
    }

    /**
     * Creates a labour record and assigns it to the given current project.
     *
     * @param labourCreationDto The worker's identity, contact, employment, and pay details, plus the current project ID.
     * <p>The worker's email, phone number and bank account number are each checked against the
     * rest of this organization first, which is the scope the constraints behind them enforce.
     * The same person on another contractor's books is not a clash and is accepted.
     *
     * @return The created labour as a simple DTO.
     * @throws ResourceNotFoundException if the referenced current project cannot be found in the organization.
     * @throws DuplicateResourceException if another worker in this organization already holds one
     *         of those three details.
     */
    @Transactional
    public LabourSimpleDto createLabour(LabourCreationDto labourCreationDto) {
        Organization org = tenantEntityHelper.resolveCurrentOrganization();
        requireContactDetailsFree(org.getId(), NO_EXISTING_WORKER,
                labourCreationDto.email(),
                labourCreationDto.phoneNumber(),
                labourCreationDto.bankAccountNumber());
        Labour labour = new Labour();
        labour.setLabourID(labourCreationDto.labourID());
        labour.setOrganization(org);
        labour.setFullName(labourCreationDto.fullName());
        labour.setEmail(labourCreationDto.email());
        labour.setAddress(labourCreationDto.address());
        labour.setPhoneNumber(labourCreationDto.phoneNumber());
        labour.setEmergencyContactName(labourCreationDto.emergencyContactName());
        labour.setEmergencyContactNumber(labourCreationDto.emergencyContactPhone());
        labour.setSpecialization(labourCreationDto.specialization());
        labour.setEmploymentType(EmploymentType.valueOf(labourCreationDto.employmentType()));
        labour.setSkillLevel(SkillLevel.valueOf(labourCreationDto.skillLevel()));
        labour.setStatus(Status.valueOf(labourCreationDto.status()));
        labour.setJoiningDate(labourCreationDto.joiningDate());
        labour.setCurrentProject(projectRepository.findByIdAndOrganization_Id(labourCreationDto.currentProjectId(), org.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Project with ID " + labourCreationDto.currentProjectId() + " was not found in this organization")));

        labour.setDailyRate(labourCreationDto.dailyRate());
        labour.setOverTimeRate(labourCreationDto.overTimeRate());
        labour.setBankAccountNumber(labourCreationDto.bankAccountNumber());
        labour.setBankName(labourCreationDto.bankName());
        labour.setIfscCode(labourCreationDto.ifscCode());
        labour.setAdditionalNotes(labourCreationDto.additionalNotes());
        return labourMapper.toSimpleDto(labourRepository.save(labour));
    }

    /**
     * Returns a page of labour records ordered by ID.
     *
     * @param pageNo The zero-based page index.
     * @param pageSize The number of records per page.
     * @return A page of labour DTOs sorted ascending by ID.
     */
    @Transactional(readOnly = true)
    public Page<LabourDto> getAllLabours(int pageNo, int pageSize) {
        Pageable pageable = PageRequest.of(pageNo, pageSize, Sort.by(Sort.Direction.ASC, "id"));
        return labourRepository.findAll(pageable)
                .map(labourMapper::toDto);
    }

    /**
     * Retrieves a single labour record by its ID within the current organization.
     *
     * @param id The ID of the labour record to retrieve.
     * @return The labour DTO.
     * @throws ResourceNotFoundException if no labour record with the given ID exists in the organization.
     */
    @Transactional(readOnly = true)
    public LabourDto getALabour(Long id) {
        return labourRepository.findByIdAndOrganization_Id(id, TenantContext.getCurrentOrgId())
                .map(labourMapper::toDto).
                orElseThrow(() -> new ResourceNotFoundException("Labour with ID " + id + " was not found in this organization"));
    }

    /**
     * Applies a partial update to a labour record, changing only the fields present in the DTO.
     *
     * <p>If a new current project ID is supplied, it is resolved within the organization and set
     * as the worker's assignment.
     *
     * @param updates The fields to change; null fields are left untouched.
     * @param id The ID of the labour record to update.
     * @throws ResourceNotFoundException if the labour record or a referenced new current project cannot be found in the organization.
     */
    @Transactional
    public void partialUpdateALabour(LabourUpdateDto updates, Long id) {
        Organization org = tenantEntityHelper.resolveCurrentOrganization();
        Labour labour = labourRepository.findByIdAndOrganization_Id(id, org.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Labour with ID " + id + " was not found in this organization"));
        applyUpdates(updates, labour, org);
        labourRepository.save(labour);
    }

    private void applyUpdates(LabourUpdateDto updates, Labour labour, Organization org) {
        requireContactDetailsFree(org.getId(), labour.getId(),
                updates.email(), updates.phoneNumber(), updates.bankAccountNumber());
        if (updates.labourID() != null) labour.setLabourID(updates.labourID());
        if (updates.fullName() != null) labour.setFullName(updates.fullName());
        if (updates.email() != null) labour.setEmail(updates.email());
        if (updates.address() != null) labour.setAddress(updates.address());
        if (updates.phoneNumber() != null) labour.setPhoneNumber(updates.phoneNumber());
        if (updates.emergencyContactName() != null) labour.setEmergencyContactName(updates.emergencyContactName());
        if (updates.emergencyContactPhone() != null) labour.setEmergencyContactNumber(updates.emergencyContactPhone());
        if (updates.specialization() != null) labour.setSpecialization(updates.specialization());
        if (updates.employmentType() != null) labour.setEmploymentType(updates.employmentType());
        if (updates.skillLevel() != null) labour.setSkillLevel(updates.skillLevel());
        if (updates.status() != null) labour.setStatus(updates.status());
        if (updates.joiningDate() != null) labour.setJoiningDate(updates.joiningDate());
        if (updates.dailyRate() != null) labour.setDailyRate(updates.dailyRate());
        if (updates.overTimeRate() != null) labour.setOverTimeRate(updates.overTimeRate());
        if (updates.bankAccountNumber() != null) labour.setBankAccountNumber(updates.bankAccountNumber());
        if (updates.bankName() != null) labour.setBankName(updates.bankName());
        if (updates.ifscCode() != null) labour.setIfscCode(updates.ifscCode());
        if (updates.additionalNotes() != null) labour.setAdditionalNotes(updates.additionalNotes());
        if (updates.currentProjectId() != null) {
            Long projectId = updates.currentProjectId();
            labour.setCurrentProject(projectRepository.findByIdAndOrganization_Id(projectId, org.getId())
                    .orElseThrow(() -> new ResourceNotFoundException("Project with ID " + projectId + " was not found in this organization")));
        }
    }

    /**
     * Refuses a worker whose email, phone number or bank account number is already held by
     * another worker in the same organization.
     *
     * <p>Until migration 076 these three were reserved across every organization at once, and
     * nothing here checked them, so a contractor registering a worker another contractor had
     * already registered was turned away by a constraint over rows they cannot see. The
     * constraints are now per organization, and this says so before the insert reaches them, so
     * the caller is told which detail clashed rather than being handed a bare integrity
     * violation. Both answer 409, so no caller sees a different status than before.
     *
     * <p>A null or blank value is not a duplicate of anything: all three columns are free to be
     * absent, and on an update a null means the field was not supplied at all.
     *
     * @param organizationId The organization to look within.
     * @param excludedId     The worker being updated, so their own details do not clash with
     *                       themselves, or {@link #NO_EXISTING_WORKER} on a create.
     */
    private void requireContactDetailsFree(Long organizationId, Long excludedId,
                                           String email, String phoneNumber, String bankAccountNumber) {
        long selfId = (excludedId == null) ? NO_EXISTING_WORKER : excludedId;
        if (isPresent(email)
                && labourRepository.existsByEmailAndOrganization_IdAndIdNot(email, organizationId, selfId)) {
            throw new DuplicateResourceException("A worker with email " + email + " is already registered in this organization");
        }
        if (isPresent(phoneNumber)
                && labourRepository.existsByPhoneNumberAndOrganization_IdAndIdNot(phoneNumber, organizationId, selfId)) {
            throw new DuplicateResourceException("A worker with phone number " + phoneNumber + " is already registered in this organization");
        }
        if (isPresent(bankAccountNumber)
                && labourRepository.existsByBankAccountNumberAndOrganization_IdAndIdNot(bankAccountNumber, organizationId, selfId)) {
            throw new DuplicateResourceException("A worker with bank account number " + bankAccountNumber + " is already registered in this organization");
        }
    }

    private static boolean isPresent(String value) {
        return value != null && !value.isBlank();
    }

    /**
     * Deletes a labour record within the current organization.
     *
     * @param id The ID of the labour record to delete.
     * @throws ResourceNotFoundException if no labour record with the given ID exists in the organization.
     */
    @Transactional
    public void deleteALabour(Long id) {
        Labour labour = labourRepository.findByIdAndOrganization_Id(id, TenantContext.getCurrentOrgId())
                .orElseThrow(() -> new ResourceNotFoundException("Labour with ID " + id + " was not found in this organization"));
        labourRepository.delete(labour);
    }

}
