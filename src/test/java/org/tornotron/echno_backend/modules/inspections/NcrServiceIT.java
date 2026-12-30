package org.tornotron.echno_backend.modules.inspections;

import org.tornotron.echno_backend.clientremark.service.ClientRemarkGate;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.mock;
import java.util.Optional;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.tornotron.echno_backend.common.service.CurrentEmployeeService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.Set;
import org.hibernate.Session;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.test.context.transaction.AfterTransaction;
import org.springframework.transaction.support.TransactionTemplate;
import org.tornotron.echno_backend.common.configuration.JpaAuditingConfig;
import org.tornotron.echno_backend.common.exception.InvalidRequestException;
import org.tornotron.echno_backend.common.exception.ResourceNotFoundException;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.multitenancy.TenantEntityHelper;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.common.documentnumber.DocumentNumberAllocator;
import org.tornotron.echno_backend.modules.access.api.ProjectReach;
import org.tornotron.echno_backend.modules.inspections.dtos.AssignNcrRequest;
import org.tornotron.echno_backend.modules.inspections.dtos.CreateInspectionRequest;
import org.tornotron.echno_backend.modules.inspections.dtos.CreateNcrRequest;
import org.tornotron.echno_backend.modules.inspections.dtos.InspectionDefectDto;
import org.tornotron.echno_backend.modules.inspections.dtos.InspectionDefectRequest;
import org.tornotron.echno_backend.modules.inspections.dtos.InspectionDto;
import org.tornotron.echno_backend.modules.inspections.dtos.InspectionListFilter;
import org.tornotron.echno_backend.modules.inspections.dtos.InspectionSummaryDto;
import org.tornotron.echno_backend.modules.inspections.dtos.InspectionStatsDto;
import org.tornotron.echno_backend.modules.inspections.dtos.NcrDto;
import org.tornotron.echno_backend.modules.inspections.dtos.NcrStatsDto;
import org.tornotron.echno_backend.modules.inspections.dtos.NcrStatsFilter;
import org.tornotron.echno_backend.modules.inspections.mapper.ChecklistTemplateMapperImpl;
import org.tornotron.echno_backend.modules.inspections.mapper.TradeMapperImpl;
import org.tornotron.echno_backend.modules.inspections.mapper.ElementTypeMapperImpl;
import org.tornotron.echno_backend.modules.inspections.mapper.InspectionMapperImpl;
import org.tornotron.echno_backend.modules.inspections.mapper.DefectPhotoAnnotationMapperImpl;
import org.tornotron.echno_backend.modules.inspections.mapper.NcrMapperImpl;
import org.tornotron.echno_backend.modules.inspections.service.ChecklistTemplateService;
import org.tornotron.echno_backend.modules.inspections.service.TradeService;
import org.tornotron.echno_backend.modules.inspections.service.ElementTypeService;
import org.tornotron.echno_backend.modules.inspections.service.DefectAnnotationService;
import org.tornotron.echno_backend.modules.inspections.service.InspectionService;
import org.tornotron.echno_backend.modules.inspections.events.InspectionEventRecorder;
import org.tornotron.echno_backend.modules.inspections.events.InspectionEventService;
import org.tornotron.echno_backend.modules.inspections.service.NcrService;
import org.tornotron.echno_backend.modules.inspections.service.ObservationService;
import org.tornotron.echno_backend.modules.inspections.mapper.ObservationMapperImpl;
import org.tornotron.echno_backend.organization.Organization;
import org.tornotron.echno_backend.project.Project;
import org.tornotron.echno_backend.project.spatial.SpatialNodeService;
import org.tornotron.echno_backend.support.AbstractIntegrationTest;
import org.tornotron.echno_backend.user.User;
import org.tornotron.echno_backend.user.UserContextService;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.tornotron.echno_backend.common.retry.TransactionRetryTemplate;
import org.tornotron.echno_backend.common.retry.TransactionalWorkRunner;
import org.tornotron.echno_backend.support.TestIdentities;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The non-conformance workflow against a real CockroachDB: the trail an NCR leaves
 * as it is raised, assigned, reported complete, re-inspected and closed, and the
 * moves it refuses. The refusals are the point of the entity: an NCR that could be
 * closed straight from open would make the closure trail a record of nothing.
 *
 * <p>The annotations and the {@code @Import} list repeat {@link InspectionServiceIT}
 * to the letter on purpose, so Spring's context cache serves all three inspection
 * test classes from one context. See that class for why that matters in a 1 GB test
 * JVM. Keep them in step when any one changes.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({ClientRemarkGate.class, InspectionService.class, SpatialNodeService.class, InspectionMapperImpl.class,
        ChecklistTemplateService.class, ChecklistTemplateMapperImpl.class,
        TradeService.class, TradeMapperImpl.class,
        ElementTypeService.class, ElementTypeMapperImpl.class,
        NcrService.class, NcrMapperImpl.class,
        ObservationService.class, ObservationMapperImpl.class,
        InspectionEventRecorder.class, InspectionEventService.class,
        DefectAnnotationService.class, DefectPhotoAnnotationMapperImpl.class,
        UserContextService.class,
        TenantEntityHelper.class, DocumentNumberAllocator.class,
        TransactionalWorkRunner.class, TransactionRetryTemplate.class, SimpleMeterRegistry.class,
        JpaAuditingConfig.class})
class NcrServiceIT extends AbstractIntegrationTest {

    @Autowired
    private NcrService service;

    @Autowired
    private InspectionService inspectionService;

    @PersistenceContext
    private EntityManager entityManager;

    @Autowired
    private PlatformTransactionManager txManager;

    private Long orgAId;
    private Long orgBId;
    private Long projectId;
    private Long foreignProjectId;
    private Long siteEngineerId;
    private Long qaLeadId;
    private Long foreignSiteEngineerId;

    @BeforeEach
    void seed() {
        TenantContext.clear();
        inCommittedTx(() -> {
            Organization orgA = persistOrganization("NCR Org A");
            Organization orgB = persistOrganization("NCR Org B");

            Project project = new Project();
            project.setProjectName("Tower B");
            project.setOrganization(orgA);
            entityManager.persist(project);

            Project foreignProject = new Project();
            foreignProject.setProjectName("Tower C");
            foreignProject.setOrganization(orgB);
            entityManager.persist(foreignProject);

            // Users with no employee record, seeded first so the two sequences no longer
            // run in lockstep. Without them a fresh database hands the same number out as
            // a user id and as an employee id, and a test that mixed the two up would pass
            // on the coincidence. This is the same confusion that shipped as a real defect
            // on the web side, so the ids are pushed apart deliberately.
            persistUser("kc-ncr-spare-1", "Spare One");
            persistUser("kc-ncr-spare-2", "Spare Two");
            persistUser("kc-ncr-spare-3", "Spare Three");

            Employee siteEngineer = persistEmployee(orgA, "kc-ncr-a", "Site Engineer A");
            Employee qaLead = persistEmployee(orgA, "kc-ncr-qa", "QA Lead A");
            Employee otherOrgEngineer = persistEmployee(orgB, "kc-ncr-b", "Site Engineer B");

            entityManager.flush();
            orgAId = orgA.getId();
            orgBId = orgB.getId();
            projectId = project.getId();
            foreignProjectId = foreignProject.getId();
            siteEngineerId = siteEngineer.getId();
            qaLeadId = qaLead.getId();
            foreignSiteEngineerId = otherOrgEngineer.getId();
        });
        TenantContext.setCurrentOrgId(orgAId);
    }

