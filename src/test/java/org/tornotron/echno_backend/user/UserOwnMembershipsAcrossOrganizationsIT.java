package org.tornotron.echno_backend.user;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.aop.AopAutoConfiguration;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.tornotron.echno_backend.attendance.mapper.ShiftTimingMapperImpl;
import org.tornotron.echno_backend.common.identity.IdentityProvider;
import org.tornotron.echno_backend.common.identity.link.IdentityLinks;
import org.tornotron.echno_backend.common.identity.link.UserIdentityLookup;
import org.tornotron.echno_backend.common.mapper.AttachmentMapperImpl;
import org.tornotron.echno_backend.common.multitenancy.HibernateFilterConfig;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.multitenancy.TenantFilterBypassAspect;
import org.tornotron.echno_backend.common.multitenancy.TenantIsolationListenerRegistrar;
import org.tornotron.echno_backend.common.multitenancy.UnscopedAccessGuard;
import org.tornotron.echno_backend.common.service.AttachmentService;
import org.tornotron.echno_backend.common.service.FileStorageService;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.employee.dto.EmployeeDto;
import org.tornotron.echno_backend.employee.enums.EmployeeStatus;
import org.tornotron.echno_backend.employee.mapper.EmployeeMapperImpl;
import org.tornotron.echno_backend.modules.access.api.AccessRoleHolders;
import org.tornotron.echno_backend.organization.Organization;
import org.tornotron.echno_backend.organization.dto.OrganizationDto;
import org.tornotron.echno_backend.organization.mapper.OrganizationMapper;
import org.tornotron.echno_backend.support.AbstractIntegrationTest;
import org.tornotron.echno_backend.user.mapper.UserMapper;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * What a person who belongs to two organizations reads about themselves, against a real
 * CockroachDB with the tenant machinery switched on: the {@code orgFilter} aspect, the bypass
 * aspect and the fail-closed load listener.
 *
 * <p>The web app takes the caller's roles from their own employee records, picking the one of the
 * organization it is working in. Those records are fetched through the user, so with the request
 * scoped to one organization the load listener refused the record from the other, the request
 * failed, and the person had no roles in either organization (ClickUp 14zdkkvzh16). The
 * organization list had the narrower form of the same fault (#1112): scoped to one organization it
 * listed only that one, so there was nothing else to switch to.
 *
 * <p>The test methods run outside a test transaction, so each service call opens its own, the way a
 * request does, and the aspects decide the filter on entry exactly as they do in production.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({AopAutoConfiguration.class, HibernateFilterConfig.class, TenantFilterBypassAspect.class,
        TenantIsolationListenerRegistrar.class, UnscopedAccessGuard.class, SimpleMeterRegistry.class,
        UserService.class, EmployeeMapperImpl.class, AttachmentMapperImpl.class, ShiftTimingMapperImpl.class, org.tornotron.echno_backend.support.StaffReaderView.class})
class UserOwnMembershipsAcrossOrganizationsIT extends AbstractIntegrationTest {

    @Autowired
    private UserService userService;

    @PersistenceContext
    private EntityManager entityManager;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @MockitoBean
    private IdentityProvider identityProvider;
    @MockitoBean
    private IdentityLinks identityLinks;
    @MockitoBean
    private UserIdentityLookup userIdentityLookup;
    @MockitoBean
    private AttachmentService attachmentService;
    @MockitoBean
    private FileStorageService fileStorageService;
    @MockitoBean
    private UserMapper userMapper;
    @MockitoBean
    private OrganizationMapper organizationMapper;
    @MockitoBean
    private UserContextService userContextService;
    @MockitoBean
    private AccessRoleHolders accessRoleHolders;

    private Long orgAId;
    private Long orgBId;
    private Long userId;

    @BeforeEach
    void seed() {
        TenantContext.clear();
        TenantContext.declareUnscoped("seeding the test fixture");
        transactionTemplate.executeWithoutResult(status -> {
            Organization orgA = persistOrganization("Two Orgs A");
            Organization orgB = persistOrganization("Two Orgs B");
            User user = new User();
            user.setName("Consultant In Two Organizations");
            user.setEmail("two.orgs." + System.nanoTime() + "@example.test");
            entityManager.persist(user);
            persistEmployee(orgA, user);
            persistEmployee(orgB, user);
            entityManager.flush();
            orgAId = orgA.getId();
            orgBId = orgB.getId();
            userId = user.getId();
        });
        TenantContext.clear();

        when(organizationMapper.toDto(any())).thenAnswer(call -> organizationDto(call.getArgument(0), true));
        when(organizationMapper.toMembershipDto(any()))
                .thenAnswer(call -> organizationDto(call.getArgument(0), false));
    }

    @AfterEach
    void clearContext() {
        TenantContext.clear();
    }

    @Test
    void theirOwnEmployeeRecordsComeBackFromBothOrganizationsWhicheverOneIsCurrent() {
        for (Long current : List.of(orgAId, orgBId)) {
            TenantContext.clear();
            TenantContext.setCurrentOrgId(current);

            List<EmployeeDto> employees = userService.getEmployeesForUser(userId);

            assertThat(employees).as("scoped to organization %s", current)
                    .extracting(EmployeeDto::organizationId)
                    .containsExactlyInAnyOrder(orgAId, orgBId);
            assertThat(TenantContext.isBypassed()).as("the bypass ends with the call").isFalse();
        }
    }

    @Test
    void theirOwnEmployeeRecordsComeBackBeforeAnOrganizationIsChosen() {
        TenantContext.declareUnscoped("the caller named no organization yet");

        assertThat(userService.getEmployeesForUser(userId))
                .extracting(EmployeeDto::organizationId)
                .containsExactlyInAnyOrder(orgAId, orgBId);
    }

    @Test
    void theirOwnOrganizationListNamesBothAndOnlyTheCurrentOneCarriesItsRoster() {
        TenantContext.setCurrentOrgId(orgAId);

        List<OrganizationDto> organizations = userService.getOwnOrganizations(userId);

        assertThat(organizations).extracting(OrganizationDto::id).containsExactlyInAnyOrder(orgAId, orgBId);
        assertThat(organizations).filteredOn(org -> org.id().equals(orgAId))
                .singleElement().extracting(OrganizationDto::isActive).isEqualTo(true);
        assertThat(organizations).filteredOn(org -> org.id().equals(orgBId))
                .singleElement().extracting(OrganizationDto::isActive).isEqualTo(false);
    }

    @Test
    void anotherPersonsOrganizationListStaysWithinTheCurrentTenant() {
        // The admin branch of the endpoint reads someone else's list. That one stays scoped, so an
        // administrator of A never learns where else the person works.
        TenantContext.setCurrentOrgId(orgAId);

        assertThat(userService.getOrganizationsForCurrentUser(userId))
                .extracting(OrganizationDto::id)
                .containsExactly(orgAId);
    }

    @Test
    void theirOwnOrganizationPagesWalkBothInIdOrderWhicheverOneIsCurrent() {
        TenantContext.setCurrentOrgId(orgBId);

        Page<OrganizationDto> first = userService.getOwnOrganizations(userId, PageRequest.of(0, 1));
        Page<OrganizationDto> second = userService.getOwnOrganizations(userId, PageRequest.of(1, 1));

        assertThat(first.getTotalElements()).isEqualTo(2);
        assertThat(first.getContent()).extracting(OrganizationDto::id)
                .containsExactly(Math.min(orgAId, orgBId));
        assertThat(second.getContent()).extracting(OrganizationDto::id)
                .containsExactly(Math.max(orgAId, orgBId));
        assertThat(List.of(first.getContent().getFirst(), second.getContent().getFirst()))
                .allSatisfy(org -> assertThat(org.isActive()).isEqualTo(org.id().equals(orgBId)));
        assertThat(TenantContext.isBypassed()).as("the bypass ends with the call").isFalse();
    }

    @Test
    void anotherPersonsOrganizationPageStaysWithinTheCurrentTenant() {
        TenantContext.setCurrentOrgId(orgAId);

        Page<OrganizationDto> page = userService.getOrganizationsForCurrentUser(userId, PageRequest.of(0, 10));

        assertThat(page.getTotalElements()).isEqualTo(1);
        assertThat(page.getContent()).extracting(OrganizationDto::id).containsExactly(orgAId);
    }

    /** Marks the full mapping with isActive true and the membership one with false, to tell them apart. */
    private static OrganizationDto organizationDto(Organization organization, boolean full) {
        OrganizationDto dto = OrganizationDto.builder()
                .id(organization.getId())
                .organizationName(organization.getOrganizationName())
                .isActive(full)
                .build();
        return dto;
    }

    private Organization persistOrganization(String name) {
        Organization org = new Organization();
        org.setOrganizationName(name);
        org.setOrganizationAddress(name + " address");
        org.setOrganizationEmail(name.replace(" ", "").toLowerCase() + System.nanoTime() + "@example.test");
        org.setOrganizationPhone("0000000000");
        entityManager.persist(org);
        return org;
    }

    private void persistEmployee(Organization organization, User user) {
        Employee employee = new Employee();
        employee.setOrganization(organization);
        employee.setUser(user);
        employee.setEmployeeName(user.getName());
        employee.setEmailAddress(user.getEmail());
        employee.setGender("unspecified");
        employee.setPhoneNumber("0000000000");
        employee.setStatus(EmployeeStatus.active);
        employee.setDateOfBirth(LocalDateTime.of(1990, 1, 1, 0, 0));
        entityManager.persist(employee);
    }
}
