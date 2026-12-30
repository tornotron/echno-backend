package org.tornotron.echno_backend.modules.inspections;

import org.tornotron.echno_backend.clientremark.service.ClientRemarkGate;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.hibernate.Session;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.test.context.transaction.AfterTransaction;
import org.springframework.transaction.support.TransactionTemplate;
import org.tornotron.echno_backend.common.configuration.JpaAuditingConfig;
import org.tornotron.echno_backend.common.entity.Attachment;
import org.tornotron.echno_backend.common.exception.InvalidRequestException;
import org.tornotron.echno_backend.common.exception.ResourceNotFoundException;
import org.tornotron.echno_backend.common.repository.AttachmentRepository;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.multitenancy.TenantEntityHelper;
import org.tornotron.echno_backend.common.documentnumber.DocumentNumberAllocator;
import org.tornotron.echno_backend.modules.inspections.dtos.ChecklistTemplateItemRequest;
import org.tornotron.echno_backend.modules.inspections.dtos.ChecklistTemplateRequest;
import org.tornotron.echno_backend.modules.inspections.dtos.CreateInspectionRequest;
import org.tornotron.echno_backend.modules.inspections.dtos.InspectionCheckItemDto;
import org.tornotron.echno_backend.modules.inspections.dtos.InspectionCheckItemRequest;
import org.tornotron.echno_backend.modules.inspections.dtos.InspectionDefectRequest;
import org.tornotron.echno_backend.modules.inspections.dtos.InspectionDto;
import org.tornotron.echno_backend.modules.inspections.dtos.RecordCheckItemRequest;
import org.tornotron.echno_backend.modules.inspections.dtos.UpdateInspectionRequest;
import org.tornotron.echno_backend.modules.inspections.mapper.ChecklistTemplateMapperImpl;
import org.tornotron.echno_backend.modules.inspections.mapper.TradeMapperImpl;
import org.tornotron.echno_backend.modules.inspections.mapper.ElementTypeMapperImpl;
import org.tornotron.echno_backend.modules.inspections.mapper.InspectionMapperImpl;
import org.tornotron.echno_backend.modules.inspections.mapper.DefectPhotoAnnotationMapperImpl;
import org.tornotron.echno_backend.modules.inspections.mapper.NcrMapperImpl;
import org.tornotron.echno_backend.modules.inspections.repositories.InspectionRepository;
import org.tornotron.echno_backend.modules.inspections.service.ChecklistIncompleteException;
import org.tornotron.echno_backend.modules.inspections.service.RequiredPhotosMissingException;
import org.tornotron.echno_backend.modules.inspections.service.InspectionVersionConflictException;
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
import org.tornotron.echno_backend.user.UserContextService;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.tornotron.echno_backend.common.retry.TransactionRetryTemplate;
import org.tornotron.echno_backend.common.retry.TransactionalWorkRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * End-to-end exercise of the inspection CRUD path against a real CockroachDB:
 * create derives the summary counts from the check items and defects, get and
 * list return them, update rebuilds the children and recomputes the counts, the
 * category is derived from the type when the request omits it, and the org filter
 * keeps one tenant's inspections invisible to another.
 *
 * <p>The timestamps are Hibernate's {@code @CreationTimestamp}/{@code @UpdateTimestamp}, but
 * {@code SpatialNode} carries Spring Data's {@code AuditingEntityListener}, so the context imports
 * {@code JpaAuditingConfig} for a handler of its own. Without it the listener is configured by
 * whichever earlier context last enabled auditing, through the JVM-wide
 * {@code AnnotationBeanConfigurerAspect}, and once the context cache has closed that one a persist
 * fails with "has been closed already".
 *
 * <p>{@link ChecklistTemplateServiceIT}, {@link NcrServiceIT} and
 * {@link InspectionTaxonomyMigrationIT} declare the same annotations and the same
 * {@code @Import} list, deliberately and to the letter, so Spring's context cache
 * hands all four classes one context instead of building four. The test JVM is
 * capped at 1 GB with no fork between classes, so every distinct test configuration
 * is a Spring context that stays cached for the whole run. Keep the lists identical
 * when any one changes.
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
class InspectionServiceIT extends AbstractIntegrationTest {

    @Autowired
    private InspectionService service;

    @Autowired
    private InspectionRepository inspectionRepo;

    // Not in the @Import list: @DataJpaTest enables every Spring Data repository already, so
    // pulling this in costs no second Spring context in a JVM that caches one per configuration.
    @Autowired
    private AttachmentRepository attachmentRepository;

    @Autowired
    private ChecklistTemplateService templateService;

    @PersistenceContext
    private EntityManager entityManager;

    @Autowired
    private PlatformTransactionManager txManager;

    private Long orgAId;
    private Long orgBId;
    private Long projectId;