    /**
     * Resets the per-test session state while the test transaction is still open.
     * The database rows are removed separately by {@link #removeCommittedRows()},
     * once that transaction has gone.
     */
    @AfterEach
    void clearTenantState() {
        entityManager.unwrap(Session.class).disableFilter("orgFilter");
        TenantContext.clear();
        SecurityContextHolder.clearContext();
    }

    /**
     * Removes the rows the seed committed, after the test transaction has rolled
     * back rather than while it is still open.
     *
     * <p>{@code @AfterEach} runs inside the test transaction, so a delete issued
     * from there runs in a second, committed transaction while the first still
     * holds write intents on the same tables. CockroachDB may resolve that by
     * aborting the writer, or it may make the deleter wait for a transaction that
     * cannot commit until the delete returns. When it waits, the statement timeout
     * fires 30 seconds later and the test fails on cleanup with a query timeout and
     * no failed assertion, which is exactly the kind of failure that gets blamed on
     * an unrelated test. {@code @AfterTransaction} runs after the rollback, so
     * there are no intents left to contend with.
     */
    @AfterTransaction
    void removeCommittedRows() {
        if (orgAId == null && orgBId == null) {
            return;
        }
        inCommittedTx(() -> {
            deleteForOrgs("DELETE FROM ncrs WHERE organization_id IN (:a,:b)");
            deleteForOrgs("DELETE FROM inspection_defects WHERE inspection_id IN "
                    + "(SELECT id FROM inspections WHERE organization_id IN (:a,:b))");
            deleteForOrgs("DELETE FROM inspection_check_items WHERE inspection_id IN "
                    + "(SELECT id FROM inspections WHERE organization_id IN (:a,:b))");
            deleteForOrgs("DELETE FROM inspection_events WHERE organization_id IN (:a,:b)");
            deleteForOrgs("DELETE FROM inspection_observations WHERE organization_id IN (:a,:b)");
            deleteForOrgs("DELETE FROM inspections WHERE organization_id IN (:a,:b)");
            deleteForOrgs("DELETE FROM document_number_sequence WHERE organization_id IN (:a,:b)");
            deleteForOrgs("DELETE FROM project WHERE organization_id IN (:a,:b)");
            // Employees before their users, and users last: the FK runs that way and
            // the users are not org-scoped, so they are named by the ids seeded above.
            deleteForOrgs("DELETE FROM employee WHERE organization_id IN (:a,:b)");
            entityManager.createNativeQuery(
                            "DELETE FROM users_table WHERE email IN "
                                    + "('kc-ncr-a','kc-ncr-qa','kc-ncr-b',"
                                    + "'kc-ncr-spare-1','kc-ncr-spare-2','kc-ncr-spare-3')")
                    .executeUpdate();
            deleteForOrgs("DELETE FROM inspection_trades WHERE organization_id IN (:a,:b)");
            deleteForOrgs("DELETE FROM org_element_types WHERE organization_id IN (:a,:b)");
            deleteForOrgs("DELETE FROM organization WHERE id IN (:a,:b)");
        });
    }

    /**
     * #1154: the inspection list is searched and filtered by date on the server, and names the
     * project and the inspector, so a client can build its list from this endpoint alone.
     */
    @Test
    void inspectionList_searchesFiltersByDateAndNamesTheProjectAndInspector() {
        InspectionDto slab = scheduled("Slab pour", "Level 4", LocalDate.of(2026, 8, 1), siteEngineerId);
        InspectionDto column = scheduled("Column check", "Grid C4", LocalDate.of(2026, 8, 15), qaLeadId);
        scheduled("Wall plaster", "Block B", LocalDate.of(2026, 9, 1), 987_654_321L);
        Pageable page = PageRequest.of(0, 20);

        // search covers the title, the location and the number, case-insensitively
        assertThat(inspectionService.findSummaries(filter("SLAB", null, null), ProjectReach.all(), page)
                .getContent()).extracting(InspectionSummaryDto::id).containsExactly(slab.id());
        assertThat(inspectionService.findSummaries(filter("c4", null, null), ProjectReach.all(), page)
                .getContent()).extracting(InspectionSummaryDto::id).containsExactly(column.id());
        assertThat(inspectionService.findSummaries(filter(column.inspectionNumber().toLowerCase(), null, null),
                ProjectReach.all(), page).getContent())
                .extracting(InspectionSummaryDto::id).containsExactly(column.id());
        // a wildcard typed by the user is a literal, not "match everything"
        assertThat(inspectionService.findSummaries(filter("%", null, null), ProjectReach.all(), page)
                .getTotalElements()).isZero();

        // the date range is inclusive at both ends
        assertThat(inspectionService.findSummaries(filter(null, LocalDate.of(2026, 8, 15), LocalDate.of(2026, 8, 31)),
                ProjectReach.all(), page).getContent())
                .extracting(InspectionSummaryDto::id).containsExactly(column.id());
        assertThat(inspectionService.findSummaries(filter(null, null, null), ProjectReach.all(), page)
                .getTotalElements()).isEqualTo(3);
        assertThatThrownBy(() -> inspectionService.findSummaries(
                filter(null, LocalDate.of(2026, 9, 1), LocalDate.of(2026, 8, 1)), ProjectReach.all(), page))
                .isInstanceOf(InvalidRequestException.class);

        // names next to the ids; an inspector id that names nobody here stays unnamed
        InspectionSummaryDto row = inspectionService.findSummaries(filter("slab", null, null),
                ProjectReach.all(), page).getContent().get(0);
        assertThat(row.projectName()).isEqualTo("Tower B");
        assertThat(row.inspectorName()).isEqualTo("Site Engineer A");
        assertThat(inspectionService.findSummaries(filter("plaster", null, null), ProjectReach.all(), page)
                .getContent().get(0).inspectorName()).isNull();

        // the inspector filter narrows in the query, so the totals follow it
        Page<InspectionSummaryDto> byInspector = inspectionService.findSummaries(new InspectionListFilter(
                null, null, null, null, null, null, null, null, null, null, null, qaLeadId),
                ProjectReach.all(), page);
        assertThat(byInspector.getContent()).extracting(InspectionSummaryDto::id).containsExactly(column.id());
        assertThat(byInspector.getTotalElements()).isEqualTo(1);

        // the full listing takes the same filters and names, and so does the single read
        InspectionDto full = inspectionService.findAll(filter("column", null, null), ProjectReach.all(), page)
                .getContent().get(0);
        assertThat(full.inspectorName()).isEqualTo("QA Lead A");
        assertThat(full.projectName()).isEqualTo("Tower B");
        assertThat(inspectionService.findById(slab.id()).inspectorName()).isEqualTo("Site Engineer A");
    }

    @Test
    void ncrList_searchesNumberAndTitleAndNamesThePeople() {
        UUID id = assignedNcr();
        NcrDto raised = service.findById(id);
        Pageable page = PageRequest.of(0, 20);

        Page<NcrDto> byTitle = service.findAll(null, null, null, null, null, null, null, null, null,
                "HONEYCOMB", ProjectReach.all(), page);
        assertThat(byTitle.getContent()).extracting(NcrDto::id).containsExactly(id);
        assertThat(byTitle.getContent().get(0).siteEngineerName()).isEqualTo("Site Engineer A");
        assertThat(byTitle.getContent().get(0).projectName()).isEqualTo("Tower B");

        assertThat(service.findAll(null, null, null, null, null, null, null, null, null,
                raised.ncrNumber().toLowerCase(), ProjectReach.all(), page).getContent())
                .extracting(NcrDto::id).containsExactly(id);
        assertThat(service.findAll(null, null, null, null, null, null, null, null, null,
                "nothing like this", ProjectReach.all(), page).getTotalElements()).isZero();
        assertThat(raised.siteEngineerName()).isEqualTo("Site Engineer A");
    }

    @Test
    void create_takesItsTypeAndNumberFromTheInspectionItWasRaisedFrom() {
        InspectionDto inspection = qualityInspection();

        NcrDto raised = service.create(new CreateNcrRequest(inspection.id(), null,
                "Cover below specification", "Measured 25 mm against a specified 40 mm",
                DefectSeverity.MAJOR, null, LocalDate.of(2026, 9, 10)));

        assertThat(raised.ncrNumber()).contains("-NCR-");
        // the type comes from the inspection's category, never from the request
        assertThat(raised.type()).isEqualTo(NcrType.QUALITY);
        assertThat(raised.status()).isEqualTo(NcrStatus.OPEN);
        assertThat(raised.inspectionId()).isEqualTo(inspection.id());
        assertThat(raised.siteEngineerId()).isNull();
        assertThat(raised.closedAt()).isNull();
    }

    @Test
    void create_raisesASafetyNcrFromASafetyInspection() {
        InspectionDto inspection = inspectionOf(InspectionType.SAFETY);

        NcrDto raised = service.create(new CreateNcrRequest(inspection.id(), null,
                "Edge protection missing", "Open edge on level 4 with no barrier",
                DefectSeverity.CRITICAL, null, null));

        assertThat(raised.type()).isEqualTo(NcrType.SAFETY);
    }

    @Test
    void create_assignsInTheSameStepWhenASiteEngineerIsNamed() {
        InspectionDto inspection = qualityInspection();

        NcrDto raised = service.create(new CreateNcrRequest(inspection.id(), null,
                "Cover below specification", "Measured 25 mm", DefectSeverity.MAJOR,
                siteEngineerId, LocalDate.of(2026, 9, 10)));

        assertThat(raised.status()).isEqualTo(NcrStatus.ASSIGNED);
        assertThat(raised.siteEngineerId()).isEqualTo(siteEngineerId);
        assertThat(raised.targetDate()).isEqualTo(LocalDate.of(2026, 9, 10));
    }

    @Test
    void create_refusesADefectThatBelongsToAnotherInspection() {
        InspectionDto withDefect = qualityInspection();
        UUID foreignDefectId = withDefect.defects().getFirst().id();
        InspectionDto other = inspectionOf(InspectionType.QUALITY);

        assertThatThrownBy(() -> service.create(new CreateNcrRequest(other.id(), foreignDefectId,
                "Wrong defect", "Points at another inspection's defect", null, null, null)))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("was not found on inspection");
    }