    // The tenant seed (orgs + project) must be committed, not held in the test's
    // rolled-back transaction: the document number is drawn in its own transaction, so
    // the counter insert commits in a separate transaction that only sees
    // committed rows. The inspection itself stays in the rolled-back test transaction.
    @BeforeEach
    void seed() {
        TenantContext.clear();
        inCommittedTx(() -> {
            Organization orgA = persistOrganization("Org A");
            Organization orgB = persistOrganization("Org B");

            Project project = new Project();
            project.setProjectName("Tower A");
            project.setOrganization(orgA);
            entityManager.persist(project);

            entityManager.flush();
            orgAId = orgA.getId();
            orgBId = orgB.getId();
            projectId = project.getId();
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
        // Committed seed rows survive the test rollback, so remove them by hand in
        // FK-safe order (also clears the committed document_number_sequence rows).
        inCommittedTx(() -> {
            deleteForOrgs("DELETE FROM inspection_defect_photos WHERE defect_id IN "
                    + "(SELECT d.id FROM inspection_defects d JOIN inspections i ON d.inspection_id = i.id "
                    + "WHERE i.organization_id IN (:a,:b))");
            deleteForOrgs("DELETE FROM inspection_check_item_photos WHERE check_item_id IN "
                    + "(SELECT c.id FROM inspection_check_items c JOIN inspections i ON c.inspection_id = i.id "
                    + "WHERE i.organization_id IN (:a,:b))");
            deleteForOrgs("DELETE FROM inspection_attendees WHERE inspection_id IN "
                    + "(SELECT id FROM inspections WHERE organization_id IN (:a,:b))");
            deleteForOrgs("DELETE FROM inspection_defects WHERE inspection_id IN "
                    + "(SELECT id FROM inspections WHERE organization_id IN (:a,:b))");
            deleteForOrgs("DELETE FROM inspection_check_items WHERE inspection_id IN "
                    + "(SELECT id FROM inspections WHERE organization_id IN (:a,:b))");
            deleteForOrgs("DELETE FROM inspection_events WHERE organization_id IN (:a,:b)");
            deleteForOrgs("DELETE FROM inspection_observations WHERE organization_id IN (:a,:b)");
            deleteForOrgs("DELETE FROM inspections WHERE organization_id IN (:a,:b)");
            deleteForOrgs("DELETE FROM checklist_template_items WHERE template_id IN "
                    + "(SELECT id FROM checklist_templates WHERE organization_id IN (:a,:b))");
            deleteForOrgs("DELETE FROM checklist_templates WHERE organization_id IN (:a,:b)");
            deleteForOrgs("DELETE FROM document_number_sequence WHERE organization_id IN (:a,:b)");
            deleteForOrgs("DELETE FROM project WHERE organization_id IN (:a,:b)");
            deleteForOrgs("DELETE FROM inspection_trades WHERE organization_id IN (:a,:b)");
            deleteForOrgs("DELETE FROM org_element_types WHERE organization_id IN (:a,:b)");
            deleteForOrgs("DELETE FROM organization WHERE id IN (:a,:b)");
        });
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

    @Test
    void create_get_list_update_derivesCountsAndScopesByTenant() {
        CreateInspectionRequest createReq = new CreateInspectionRequest(
                "Third floor slab check",
                InspectionType.QUALITY,
                null,
                "rcc", null,
                projectId,
                "Block A, Level 3",
                "Slab and columns",
                "STR-03-REV2",
                LocalDate.of(2026, 8, 20),
                "09:30",
                null, null, 90,
                100L,
                200L,
                "Client Rep",
                List.of("Site Engineer", "Safety Officer"),
                "Clear",
                "32C",
                List.of(
                        new InspectionCheckItemRequest("Structural", "Column alignment",
                                "Within 5mm", CheckItemStatus.PASSED, null, false, null,
                                "3mm", "5mm", null, null, null, "high", null),
                        new InspectionCheckItemRequest("Structural", "Rebar spacing",
                                "150mm c/c", CheckItemStatus.PASSED, null, false, null,
                                null, null, null, null, null, "medium", null),
                        new InspectionCheckItemRequest("Finishing", "Surface level",
                                "Level within tolerance", CheckItemStatus.FAILED, "Uneven patch",
                                true, List.of("photo-1.jpg"), null, null, null, null, null, "low", null)
                ),
                List.of(
                        new InspectionDefectRequest("Finishing", "Uneven surface near grid B2",
                                DefectSeverity.MINOR, "Grid B2", List.of("defect-1.jpg"),
                                "Re-level and re-finish", "Contractor",
                                LocalDate.of(2026, 8, 25), null, null, null)
                )
        , null);

        // create - counts derived from the children, status forced to SCHEDULED
        InspectionDto created = service.create(createReq);
        assertThat(created.status()).isEqualTo(InspectionStatus.SCHEDULED);
        // category omitted on the request, so it is derived from the type
        assertThat(created.category()).isEqualTo(InspectionCategory.QA_QC);
        assertThat(created.trade()).isEqualTo("rcc");
        assertThat(created.tradeId()).isNotNull();
        assertThat(created.tradeName()).isEqualTo("RCC");
        assertThat(created.result()).isNull();
        assertThat(created.inspectionNumber()).contains("-INSP-");
        assertThat(created.checkItems()).hasSize(3);
        assertThat(created.defects()).hasSize(1);
        assertThat(created.defects().getFirst().severity()).isEqualTo(DefectSeverity.MINOR);
        // status omitted on the request, so it takes the OPEN default
        assertThat(created.defects().getFirst().status()).isEqualTo(DefectStatus.OPEN);
        assertThat(created.attendees()).containsExactly("Site Engineer", "Safety Officer");
        // measurement 3mm against an expected 5mm, in the same unit, so the deviation is -2
        assertThat(created.checkItems().getFirst().deviation()).isEqualByComparingTo("-2");
        // no measurement recorded, so there is nothing to deviate from
        assertThat(created.checkItems().get(1).deviation()).isNull();
        assertThat(created.totalCheckPoints()).isEqualTo(3);
        assertThat(created.passedCheckPoints()).isEqualTo(2);
        assertThat(created.failedCheckPoints()).isEqualTo(1);
        assertThat(created.defectsFound()).isEqualTo(1);
        assertThat(created.createdAt()).isNotNull();

        UUID id = created.id();

        // get
        InspectionDto fetched = service.findById(id);
        assertThat(fetched.id()).isEqualTo(id);
        assertThat(fetched.checkItems()).hasSize(3);
        assertThat(fetched.defects()).hasSize(1);

        entityManager.flush();
        entityManager.clear();

        Pageable pageable = PageRequest.of(0, 10);

        // tenant scoping - invisible to another organization
        enableOrgFilter(orgBId);
        assertThat(service.findAll(null, null, null, null, null, null, null, pageable).getTotalElements())
                .isZero();
        assertThat(inspectionRepo.findByIdScoped(id)).isEmpty();

        // visible and listable to the owning organization
        disableOrgFilter();
        enableOrgFilter(orgAId);
        assertThat(service.findAll(null, null, null, null, null, null, null, pageable).getTotalElements())
                .isEqualTo(1);
        assertThat(service.findAll(projectId, InspectionStatus.SCHEDULED,
                InspectionType.QUALITY, null, null, null, null, pageable).getTotalElements()).isEqualTo(1);
        // the taxonomy filters narrow on the derived category and the stated trade
        assertThat(service.findAll(null, null, null, InspectionCategory.QA_QC,
                "rcc", null, null, pageable).getTotalElements()).isEqualTo(1);
        assertThat(service.findAll(null, null, null, null,
                null, created.tradeId(), null, pageable).getTotalElements()).isEqualTo(1);
        assertThat(service.findAll(null, null, null, InspectionCategory.SAFETY,
                null, null, null, pageable).getTotalElements()).isZero();
        assertThat(inspectionRepo.findByIdScoped(id)).isPresent();
        disableOrgFilter();

        // update - status and result set directly, children rebuilt, counts recomputed
        UpdateInspectionRequest updateReq = new UpdateInspectionRequest(
                "Third floor slab check",
                InspectionType.QUALITY,
                InspectionCategory.QA_QC,
                "rcc", null,
                InspectionStatus.COMPLETED,
                InspectionResult.PASSED,
                projectId,
                "Block A, Level 3",
                "Slab and columns",
                "STR-03-REV2",
                LocalDate.of(2026, 8, 20),
                "09:30",
                null, null, 60,
                100L,
                200L,
                "Client Rep",
                List.of("Site Engineer"),
                "Clear",
                "30C",
                List.of(
                        new InspectionCheckItemRequest("Structural", "Column alignment",
                                "Within 5mm", CheckItemStatus.PASSED, null, false, null,
                                null, null, null, null, null, "high", null)
                ),
                List.of()
        , null);

        InspectionDto updated = service.update(id, updateReq);
        assertThat(updated.status()).isEqualTo(InspectionStatus.COMPLETED);
        assertThat(updated.category()).isEqualTo(InspectionCategory.QA_QC);
        assertThat(updated.result()).isEqualTo(InspectionResult.PASSED);
        assertThat(updated.checkItems()).hasSize(1);
        assertThat(updated.defects()).isEmpty();
        assertThat(updated.attendees()).containsExactly("Site Engineer");
        assertThat(updated.totalCheckPoints()).isEqualTo(1);
        assertThat(updated.passedCheckPoints()).isEqualTo(1);
        assertThat(updated.failedCheckPoints()).isZero();
        assertThat(updated.defectsFound()).isZero();
    }

    @Test
    void create_startsFromTheTradeChecklistTemplateWhenNoCheckItemsAreSupplied() {
        templateService.create(new ChecklistTemplateRequest(
                "masonry", null,
                "Masonry checklist",
                "Block work",
                null, null,
                null,
                List.of(
                        new ChecklistTemplateItemRequest("Coursing", "Course height uniform",
                                "IS 2212", "200 mm", "Level taken at both ends", "+/- 5 mm",
                                true, "high"),
                        new ChecklistTemplateItemRequest("Joints", "Mortar joints fully filled",
                                "IS 2212", "10 mm", "No unfilled vertical joint", "+/- 2 mm",
                                false, "medium"))));

        InspectionDto created = service.create(scheduleFor("masonry", null));

        assertThat(created.checkItems()).hasSize(2);
        assertThat(created.totalCheckPoints()).isEqualTo(2);
        assertThat(created.passedCheckPoints()).isZero();
        assertThat(created.failedCheckPoints()).isZero();

        InspectionCheckItemDto first = created.checkItems().getFirst();
        assertThat(first.checkPoint()).isEqualTo("Course height uniform");
        assertThat(first.acceptanceCriterion()).isEqualTo("Level taken at both ends");
        assertThat(first.tolerance()).isEqualTo("+/- 5 mm");
        assertThat(first.expectedValue()).isEqualTo("200 mm");
        assertThat(first.photosRequired()).isTrue();
        // instantiated items are unanswered: an inspector fills these in on site
        assertThat(first.status()).isEqualTo(CheckItemStatus.PENDING);
        assertThat(first.measurement()).isNull();
        assertThat(first.deviation()).isNull();
        assertThat(created.checkItems().get(1).checkPoint()).isEqualTo("Mortar joints fully filled");
    }

    @Test
    void create_keepsTheSuppliedCheckItemsInsteadOfAppendingTheTemplate() {
        templateService.create(new ChecklistTemplateRequest(
                "masonry", null,
                "Masonry checklist",
                null,
                null, null,
                null,
                List.of(new ChecklistTemplateItemRequest("Coursing", "Course height uniform",
                        null, null, null, null, false, null))));

        InspectionDto created = service.create(scheduleFor("masonry",
                List.of(new InspectionCheckItemRequest("Joints", "Re-check the failed joint",
                        null, CheckItemStatus.PENDING, null, false, null,
                        null, null, null, null, null, "high", null))));

        assertThat(created.checkItems()).hasSize(1);
        assertThat(created.checkItems().getFirst().checkPoint()).isEqualTo("Re-check the failed joint");
        assertThat(created.totalCheckPoints()).isEqualTo(1);
    }

    @Test
    void create_leavesTheChecklistEmptyWhenTheTradeHasNoActiveTemplate() {
        InspectionDto created = service.create(scheduleFor("plastering", null));

        assertThat(created.checkItems()).isEmpty();
        assertThat(created.totalCheckPoints()).isZero();
    }

    @Test
    void update_refusesAStatusMoveThatIsNotPartOfTheLifecycle() {
        InspectionDto created = service.create(scheduleFor("plastering", null));
        UUID id = created.id();

        // scheduled straight to passed is legal: work is often carried out and recorded
        // afterwards, so this is a normal day rather than a skipped step
        assertThat(service.update(id, concludeAs(InspectionStatus.PASSED)).status())
                .isEqualTo(InspectionStatus.PASSED);

        // coming back out of that verdict is not
        assertThatThrownBy(() -> service.update(id, concludeAs(InspectionStatus.SCHEDULED)))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("is passed and cannot move to scheduled")
                .hasMessageContaining("this is where the inspection ends");

        // and the refusal leaves the stored record untouched
        assertThat(service.findById(id).status()).isEqualTo(InspectionStatus.PASSED);
    }

    @Test
    void update_refusesTheSubmissionWhileACheckPointIsStillPending() {
        InspectionDto created = service.create(scheduleFor("plastering", List.of(
                checkPoint("Surface", "Plumb within 3mm", CheckItemStatus.PENDING, null),
                checkPoint("Surface", "No hollow patches", CheckItemStatus.PENDING, null),
                checkPoint("Edges", "Corner beads fixed", CheckItemStatus.PENDING, null))));
        UUID id = created.id();
        UUID hollowPatchesId = created.checkItems().get(1).id();

        // two answered, one left pending: the move into completed is refused and the
        // refusal names the pending one by category and check point, with the id the
        // client already holds for that position
        assertThatThrownBy(() -> service.update(id, submitWith(InspectionStatus.COMPLETED,
                checkPoint("Surface", "Plumb within 3mm", CheckItemStatus.PASSED, null),
                checkPoint("Surface", "No hollow patches", CheckItemStatus.PENDING, null),
                checkPoint("Edges", "Corner beads fixed", CheckItemStatus.FAILED, "Bead missing at door D2"))))
                .isInstanceOf(ChecklistIncompleteException.class)
                .hasMessageContaining("1 check point is still unanswered")
                .hasMessageContaining("Surface / No hollow patches")
                .satisfies(ex -> assertThat(((ChecklistIncompleteException) ex).getItems())
                        .containsExactly(new ChecklistIncompleteException.UnansweredCheckItem(
                                1, hollowPatchesId, "Surface", "No hollow patches")));

        // straight to a verdict skips completed but not the gate
        assertThatThrownBy(() -> service.update(id, submitWith(InspectionStatus.PASSED,
                checkPoint("Surface", "Plumb within 3mm", CheckItemStatus.PASSED, null),
                checkPoint("Surface", "No hollow patches", CheckItemStatus.PENDING, null),
                checkPoint("Edges", "Corner beads fixed", CheckItemStatus.PASSED, null))))
                .isInstanceOf(ChecklistIncompleteException.class);

        // and the refusal wrote nothing: status, items and their ids are as they were
        InspectionDto stored = service.findById(id);
        assertThat(stored.status()).isEqualTo(InspectionStatus.SCHEDULED);
        assertThat(stored.checkItems()).extracting(InspectionCheckItemDto::id)
                .containsExactlyElementsOf(created.checkItems().stream().map(InspectionCheckItemDto::id).toList());
        assertThat(stored.checkItems()).extracting(InspectionCheckItemDto::status)
                .containsOnly(CheckItemStatus.PENDING);

        // saving progress with the same pending item is not a submission and goes through
        assertThat(service.update(id, submitWith(InspectionStatus.IN_PROGRESS,
                checkPoint("Surface", "Plumb within 3mm", CheckItemStatus.PASSED, null),
                checkPoint("Surface", "No hollow patches", CheckItemStatus.PENDING, null),
                checkPoint("Edges", "Corner beads fixed", CheckItemStatus.PASSED, null))).status())
                .isEqualTo(InspectionStatus.IN_PROGRESS);
    }

    @Test
    void update_submitsOnceEveryCheckPointIsAnsweredOrMarkedNotDoneWithARemark() {
        UUID id = service.create(scheduleFor("plastering", List.of(
                checkPoint("Surface", "Plumb within 3mm", CheckItemStatus.PENDING, null),
                checkPoint("Services", "Conduit pressure test", CheckItemStatus.PENDING, null)))).id();

        // not done without the remark is refused before the gate is even reached
        assertThatThrownBy(() -> service.update(id, submitWith(InspectionStatus.COMPLETED,
                checkPoint("Surface", "Plumb within 3mm", CheckItemStatus.PASSED, null),
                checkPoint("Services", "Conduit pressure test", CheckItemStatus.NOT_DONE, " "))))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("\"Conduit pressure test\" under \"Services\"")
                .hasMessageContaining("needs a remark");

        // with the remark, the submission goes through and the remark is on the record
        InspectionDto submitted = service.update(id, submitWith(InspectionStatus.COMPLETED,
                checkPoint("Surface", "Plumb within 3mm", CheckItemStatus.PASSED, null),
                checkPoint("Services", "Conduit pressure test", CheckItemStatus.NOT_DONE,
                        "Test pump not on site; deferred to the next visit")));

        assertThat(submitted.status()).isEqualTo(InspectionStatus.COMPLETED);
        assertThat(submitted.checkItems()).extracting(InspectionCheckItemDto::status)
                .containsExactly(CheckItemStatus.PASSED, CheckItemStatus.NOT_DONE);
        assertThat(submitted.checkItems().get(1).remarks())
                .isEqualTo("Test pump not on site; deferred to the next visit");
        // not done is neither a pass nor a fail in the counts
        assertThat(submitted.totalCheckPoints()).isEqualTo(2);
        assertThat(submitted.passedCheckPoints()).isEqualTo(1);
        assertThat(submitted.failedCheckPoints()).isZero();

        // the verdict on a completed inspection is not a second submission, so the
        // not-done item does not stand in its way
        assertThat(service.update(id, submitWith(InspectionStatus.PASSED_WITH_REMARKS,
                checkPoint("Surface", "Plumb within 3mm", CheckItemStatus.PASSED, null),
                checkPoint("Services", "Conduit pressure test", CheckItemStatus.NOT_DONE,
                        "Test pump not on site; deferred to the next visit"))).status())
                .isEqualTo(InspectionStatus.PASSED_WITH_REMARKS);
    }

    @Test
    void update_refusesTheSubmissionWhileACheckPointThatRequiresAPhotoHasNone() {
        InspectionDto created = service.create(scheduleFor("plastering", List.of(
                photoCheckPoint("Surface", "Plumb within 3mm", CheckItemStatus.PENDING, null),
                checkPoint("Edges", "Corner beads fixed", CheckItemStatus.PENDING, null))));
        UUID id = created.id();
        UUID plumbId = created.checkItems().get(0).id();
        assertThat(created.checkItems().get(0).photosRequired()).isTrue();

        // answered, but the check point that requires a photo carries none: refused, and the
        // refusal names it with the id the client holds for that position
        assertThatThrownBy(() -> service.update(id, submitWith(InspectionStatus.COMPLETED,
                photoCheckPoint("Surface", "Plumb within 3mm", CheckItemStatus.PASSED, List.of()),
                checkPoint("Edges", "Corner beads fixed", CheckItemStatus.PASSED, null))))
                .isInstanceOf(RequiredPhotosMissingException.class)
                .hasMessageContaining("1 check point needs a photo")
                .hasMessageContaining("Surface / Plumb within 3mm")
                .satisfies(ex -> assertThat(((RequiredPhotosMissingException) ex).getItems())
                        .containsExactly(new RequiredPhotosMissingException.MissingPhotoCheckItem(
                                0, plumbId, "Surface", "Plumb within 3mm")));

        // straight to a verdict is held to the same rule
        assertThatThrownBy(() -> service.update(id, submitWith(InspectionStatus.FAILED,
                photoCheckPoint("Surface", "Plumb within 3mm", CheckItemStatus.FAILED, null),
                checkPoint("Edges", "Corner beads fixed", CheckItemStatus.PASSED, null))))
                .isInstanceOf(RequiredPhotosMissingException.class);

        // the refusal wrote nothing
        assertThat(service.findById(id).status()).isEqualTo(InspectionStatus.SCHEDULED);

        // saving progress without the photo is not a submission and goes through
        assertThat(service.update(id, submitWith(InspectionStatus.IN_PROGRESS,
                photoCheckPoint("Surface", "Plumb within 3mm", CheckItemStatus.PASSED, null),
                checkPoint("Edges", "Corner beads fixed", CheckItemStatus.PASSED, null))).status())
                .isEqualTo(InspectionStatus.IN_PROGRESS);
    }

    @Test
    void update_submitsOnceEveryCheckPointThatRequiresAPhotoHasOne() {
        UUID id = service.create(scheduleFor("plastering", List.of(
                photoCheckPoint("Surface", "Plumb within 3mm", CheckItemStatus.PENDING, null),
                photoCheckPoint("Services", "Conduit pressure test", CheckItemStatus.PENDING, null)))).id();

        // the photographed check point passes; the one not carried out needs its remark, not a photo
        InspectionDto submitted = service.update(id, submitWith(InspectionStatus.COMPLETED,
                photoCheckPoint("Surface", "Plumb within 3mm", CheckItemStatus.PASSED,
                        List.of("inspection-photos/plumb.jpg")),
                new InspectionCheckItemRequest("Services", "Conduit pressure test", null,
                        CheckItemStatus.NOT_DONE, "Test pump not on site", true, null,
                        null, null, null, null, null, "medium", null)));

        assertThat(submitted.status()).isEqualTo(InspectionStatus.COMPLETED);
        assertThat(submitted.checkItems().get(0).photos()).containsExactly("inspection-photos/plumb.jpg");
    }

    /**
     * #1155: two people open the same inspection and both save. The second save, made from the
     * copy read before the first, used to replace the whole checklist and erase the first
     * person's results without a word. It is now refused with the version conflict.
     */
    @Test
    void update_refusesASaveMadeFromACopyOlderThanTheStoredInspection() {
        InspectionDto opened = service.create(scheduleFor("plastering", List.of(
                checkPoint("Surface", "Plumb within 3mm", CheckItemStatus.PENDING, null),
                checkPoint("Surface", "No hollow patches", CheckItemStatus.PENDING, null))));
        UUID id = opened.id();
        Long readAt = opened.version();
        assertThat(readAt).isNotNull();

        // A records both check points from the copy they opened
        InspectionDto afterA = service.update(id, submitWith(InspectionStatus.IN_PROGRESS,
                checkPoint("Surface", "Plumb within 3mm", CheckItemStatus.PASSED, null),
                checkPoint("Surface", "No hollow patches", CheckItemStatus.PASSED, null)).withVersion(readAt));
        assertThat(afterA.version()).isGreaterThan(readAt);
        nextRequest();

        // B, still on the copy read before A saved, records one check point and saves
        assertThatThrownBy(() -> service.update(id, submitWith(InspectionStatus.IN_PROGRESS,
                checkPoint("Surface", "Plumb within 3mm", CheckItemStatus.FAILED, "Out by 5mm"),
                checkPoint("Surface", "No hollow patches", CheckItemStatus.PENDING, null)).withVersion(readAt)))
                .isInstanceOf(InspectionVersionConflictException.class)
                .satisfies(ex -> {
                    InspectionVersionConflictException conflict = (InspectionVersionConflictException) ex;
                    assertThat(conflict.getSentVersion()).isEqualTo(readAt);
                    assertThat(conflict.getCurrentVersion()).isEqualTo(afterA.version());
                });

        // A's results are still there
        nextRequest();
        assertThat(service.findById(id).checkItems()).extracting(InspectionCheckItemDto::status)
                .containsOnly(CheckItemStatus.PASSED);
        nextRequest();

        // B reloads and saves a remark only: header, statuses and counts are unchanged, and the
        // version still moves, because the rebuilt checklist is a change a third copy must not undo
        InspectionDto afterB = service.update(id, submitWith(InspectionStatus.IN_PROGRESS,
                checkPoint("Surface", "Plumb within 3mm", CheckItemStatus.PASSED, null),
                checkPoint("Surface", "No hollow patches", CheckItemStatus.PASSED, "Checked with a hammer"))
                .withVersion(afterA.version()));
        assertThat(afterB.version()).isGreaterThan(afterA.version());
        assertThat(afterB.checkItems().get(1).remarks()).isEqualTo("Checked with a hammer");
    }

    /**
     * Ends the persistence context the way the end of a request does. The test runs in one
     * transaction, and inside it a second save would find the inspection already locked by the
     * first and skip the version increment, which no real pair of requests does.
     */
    private void nextRequest() {
        entityManager.flush();
        entityManager.clear();
    }

    @Test
    void recordCheckItem_keepsBothResultsWhenTwoInspectorsRecordDifferentCheckPoints() {
        InspectionDto opened = service.create(scheduleFor("plastering", List.of(
                checkPoint("Surface", "Plumb within 3mm", CheckItemStatus.PENDING, null),
                checkPoint("Surface", "No hollow patches", CheckItemStatus.PENDING, null))));
        UUID id = opened.id();
        UUID plumb = opened.checkItems().get(0).id();
        UUID hollow = opened.checkItems().get(1).id();

        // each inspector saves only their own check point, from the copy they opened
        service.recordCheckItem(id, plumb, new RecordCheckItemRequest(CheckItemStatus.PASSED, null, "2mm", null));
        InspectionDto afterBoth = service.recordCheckItem(id, hollow,
                new RecordCheckItemRequest(CheckItemStatus.FAILED, "Hollow at C4", null, null));

        assertThat(afterBoth.checkItems()).extracting(InspectionCheckItemDto::status)
                .containsExactly(CheckItemStatus.PASSED, CheckItemStatus.FAILED);
        assertThat(afterBoth.checkItems()).extracting(InspectionCheckItemDto::id).containsExactly(plumb, hollow);
        assertThat(afterBoth.checkItems().get(0).measurement()).isEqualTo("2mm");
        assertThat(afterBoth.checkItems().get(1).remarks()).isEqualTo("Hollow at C4");
        assertThat(afterBoth.passedCheckPoints()).isEqualTo(1);
        assertThat(afterBoth.failedCheckPoints()).isEqualTo(1);
        assertThat(afterBoth.version()).isGreaterThan(opened.version());

        // a full save from the copy read before either is refused instead of putting pending back
        assertThatThrownBy(() -> service.update(id, submitWith(InspectionStatus.IN_PROGRESS,
                checkPoint("Surface", "Plumb within 3mm", CheckItemStatus.PENDING, null),
                checkPoint("Surface", "No hollow patches", CheckItemStatus.PENDING, null))
                .withVersion(opened.version())))
                .isInstanceOf(InspectionVersionConflictException.class);

        // so is a single check point that names a stale version
        assertThatThrownBy(() -> service.recordCheckItem(id, plumb,
                new RecordCheckItemRequest(CheckItemStatus.FAILED, "Out by 5mm", null, opened.version())))
                .isInstanceOf(InspectionVersionConflictException.class);
        assertThat(service.findById(id).checkItems().get(0).status()).isEqualTo(CheckItemStatus.PASSED);
    }

    @Test
    void recordCheckItem_keepsTheChecklistRulesAndStopsOnceTheInspectionIsSubmitted() {
        InspectionDto opened = service.create(scheduleFor("plastering", List.of(
                checkPoint("Services", "Conduit pressure test", CheckItemStatus.PENDING, null))));
        UUID id = opened.id();
        UUID item = opened.checkItems().get(0).id();

        assertThatThrownBy(() -> service.recordCheckItem(id, item,
                new RecordCheckItemRequest(CheckItemStatus.NOT_DONE, " ", null, null)))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("needs a remark");
        assertThatThrownBy(() -> service.recordCheckItem(id, item,
                new RecordCheckItemRequest(CheckItemStatus.PENDING, null, null, null)))
                .isInstanceOf(InvalidRequestException.class);
        assertThatThrownBy(() -> service.recordCheckItem(id, UUID.randomUUID(),
                new RecordCheckItemRequest(CheckItemStatus.PASSED, null, null, null)))
                .isInstanceOf(ResourceNotFoundException.class);

        service.update(id, submitWith(InspectionStatus.PASSED,
                checkPoint("Services", "Conduit pressure test", CheckItemStatus.PASSED, null)));
        UUID storedItem = service.findById(id).checkItems().get(0).id();
        assertThatThrownBy(() -> service.recordCheckItem(id, storedItem,
                new RecordCheckItemRequest(CheckItemStatus.FAILED, "Leak", null, null)))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("only while the inspection is suggested, scheduled or in progress");
    }

    @Test
    void update_acceptsAPayloadThatRepeatsTheStoredStatus() {
        // the web client sends the whole record back on every save, so an unchanged
        // status must not be read as an attempted transition
        UUID id = service.create(scheduleFor("plastering", null)).id();

        assertThat(service.update(id, concludeAs(InspectionStatus.SCHEDULED)).status())
                .isEqualTo(InspectionStatus.SCHEDULED);
    }

    /**
     * Why an inspection's evidence hangs off the inspection and not off a check point or a defect.
     *
     * <p>Both children are keyed by UUID, and {@code InspectionService.update} clears and rebuilds
     * both from the payload, so every child row is deleted and reinserted under a fresh id on each
     * save. This files one attachment against the inspection and one against a check point, and
     * then edits the inspection: the check point's evidence is left naming a row that no longer
     * exists, while the inspection's is exactly where it was. It is the same trap
     * {@code DefectPhotoAnnotation} had to key around, stated as a test so the next person to
     * reach for a per-check-point attachment finds the reason rather than the crater.
     */
    @Test
    void evidenceFiledAgainstTheInspectionSurvivesAnUpdateThatReissuesEveryChildId() {
        InspectionCheckItemRequest surfaceLevel = new InspectionCheckItemRequest(
                "Finishing", "Surface level", "Level within tolerance",
                CheckItemStatus.PENDING, null, false, null,
                null, null, null, null, null, "medium", null);

        InspectionDto created = service.create(
                scheduleFor("plastering", List.of(surfaceLevel)));
        UUID inspectionId = created.id();
        UUID originalCheckItemId = created.checkItems().getFirst().id();

        Long evidenceOnInspection = fileEvidenceAgainst(inspectionId, "fire-noc.pdf");
        Long evidenceOnCheckPoint = fileEvidenceAgainst(originalCheckItemId, "level-survey.pdf");

        // The same check point sent back unchanged, which is what the web client does on a save.
        service.update(inspectionId, rebuildWith(List.of(surfaceLevel)));
        entityManager.flush();
        entityManager.clear();

        // The rebuild reissued the check point's id, so anything keyed on it is orphaned.
        UUID rebuiltCheckItemId = service.findById(inspectionId).checkItems().getFirst().id();
        assertThat(rebuiltCheckItemId).isNotEqualTo(originalCheckItemId);
        assertThat(attachmentRepository.findByEntityTypeAndEntityUuidOrderByIdAsc(
                InspectionEvidence.ENTITY_TYPE, rebuiltCheckItemId)).isEmpty();
        assertThat(attachmentRepository.findById(evidenceOnCheckPoint))
                .get()
                .extracting(Attachment::getEntityUuid)
                .isEqualTo(originalCheckItemId);

        // The inspection's own id was never reissued, so its evidence is still filed against it.
        assertThat(attachmentRepository.findByEntityTypeAndEntityUuidOrderByIdAsc(
                InspectionEvidence.ENTITY_TYPE, inspectionId))
                .extracting(Attachment::getId)
                .containsExactly(evidenceOnInspection);
    }

    /**
     * The check constraint that replaced {@code entity_id NOT NULL} when the UUID key arrived.
     * Without it a file could be filed against neither key, and be invisible to every read path
     * while still occupying storage.
     */
    @Test
    void anAttachmentMustBeFiledAgainstExactlyOneOfTheTwoKeys() {
        assertThatThrownBy(() -> insertAttachment("both.pdf", 7L, UUID.randomUUID()))
                .hasStackTraceContaining("CHECK constraint");
        assertThatThrownBy(() -> insertAttachment("neither.pdf", null, null))
                .hasStackTraceContaining("CHECK constraint");
    }

    /** An update that sends the given check points back, the shape the web client saves in. */
    @Test
    void findAll_loadsEachRowsTradeInTheListSelectRatherThanOnePerRow() {
        for (String trade : List.of("masonry", "plastering", "reinforcement", "rcc", "waterproofing")) {
            service.create(scheduleFor(trade, null));
        }
        entityManager.flush();
        entityManager.clear();
        Statistics stats = entityManager.unwrap(Session.class).getSessionFactory().getStatistics();
        stats.setStatisticsEnabled(true);
        stats.clear();

        List<InspectionDto> page = service.findAll(null, null, null, null, null, null, null,
                PageRequest.of(0, 50)).getContent();

        assertThat(page).hasSize(5);
        assertThat(page).extracting(InspectionDto::tradeGroup).doesNotContainNull();
        // the trade rows come with the page select; a lazy proxy initialised by the
        // mapper would count here, one per distinct trade on the page
        assertThat(stats.getEntityFetchCount())
                .as("lazy entity fetches (prepared statements: %d, entities loaded: %d)",
                        stats.getPrepareStatementCount(), stats.getEntityLoadCount())
                .isZero();
        // page select, count select, and the check-item and defect collections of each row
        assertThat(stats.getPrepareStatementCount()).isLessThanOrEqualTo(2 + 2 * page.size());
    }

    private UpdateInspectionRequest rebuildWith(List<InspectionCheckItemRequest> checkItems) {
        return new UpdateInspectionRequest(
                "Wall check", InspectionType.QUALITY, null, "plastering", null,
                InspectionStatus.IN_PROGRESS, null, projectId, "Block A", null, null,
                LocalDate.of(2026, 8, 20), null, null, null, null, 100L, null, null,
                null, null, null, checkItems, null, null);
    }

    /** Stores one piece of evidence against a UUID-keyed record, and returns its id. */
    private Long fileEvidenceAgainst(UUID entityUuid, String filename) {
        Attachment attachment = new Attachment();
        attachment.setEntityType(InspectionEvidence.ENTITY_TYPE);
        attachment.setEntityUuid(entityUuid);
        attachment.setStorageKey("inspection/" + filename);
        attachment.setOriginalFilename(filename);
        attachment.setContentType("application/pdf");
        attachment.setFileSize(1024L);
        attachment.setOrganization(entityManager.getReference(Organization.class, orgAId));
        entityManager.persist(attachment);
        entityManager.flush();
        return attachment.getId();
    }

    /**
     * Inserts an attachment row directly, in its own committed transaction so a constraint
     * violation does not poison the test's transaction.
     */
    private void insertAttachment(String filename, Long entityId, UUID entityUuid) {
        inCommittedTx(() -> entityManager.createNativeQuery(
                        "INSERT INTO attachment (entity_type, entity_id, entity_uuid, storage_key, "
                                + "original_filename, organization_id, created_at, updated_at) "
                                + "VALUES (:type, CAST(:entityId AS BIGINT), CAST(:entityUuid AS UUID), "
                                + ":key, :name, :org, CAST(now() AS TIMESTAMP), CAST(now() AS TIMESTAMP))")
                .setParameter("type", InspectionEvidence.ENTITY_TYPE)
                .setParameter("entityId", entityId)
                .setParameter("entityUuid", entityUuid == null ? null : entityUuid.toString())
                .setParameter("key", "inspection/" + filename)
                .setParameter("name", filename)
                .setParameter("org", orgAId)
                .executeUpdate());
    }

    private UpdateInspectionRequest submitWith(InspectionStatus status,
                                               InspectionCheckItemRequest... checkItems) {
        return new UpdateInspectionRequest(
                "Wall check", InspectionType.QUALITY, null, "plastering", null,
                status, null, projectId, "Block A", null, null,
                LocalDate.of(2026, 8, 20), null, null, null, null, 100L, null, null,
                null, null, null, List.of(checkItems), null, null);
    }

    private static InspectionCheckItemRequest checkPoint(String category, String checkPoint,
                                                         CheckItemStatus status, String remarks) {
        return new InspectionCheckItemRequest(category, checkPoint, null, status, remarks,
                false, null, null, null, null, null, null, "medium", null);
    }

    private static InspectionCheckItemRequest photoCheckPoint(String category, String checkPoint,
                                                              CheckItemStatus status, List<String> photos) {
        return new InspectionCheckItemRequest(category, checkPoint, null, status, null,
                true, photos, null, null, null, null, null, "medium", null);
    }

    private UpdateInspectionRequest concludeAs(InspectionStatus status) {
        return new UpdateInspectionRequest(
                "Wall check", InspectionType.QUALITY, null, "plastering", null,
                status, null, projectId, "Block A", null, null,
                LocalDate.of(2026, 8, 20), null, null, null, null, 100L, null, null,
                null, null, null, null, null, null);
    }

    private CreateInspectionRequest scheduleFor(String trade,
                                                List<InspectionCheckItemRequest> checkItems) {
        return new CreateInspectionRequest(
                "Wall check", InspectionType.QUALITY, null, trade, null, projectId,
                "Block A", null, null, LocalDate.of(2026, 8, 20), null,
                null, null, null, 100L, null, null, null, null, null,
                checkItems, null, null);
    }

    private void enableOrgFilter(Long orgId) {
        entityManager.unwrap(Session.class)
                .enableFilter("orgFilter")
                .setParameter("organizationId", orgId);
    }

    private void disableOrgFilter() {
        entityManager.unwrap(Session.class).disableFilter("orgFilter");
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