    @Test
    void create_refusesAnInspectionThatIsNotInThisTenant() {
        UUID unknown = UUID.fromString("00000000-0000-0000-0000-0000000000ff");

        assertThatThrownBy(() -> service.create(new CreateNcrRequest(unknown, null,
                "No inspection", "Nothing to raise this against", null, null, null)))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void create_refusesAnAssigneeThisOrganizationDoesNotHave() {
        InspectionDto inspection = qualityInspection();

        // nobody at all
        assertThatThrownBy(() -> service.create(new CreateNcrRequest(inspection.id(), null,
                "Cover below specification", "Measured 25 mm", null, 999_999L, null)))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("cannot be assigned a non-conformance");

        // and somebody real, in another tenant: an NCR owned by them would be open
        // against a person who will never see it
        assertThatThrownBy(() -> service.create(new CreateNcrRequest(inspection.id(), null,
                "Cover below specification", "Measured 25 mm", null, foreignSiteEngineerId, null)))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void assign_refusesAnAssigneeThisOrganizationDoesNotHave() {
        InspectionDto inspection = qualityInspection();
        UUID id = service.create(new CreateNcrRequest(inspection.id(), null,
                "Cover below specification", "Measured 25 mm", null, null, null)).id();

        assertThatThrownBy(() -> service.assign(id, new AssignNcrRequest(foreignSiteEngineerId, null)))
                .isInstanceOf(ResourceNotFoundException.class);

        // and the refusal leaves the report where it was, unowned
        assertThat(service.findById(id).status()).isEqualTo(NcrStatus.OPEN);
        assertThat(service.findById(id).siteEngineerId()).isNull();
    }

    @Test
    void theWholeTrailFromRaisedToClosed() {
        InspectionDto inspection = qualityInspection();
        UUID id = service.create(new CreateNcrRequest(inspection.id(),
                inspection.defects().getFirst().id(),
                "Honeycombing on column C4", "Chip out and re-pour", DefectSeverity.MAJOR,
                null, null)).id();

        NcrDto assigned = service.assign(id,
                new AssignNcrRequest(siteEngineerId, LocalDate.of(2026, 9, 5)));
        assertThat(assigned.status()).isEqualTo(NcrStatus.ASSIGNED);
        assertThat(assigned.siteEngineerId()).isEqualTo(siteEngineerId);

        NcrDto reported = service.markCorrectiveActionComplete(id, "Re-poured on 5 September");
        assertThat(reported.status()).isEqualTo(NcrStatus.CORRECTIVE_ACTION_COMPLETE);
        assertThat(reported.correctiveActionRemarks()).isEqualTo("Re-poured on 5 September");
        assertThat(reported.correctiveActionCompletedAt()).isNotNull();
        // reporting the work done is not accepting it
        assertThat(reported.closedAt()).isNull();

        NcrDto verified = service.verify(id, "Re-inspected, cover now 42 mm");
        assertThat(verified.status()).isEqualTo(NcrStatus.VERIFIED);
        assertThat(verified.verifiedAt()).isNotNull();
        assertThat(verified.closedAt()).isNull();

        NcrDto closed = service.close(id);
        assertThat(closed.status()).isEqualTo(NcrStatus.CLOSED);
        assertThat(closed.closedAt()).isNotNull();
    }

    @Test
    void rejectedWorkGoesBackToTheSiteEngineer() {
        UUID id = assignedNcr();

        service.markCorrectiveActionComplete(id, "Done");
        NcrDto rejected = service.reject(id, "Cover still short at grid C5");
        assertThat(rejected.status()).isEqualTo(NcrStatus.REJECTED);
        assertThat(rejected.verificationRemarks()).isEqualTo("Cover still short at grid C5");

        NcrDto reassigned = service.assign(id, new AssignNcrRequest(siteEngineerId, null));
        assertThat(reassigned.status()).isEqualTo(NcrStatus.ASSIGNED);
        assertThat(reassigned.siteEngineerId()).isEqualTo(siteEngineerId);
    }

    /**
     * A rejection is a re-inspection decision, so it stamps the same fields an
     * acceptance does. Without the time, a rejected report renders a re-inspector
     * and no date; worse, on a report that had already been accepted and reopened
     * once, it renders the rejection against the date of that earlier acceptance.
     */
    @Test
    void aRejectionIsStampedLikeTheAcceptanceItRefuses() {
        UUID id = assignedNcr();
        service.markCorrectiveActionComplete(id, "Done");

        NcrDto accepted = service.verify(id, "Accepted");
        LocalDateTime acceptedAt = accepted.verifiedAt();
        assertThat(acceptedAt).isNotNull();

        service.reopen(id, "Same honeycombing found again");
        service.assign(id, new AssignNcrRequest(siteEngineerId, null));
        service.markCorrectiveActionComplete(id, "Done again");
        NcrDto rejected = service.reject(id, "Cover still short at grid C5");

        assertThat(rejected.verifiedAt())
                .as("the rejection carries its own time, not the earlier acceptance's")
                .isNotNull()
                .isAfter(acceptedAt);
    }

    @Test
    void reopeningAClosedReportClearsItsClosure() {
        UUID id = assignedNcr();
        service.markCorrectiveActionComplete(id, "Done");
        service.verify(id, "Accepted");
        NcrDto closed = service.close(id);
        assertThat(closed.status()).isEqualTo(NcrStatus.CLOSED);

        NcrDto reopened = service.reopen(id, "Same honeycombing found again on 20 September");
        assertThat(reopened.status()).isEqualTo(NcrStatus.REOPENED);
        // the closure is undone rather than left standing next to an open report
        assertThat(reopened.closedAt()).isNull();
        assertThat(reopened.closedById()).isNull();
    }

    @Test
    void refusesToCloseAReportThatWasNeverWorkedOn() {
        InspectionDto inspection = qualityInspection();
        UUID id = service.create(new CreateNcrRequest(inspection.id(), null,
                "Cover below specification", "Measured 25 mm", null, null, null)).id();

        assertThatThrownBy(() -> service.close(id))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("is open and cannot move to closed")
                .hasMessageContaining("it may move to assigned");

        assertThat(service.findById(id).status()).isEqualTo(NcrStatus.OPEN);
        assertThat(service.findById(id).closedAt()).isNull();
    }

    /**
     * A report says which inspection and which project it came from, read through the
     * inspection rather than stored on the report, and the register narrows by that project.
     * The project on the row is the inspection's, whatever the client might send.
     */
    @Test
    void tracesEveryReportToItsInspectionAndProjectAndFiltersByProject() {
        InspectionDto inspection = qualityInspection();
        Project other = new Project();
        other.setProjectName("Annex D");
        other.setOrganization(entityManager.find(Organization.class, orgAId));
        entityManager.persist(other);
        entityManager.flush();
        InspectionDto elsewhere = inspectionService.create(new CreateInspectionRequest(
                "Annex check", InspectionType.QUALITY, null, null, null, other.getId(),
                "Annex", null, null, LocalDate.of(2026, 8, 21), null,
                null, null, null, 100L, null, null, null, null, null,
                null, null, null));

        NcrDto onTower = service.create(new CreateNcrRequest(inspection.id(), null,
                "Cover below spec", "Measured 25 mm", DefectSeverity.MAJOR, siteEngineerId, null));
        NcrDto onAnnex = service.create(new CreateNcrRequest(elsewhere.id(), null,
                "Cracked lintel", "Hairline crack", DefectSeverity.MINOR, null, null));

        assertThat(onTower.inspectionId()).isEqualTo(inspection.id());
        assertThat(onTower.inspectionNumber()).isEqualTo(inspection.inspectionNumber());
        assertThat(onTower.inspectionTitle()).isEqualTo("Slab check");
        assertThat(onTower.projectId()).isEqualTo(projectId);
        assertThat(onTower.projectName()).isEqualTo("Tower B");
        assertThat(onAnnex.projectId()).isEqualTo(other.getId());
        assertThat(onAnnex.projectName()).isEqualTo("Annex D");

        entityManager.flush();
        entityManager.clear();
        Pageable pageable = PageRequest.of(0, 10);

        assertThat(service.findById(onAnnex.id()).projectName()).isEqualTo("Annex D");
        assertThat(service.findAll(projectId, null, null, null, null, null, null, null, null, pageable)
                .getContent()).extracting(NcrDto::id).containsExactly(onTower.id());
        assertThat(service.findAll(other.getId(), null, null, null, null, null, null, null, null, pageable)
                .getContent()).extracting(NcrDto::projectName).containsExactly("Annex D");
        assertThat(service.findAll(foreignProjectId, null, null, null, null, null, null, null, null, pageable)
                .getTotalElements())
                .as("another tenant's project matches none of this tenant's inspections")
                .isZero();
        assertThat(service.findAll(null, null, null, null, null, null, null, null, null, pageable)
                .getContent()).extracting(NcrDto::projectName)
                .containsExactlyInAnyOrder("Tower B", "Annex D");

        // A reader limited to some projects (a client or owner) gets only those, in the query, so
        // the total agrees with the page; the inspections narrow the same way.
        ProjectReach towerOnly = new ProjectReach(false, Set.of(projectId));
        Page<NcrDto> reached = service.findAll(null, null, null, null, null, null, null, null, null, towerOnly,
                pageable);
        assertThat(reached.getContent()).extracting(NcrDto::id).containsExactly(onTower.id());
        assertThat(reached.getTotalElements()).isEqualTo(1);
        assertThat(service.findAll(other.getId(), null, null, null, null, null, null, null, null, towerOnly,
                pageable).getTotalElements()).isZero();
        assertThat(service.findAll(null, null, null, null, null, null, null, null, null, ProjectReach.none(),
                pageable).getTotalElements()).isZero();
        assertThat(inspectionService.findAll(null, null, null, null, null, null, null, null, towerOnly, pageable)
                .getContent()).extracting(InspectionDto::id).containsExactly(inspection.id());
        assertThat(inspectionService.findAll(null, null, null, null, null, null, null, null, ProjectReach.all(),
                pageable).getTotalElements()).isEqualTo(2);

        InspectionDefectDto defect = inspectionService.findById(inspection.id()).defects().get(0);
        assertThat(defect.inspectionId()).isEqualTo(inspection.id());
        assertThat(defect.inspectionNumber()).isEqualTo(inspection.inspectionNumber());
        assertThat(defect.inspectionTitle()).isEqualTo("Slab check");
        assertThat(defect.projectId()).isEqualTo(projectId);
        assertThat(defect.projectName()).isEqualTo("Tower B");
    }

    @Test
    void refusesToVerifyWorkThatWasNeverReportedComplete() {
        UUID id = assignedNcr();

        assertThatThrownBy(() -> service.verify(id, "Looks fine"))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("is assigned and cannot move to verified");
    }

    @Test
    void listsThePunchListAndScopesEverythingToTheTenant() {
        InspectionDto inspection = qualityInspection();
        UUID open = service.create(new CreateNcrRequest(inspection.id(), null,
                "Still outstanding", "Not done", null, siteEngineerId, null)).id();
        UUID done = service.create(new CreateNcrRequest(inspection.id(), null,
                "Settled", "Sorted", null, siteEngineerId, null)).id();
        service.markCorrectiveActionComplete(done, "Done");
        service.verify(done, "Accepted");
        service.close(done);

        entityManager.flush();
        entityManager.clear();
        Pageable pageable = PageRequest.of(0, 10);

        assertThat(service.findAll(null, null, null, null, null, null, null, true, pageable).getContent())
                .extracting(NcrDto::id).containsExactly(open);
        assertThat(service.findAll(null, null, null, null, null, null, null, false, pageable).getContent())
                .extracting(NcrDto::id).containsExactly(done);
        assertThat(service.findAll(null, NcrType.QUALITY, null, siteEngineerId, null, null, null, null, pageable)
                .getTotalElements()).isEqualTo(2);
        assertThat(service.findAll(null, NcrType.SAFETY, null, null, null, null, null, null, pageable)
                .getTotalElements()).isZero();

        enableOrgFilter(orgBId);
        assertThat(service.findAll(null, null, null, null, null, null, null, null, pageable).getTotalElements())
                .isZero();
        assertThatThrownBy(() -> service.findById(open))
                .isInstanceOf(ResourceNotFoundException.class);
        disableOrgFilter();
    }

    /**
     * The three people on the trail are employee ids, not user ids. The distinction is not
     * cosmetic: the same mistake was made on the web side and it resolved for a minority of ids
     * and named the wrong person on a collision. This asserts on the whole chain rather than on
     * the values matching by luck, so it fails if any of the three is ever written from
     * {@code getCurrentUserId()} directly.
     */
    @Test
    void theTrailRecordsEmployeeIdsRatherThanUserIds() {
        Long qaUserId = userIdOf("kc-ncr-qa");
        authenticateAs("kc-ncr-qa");
        UUID id = assignedNcr();
        service.markCorrectiveActionComplete(id, "Re-poured");
        service.verify(id, "Accepted");
        service.close(id);

        NcrDto closed = service.findById(id);
        assertThat(closed.raisedById()).isEqualTo(qaLeadId);
        assertThat(closed.verifiedById()).isEqualTo(qaLeadId);
        assertThat(closed.closedById()).isEqualTo(qaLeadId);
        // and the two are genuinely different numbers here, so none of the three could
        // have been written from the user id and passed
        assertThat(qaLeadId).isNotEqualTo(qaUserId);
    }

    /**
     * The register can be asked for one person's trail: what they raised, what they accepted on
     * re-inspection and what they closed. Each assertion names the ids it expects rather than a
     * count alone, so a filter that was silently ignored returns the whole register and fails
     * here rather than passing on a coincidence of totals.
     */
    @Test
    void listsByTheThreePeopleOnTheTrail() {
        Trail trail = seedTrail();
        Pageable pageable = PageRequest.of(0, 10);

        assertThat(service.findAll(null, null, null, null, qaLeadId, null, null, null, pageable)
                .getContent()).extracting(NcrDto::id)
                .containsExactlyInAnyOrder(trail.raisedByQa, trail.alsoRaisedByQa)
                .doesNotContain(trail.raisedByEngineer);
        assertThat(service.findAll(null, null, null, null, siteEngineerId, null, null, null, pageable)
                .getContent()).extracting(NcrDto::id).containsExactly(trail.raisedByEngineer);

        assertThat(service.findAll(null, null, null, null, null, qaLeadId, null, null, pageable)
                .getContent()).extracting(NcrDto::id).containsExactly(trail.raisedByQa);
        assertThat(service.findAll(null, null, null, null, null, siteEngineerId, null, null, pageable)
                .getContent()).extracting(NcrDto::id).containsExactly(trail.alsoRaisedByQa);

        assertThat(service.findAll(null, null, null, null, null, null, qaLeadId, null, pageable)
                .getContent()).extracting(NcrDto::id).containsExactly(trail.raisedByQa);
        assertThat(service.findAll(null, null, null, null, null, null, siteEngineerId, null, pageable)
                .getContent()).extracting(NcrDto::id).containsExactly(trail.alsoRaisedByQa);

        // nobody raised anything as the org B engineer in org A, and an id that matches no row
        // returns nothing rather than everything
        assertThat(service.findAll(null, null, null, null, foreignSiteEngineerId, null, null, null,
                pageable).getTotalElements()).isZero();
    }

    /**
     * The new filters narrow with the ones already there rather than replacing them, which is the
     * whole reason they are predicates on one specification: asking for what a person raised and
     * somebody else closed has to mean both conditions at once.
     */
    @Test
    void theNewFiltersAndWithTheOnesAlreadyThere() {
        Trail trail = seedTrail();
        Pageable pageable = PageRequest.of(0, 10);

        assertThat(service.findAll(null, null, null, null, qaLeadId, siteEngineerId, null, null,
                pageable).getContent()).extracting(NcrDto::id).containsExactly(trail.alsoRaisedByQa);
        assertThat(service.findAll(null, NcrType.SAFETY, null, null, qaLeadId, null, null, null,
                pageable).getTotalElements()).isZero();
        assertThat(service.findAll(null, null, NcrStatus.CLOSED, null, qaLeadId, null, null, null,
                pageable).getContent()).extracting(NcrDto::id)
                .containsExactlyInAnyOrder(trail.raisedByQa, trail.alsoRaisedByQa);
        // raised by the QA lead and still outstanding: neither of the two closed ones
        assertThat(service.findAll(null, null, null, null, qaLeadId, null, null, true, pageable)
                .getTotalElements()).isZero();
    }

    /**
     * A filter parameter is a place where the caller supplies an id, so it is the place to check
     * that it cannot be used to reach across organizations. Org B has its own NCR raised by its
     * own employee; asking from org A for that employee's reports returns nothing, and asking from
     * org B for org A's employees returns nothing either, so the leak would be caught whichever
     * tenant a broken query favoured.
     *
     * <p>The count is asserted alongside the rows, on a page small enough to force it to be
     * computed. {@code getTotalElements} comes from a count query the specification is applied to
     * separately, and Spring skips that query altogether when the first page came back short, so
     * a total read off a roomy page proves nothing about it. Asking for one row at a time when
     * two match makes the count query actually run under the tenant scope. It matters because a
     * total that counted another tenant's rows would say how many reports a rival has against a
     * named person even when no row of theirs came back.
     */
    @Test
    void thePeopleFiltersCannotReachAcrossOrganizations() {
        Trail trail = seedTrail();
        UUID foreign = seedForeignTrail();
        Pageable pageable = PageRequest.of(0, 10);
        Pageable onePerPage = PageRequest.of(0, 1);

        enableOrgFilter(orgAId);
        Page<NcrDto> mine = service.findAll(null, null, null, null, qaLeadId, null, null, null, pageable);
        assertThat(mine.getContent()).extracting(NcrDto::id)
                .containsExactlyInAnyOrder(trail.raisedByQa, trail.alsoRaisedByQa)
                .doesNotContain(foreign);
        // a full page, so the count query is issued rather than inferred from the rows
        Page<NcrDto> counted = service.findAll(null, null, null, null, qaLeadId, null, null, null,
                onePerPage);
        assertThat(counted.getContent()).hasSize(1);
        assertThat(counted.getTotalElements()).isEqualTo(2);
        assertThat(counted.getTotalPages()).isEqualTo(2);
        // the org B employee is a real employee, and their reports are still out of reach. Asked
        // one row at a time, a scope that let them through would fill the page and then count
        // them, so both assertions here would fail rather than only the first.
        Page<NcrDto> reachingOut = service.findAll(null, null, null, null, foreignSiteEngineerId,
                null, null, null, onePerPage);
        assertThat(reachingOut.getContent()).isEmpty();
        assertThat(reachingOut.getTotalElements()).isZero();
        disableOrgFilter();

        enableOrgFilter(orgBId);
        Page<NcrDto> theirs = service.findAll(null, null, null, null, foreignSiteEngineerId,
                null, null, null, onePerPage);
        assertThat(theirs.getContent()).extracting(NcrDto::id).containsExactly(foreign);
        assertThat(theirs.getTotalElements()).isEqualTo(1);
        // and org A's people are equally out of reach from org B, on all three filters
        assertThat(service.findAll(null, null, null, null, qaLeadId, null, null, null, onePerPage)
                .getTotalElements()).isZero();
        assertThat(service.findAll(null, null, null, null, null, qaLeadId, null, null, onePerPage)
                .getTotalElements()).isZero();
        assertThat(service.findAll(null, null, null, null, null, null, siteEngineerId, null, onePerPage)
                .getTotalElements()).isZero();
        disableOrgFilter();
    }

    /** The ids of the three NCRs {@link #seedTrail()} leaves behind. */
    /**
     * #1130: the inspection figures are counted in the database over the listing's own
     * specification, so they cover every row however many there are, follow the caller's project
     * reach exactly, never count another organization's inspections, and apply the pass-rate rules
     * the DTO documents.
     */
    @Test
    void inspectionStats_countEverythingTheCallerReachesAndNothingElse() {
        Project annex = new Project();
        annex.setProjectName("Annex E");
        annex.setOrganization(entityManager.find(Organization.class, orgAId));
        entityManager.persist(annex);
        entityManager.flush();

        UUID passed = qualityInspection().id();
        UUID remarks = scheduled("Remarks", "Block A", LocalDate.of(2026, 8, 5), null).id();
        UUID failed = scheduled("Failed", "Block A", LocalDate.of(2026, 8, 6), null).id();
        UUID completed = scheduled("Completed", "Block A", LocalDate.of(2026, 7, 15), null).id();
        scheduled("Overdue", "Block A", LocalDate.of(2020, 1, 1), null);
        UUID onAnnex = inspectionService.create(new CreateInspectionRequest(
                "Annex check", InspectionType.QUALITY, null, null, null, annex.getId(),
                "Annex", null, null, LocalDate.of(2099, 1, 1), null,
                null, null, null, 100L, null, null, null, null, null,
                null, null, null)).id();
        seedForeignTrail();
        entityManager.flush();
        setInspection(passed, "PASSED", 8, 2);
        setInspection(remarks, "PASSED_WITH_REMARKS", 5, 0);
        setInspection(failed, "FAILED", 1, 3);
        setInspection(completed, "COMPLETED", 0, 0);
        setInspection(onAnnex, "IN_PROGRESS", 0, 0);
        entityManager.clear();
        // The request path switches the organization filter on; here the test does.
        enableOrgFilter(orgAId);

        InspectionStatsDto all = inspectionService.stats(filter(null, null, null), ProjectReach.all());
        assertThat(all.total()).as("org B's inspection is not counted").isEqualTo(6);
        assertThat(all.byStatus()).containsEntry("passed", 1L).containsEntry("passed-with-remarks", 1L)
                .containsEntry("failed", 1L).containsEntry("completed", 1L).containsEntry("scheduled", 1L)
                .containsEntry("in-progress", 1L).containsEntry("cancelled", 0L).containsEntry("suggested", 0L);
        assertThat(all.byCategory()).containsEntry("qa-qc", 6L).containsEntry("safety", 0L);
        assertThat(all.open()).isEqualTo(2);
        assertThat(all.overdue()).as("only the open one scheduled in the past").isEqualTo(1);
        assertThat(all.concluded()).isEqualTo(4);
        assertThat(all.awaitingVerdict()).isEqualTo(1);
        assertThat(all.passed()).as("passed with remarks is a pass").isEqualTo(2);
        assertThat(all.failed()).isEqualTo(1);
        assertThat(all.passRate()).as("the unreviewed one takes no part").isEqualTo(66.7);
        assertThat(all.defectsFound()).isEqualTo(1);
        assertThat(all.averageCompliance()).as("(80 + 100 + 25 + 0) / 4").isEqualTo(51.3);
        assertThat(all.previousPeriod()).isNull();

        // A reader limited to the annex gets the annex only; a reader who reaches nothing, zeros.
        InspectionStatsDto annexOnly = inspectionService.stats(filter(null, null, null),
                new ProjectReach(false, Set.of(annex.getId())));
        assertThat(annexOnly.total()).isEqualTo(1);
        assertThat(annexOnly.byStatus()).containsEntry("in-progress", 1L).containsEntry("passed", 0L);
        assertThat(annexOnly.passRate()).isNull();
        assertThat(annexOnly.averageCompliance()).isNull();
        InspectionStatsDto none = inspectionService.stats(filter(null, null, null), ProjectReach.none());
        assertThat(none.total()).isZero();
        assertThat(none.byStatus()).hasSize(InspectionStatus.values().length).containsValue(0L)
                .doesNotContainValue(1L);
        assertThat(none.overdue()).isZero();

        // mine narrows to the caller's own inspections, within the same organization and reach.
        CurrentEmployeeService caller = mock(CurrentEmployeeService.class);
        Employee me = new Employee();
        me.setId(100L);
        when(caller.currentEmployee()).thenReturn(Optional.of(me), Optional.empty());
        ReflectionTestUtils.setField(AopTestUtils.<InspectionService>getTargetObject(inspectionService),
                "currentEmployeeService", caller);
        InspectionListFilter everyone = filter(null, null, null);
        assertThat(inspectionService.stats(everyone, ProjectReach.all(), true).total())
                .isEqualTo(inspectionService.stats(everyone.withInspector(100L), ProjectReach.all()).total());
        assertThat(inspectionService.stats(everyone, ProjectReach.all(), true).total())
                .as("a caller with no employee record").isZero();

        // A period, and the one of equal length before it for the change.
        InspectionStatsDto august = inspectionService.stats(
                filter(null, LocalDate.of(2026, 8, 1), LocalDate.of(2026, 8, 31)), ProjectReach.all());
        assertThat(august.total()).isEqualTo(3);
        assertThat(august.previousPeriod().from()).isEqualTo(LocalDate.of(2026, 7, 1));
        assertThat(august.previousPeriod().to()).isEqualTo(LocalDate.of(2026, 7, 31));
        assertThat(august.previousPeriod().total()).isEqualTo(1);
        assertThat(august.previousPeriod().awaitingVerdict()).isEqualTo(1);
        assertThat(august.previousPeriod().previousPeriod()).isNull();
        assertThatThrownBy(() -> inspectionService.stats(
                filter(null, LocalDate.of(2026, 9, 1), LocalDate.of(2026, 8, 1)), ProjectReach.all()))
                .isInstanceOf(InvalidRequestException.class);
    }

    /**
     * #1130: the NCR figures follow the register's specification and the caller's reach, keep the
     * two definitions of outstanding apart, and time the closures in the database.
     */
    @Test
    void ncrStats_countEverythingTheCallerReachesAndNothingElse() {
        Trail trail = seedTrail();
        seedForeignTrail();
        Project annex = new Project();
        annex.setProjectName("Annex F");
        annex.setOrganization(entityManager.find(Organization.class, orgAId));
        entityManager.persist(annex);
        entityManager.flush();
        InspectionDto annexInspection = inspectionService.create(new CreateInspectionRequest(
                "Annex check", InspectionType.QUALITY, null, null, null, annex.getId(),
                "Annex", null, null, LocalDate.of(2026, 8, 21), null,
                null, null, null, 100L, null, null, null, null, null,
                null, null, null));
        UUID late = service.create(new CreateNcrRequest(annexInspection.id(), null,
                "Exposed rebar", "Cover missing", DefectSeverity.CRITICAL, null, null)).id();
        entityManager.flush();
        for (UUID id : List.of(trail.raisedByQa(), trail.alsoRaisedByQa(), trail.raisedByEngineer())) {
            entityManager.createNativeQuery("UPDATE ncrs SET created_at = '2026-08-01 00:00:00' WHERE id = :id")
                    .setParameter("id", id).executeUpdate();
        }
        entityManager.createNativeQuery("UPDATE ncrs SET closed_at = '2026-08-04 12:00:00' WHERE id = :id")
                .setParameter("id", trail.raisedByQa()).executeUpdate();
        entityManager.createNativeQuery("UPDATE ncrs SET closed_at = '2026-08-02 00:00:00' WHERE id = :id")
                .setParameter("id", trail.alsoRaisedByQa()).executeUpdate();
        entityManager.createNativeQuery("UPDATE ncrs SET target_date = '2020-01-01' WHERE id = :id")
                .setParameter("id", late).executeUpdate();
        entityManager.createNativeQuery("UPDATE ncrs SET target_date = '2099-01-01' WHERE id = :id")
                .setParameter("id", trail.raisedByEngineer()).executeUpdate();
        entityManager.clear();
        // The request path switches the organization filter on; here the test does.
        enableOrgFilter(orgAId);

        NcrStatsDto all = service.stats(NcrStatsFilter.none(), ProjectReach.all());
        assertThat(all.total()).as("org B's report is not counted").isEqualTo(4);
        assertThat(all.open()).isEqualTo(2);
        assertThat(all.awaitingAction()).isEqualTo(2);
        assertThat(all.overdue()).isEqualTo(1);
        assertThat(all.byStatus()).containsEntry("closed", 2L).containsEntry("assigned", 1L)
                .containsEntry("open", 1L).containsEntry("verified", 0L);
        assertThat(all.bySeverity()).containsEntry("major", 3L).containsEntry("critical", 1L)
                .containsEntry("minor", 0L);
        assertThat(all.awaitingActionBySeverity()).containsEntry("major", 1L).containsEntry("critical", 1L);
        assertThat(all.averageDaysToClose()).as("(3.5 + 1) / 2").isEqualTo(2.3);

        assertThat(service.stats(NcrStatsFilter.none(), ProjectReach.all(), true).total())
                .as("a caller with no employee record has no report assigned").isZero();

        NcrStatsDto towerOnly = service.stats(NcrStatsFilter.none(), new ProjectReach(false, Set.of(projectId)));
        assertThat(towerOnly.total()).isEqualTo(3);
        assertThat(towerOnly.overdue()).isZero();
        assertThat(towerOnly.bySeverity()).containsEntry("critical", 0L);
        NcrStatsDto none = service.stats(NcrStatsFilter.none(), ProjectReach.none());
        assertThat(none.total()).isZero();
        assertThat(none.averageDaysToClose()).isNull();
        assertThat(none.byStatus()).hasSize(NcrStatus.values().length);

        assertThat(service.stats(new NcrStatsFilter(null, null, null, InspectionCategory.SAFETY, null, null,
                null, null, null, null, null), ProjectReach.all()).total()).isZero();
        assertThat(service.stats(new NcrStatsFilter(null, null, null, InspectionCategory.QA_QC, null, null,
                null, null, null, null, null), ProjectReach.all()).total()).isEqualTo(4);

        NcrStatsDto august = service.stats(new NcrStatsFilter(null, null, null, null, null, null, null, null,
                null, LocalDate.of(2026, 8, 1), LocalDate.of(2026, 8, 31)), ProjectReach.all());
        assertThat(august.total()).isEqualTo(3);
        assertThat(august.previousPeriod().total()).isZero();
        assertThat(august.previousPeriod().from()).isEqualTo(LocalDate.of(2026, 7, 1));
    }

    private void setInspection(UUID id, String status, int passedPoints, int failedPoints) {
        entityManager.createNativeQuery("UPDATE inspections SET status = :status, passed_check_points = :p, "
                        + "failed_check_points = :f, total_check_points = :t WHERE id = :id")
                .setParameter("status", status).setParameter("p", passedPoints).setParameter("f", failedPoints)
                .setParameter("t", passedPoints + failedPoints).setParameter("id", id).executeUpdate();
    }

    private record Trail(UUID raisedByQa, UUID alsoRaisedByQa, UUID raisedByEngineer) {}

    /**
     * Three NCRs in org A with the trail deliberately split between two people: the QA lead raises
     * two and takes one of them all the way through, the site engineer raises the third and
     * verifies and closes the other one. Nothing lines up by accident, so a filter on any of the
     * three columns has a different answer.
     */
    private Trail seedTrail() {
        authenticateAs("kc-ncr-qa");
        UUID raisedByQa = assignedNcr();
        UUID alsoRaisedByQa = assignedNcr();
        service.markCorrectiveActionComplete(raisedByQa, "Re-poured");
        service.markCorrectiveActionComplete(alsoRaisedByQa, "Re-poured");
        service.verify(raisedByQa, "Accepted");
        service.close(raisedByQa);

        authenticateAs("kc-ncr-a");
        UUID raisedByEngineer = assignedNcr();
        service.verify(alsoRaisedByQa, "Accepted");
        service.close(alsoRaisedByQa);

        entityManager.flush();
        entityManager.clear();
        return new Trail(raisedByQa, alsoRaisedByQa, raisedByEngineer);
    }

    /** One NCR in org B, raised by org B's own employee, for the cross-tenant assertions. */
    private UUID seedForeignTrail() {
        TenantContext.setCurrentOrgId(orgBId);
        authenticateAs("kc-ncr-b");
        InspectionDto inspection = inspectionService.create(new CreateInspectionRequest(
                "Slab check", InspectionType.QUALITY, null, null, null, foreignProjectId,
                "Block A", null, null, LocalDate.of(2026, 8, 20), null,
                null, null, null, 100L, null, null, null, null, null,
                null, null, null));
        UUID id = service.create(new CreateNcrRequest(inspection.id(), null,
                "Their non-conformance", "Org B's own report", DefectSeverity.MAJOR,
                foreignSiteEngineerId, null)).id();
        entityManager.flush();
        entityManager.clear();
        TenantContext.setCurrentOrgId(orgAId);
        return id;
    }

    /** Puts the given Keycloak subject in the security context, the way a request would. */
    private void authenticateAs(String keycloakId) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(keycloakId, "n/a",
                        AuthorityUtils.NO_AUTHORITIES));
    }

    private Long userIdOf(String keycloakId) {
        return ((Number) entityManager
                .createNativeQuery("SELECT id FROM users_table WHERE email = :kc")
                .setParameter("kc", keycloakId)
                .getSingleResult()).longValue();
    }

    private UUID assignedNcr() {
        InspectionDto inspection = qualityInspection();
        return service.create(new CreateNcrRequest(inspection.id(), null,
                "Honeycombing on column C4", "Chip out and re-pour", DefectSeverity.MAJOR,
                siteEngineerId, null)).id();
    }

    private InspectionDto qualityInspection() {
        return inspectionService.create(new CreateInspectionRequest(
                "Slab check", InspectionType.QUALITY, null, null, null, projectId,
                "Block A", null, null, LocalDate.of(2026, 8, 20), null,
                null, null, null, 100L, null, null, null, null, null,
                null,
                List.of(new InspectionDefectRequest("Structural", "Honeycombing on column C4",
                        DefectSeverity.MAJOR, "Grid C4", null, "Chip out and re-pour",
                        "Contractor", LocalDate.of(2026, 9, 1), null, null, null)), null));
    }

    private InspectionDto scheduled(String title, String location, LocalDate date, Long inspectorId) {
        return inspectionService.create(new CreateInspectionRequest(
                title, InspectionType.QUALITY, null, null, null, projectId,
                location, null, null, date, null,
                null, null, null, inspectorId, null, null, null, null, null,
                null, null, null));
    }

    private static InspectionListFilter filter(String search, LocalDate from, LocalDate to) {
        return new InspectionListFilter(null, null, null, null, null, null, null, null, search, from, to);
    }

    private InspectionDto inspectionOf(InspectionType type) {
        return inspectionService.create(new CreateInspectionRequest(
                "Site check", type, null, null, null, projectId,
                "Block A", null, null, LocalDate.of(2026, 8, 20), null,
                null, null, null, 100L, null, null, null, null, null,
                null, null, null));
    }

    private void enableOrgFilter(Long orgId) {
        entityManager.unwrap(Session.class)
                .enableFilter("orgFilter")
                .setParameter("organizationId", orgId);
    }

    private void disableOrgFilter() {
        entityManager.unwrap(Session.class).disableFilter("orgFilter");
    }

    private void deleteForOrgs(String sql) {
        entityManager.createNativeQuery(sql)
                .setParameter("a", orgAId)
                .setParameter("b", orgBId)
                .executeUpdate();
    }

    private void inCommittedTx(Runnable work) {
        TransactionTemplate tt = new TransactionTemplate(txManager);
        tt.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        tt.executeWithoutResult(status -> work.run());
    }

    private User persistUser(String keycloakId, String name) {
        User user = new User();
        user.setEmail(keycloakId);
        user.setName(name);
        entityManager.persist(user);
        TestIdentities.link(entityManager, user, user.getEmail());
        return user;
    }

    private Employee persistEmployee(Organization org, String keycloakId, String name) {
        User user = persistUser(keycloakId, name);

        Employee employee = new Employee();
        employee.setOrganization(org);
        employee.setUser(user);
        employee.setEmployeeName(name);
        employee.setGender("U");
        employee.setPhoneNumber("0000000000");
        employee.setEmailAddress(keycloakId + "@example.test");
        employee.setDateOfBirth(LocalDateTime.of(1990, 1, 1, 0, 0));
        entityManager.persist(employee);
        return employee;
    }

    private Organization persistOrganization(String name) {
        Organization org = new Organization();
        org.setOrganizationName(name);
        org.setOrganizationAddress(name + " address");
        org.setOrganizationEmail(name.replace(" ", "").toLowerCase() + "@example.test");
        org.setOrganizationPhone("0000000000");
        entityManager.persist(org);
        return org;
    }
}
