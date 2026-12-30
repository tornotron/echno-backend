package org.tornotron.echno_backend.modules.assistant.ingest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.tornotron.echno_backend.common.entity.Attachment;
import org.tornotron.echno_backend.common.enums.OrgRole;
import org.tornotron.echno_backend.common.exception.ResourceNotFoundException;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.repository.AttachmentRepository;
import org.tornotron.echno_backend.common.service.FileStorageService;
import org.tornotron.echno_backend.common.service.OrgRoleAuthority;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.employee.enums.EmployeeStatus;
import org.tornotron.echno_backend.modules.access.api.AccessRoleAssignments;
import org.tornotron.echno_backend.modules.access.api.AccessStartingRoles;
import org.tornotron.echno_backend.modules.assistant.domain.AssistantDocumentUnit;
import org.tornotron.echno_backend.modules.assistant.dto.IngestStatusDto;
import org.tornotron.echno_backend.modules.assistant.llm.FakeLlmClient;
import org.tornotron.echno_backend.modules.assistant.repository.AssistantDocumentUnitRepository;
import org.tornotron.echno_backend.organization.Organization;
import org.tornotron.echno_backend.project.Project;
import org.tornotron.echno_backend.support.AbstractIntegrationTest;
import org.tornotron.echno_backend.support.TestIdentities;
import org.tornotron.echno_backend.user.User;

/**
 * Integration tests for {@link DocumentIngestionService} against real CockroachDB rows, real
 * {@code AttachmentService}, and real {@code ProjectService}. Only {@link FileStorageService}
 * (external object storage) is mocked.
 */
@ActiveProfiles("local")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "keycloak-initializer.initialize-on-startup=false",
        "echno.cache.provider=caffeine",
        "echno.modules.assistant.enabled=true"
})
class DocumentIngestionServiceIT extends AbstractIntegrationTest {

    @Autowired
    private DocumentIngestionService ingestionService;

    @Autowired
    private DocumentIngestionJob ingestionJob;

    @Autowired
    private AssistantDocumentUnitRepository unitRepository;

    @Autowired
    private AttachmentRepository attachmentRepository;

    @Autowired
    private FakeLlmClient fakeLlmClient;

    @Autowired
    private AccessStartingRoles startingRoles;

    @Autowired
    private AccessRoleAssignments roleAssignments;

    @Autowired
    private PlatformTransactionManager txManager;

    @PersistenceContext
    private EntityManager entityManager;

    @MockitoBean
    private FileStorageService fileStorageService;

    private final String runTag = UUID.randomUUID().toString().substring(0, 8);
    private Long orgAId;
    private Long orgBId;
    private Long projectAId;
    private Long projectAttachmentAId;
    private String projectAttachmentAKey;
    private Long userAttachmentAId;
    private Long orgBAttachmentId;
    private Long managerAUserId;
    private String managerAEmail;

    @BeforeEach
    void setUp() {
        fakeLlmClient.reset();
        inCommittedTx(() -> {
            Organization orgA = persistOrg("Ingest Org A " + runTag);
            Organization orgB = persistOrg("Ingest Org B " + runTag);
            orgAId = orgA.getId();
            orgBId = orgB.getId();

            Project projectA = persistProject(orgA, "Tower Alpha " + runTag);
            Project projectB = persistProject(orgB, "Tower Beta " + runTag);
            projectAId = projectA.getId();

            Employee managerA = persistEmployee(orgA, "Manager A");
            managerAUserId = managerA.getUser().getId();
            managerAEmail = managerA.getUser().getEmail();
            entityManager.flush();

            try {
                TenantContext.setCurrentOrgId(orgAId);
                startingRoles.ensureStartingRoles(orgAId);
                roleAssignments.assignOrgRoleAsSystem(managerA.getId(), OrgRole.PROJECT_MANAGER);
                TenantContext.setCurrentOrgId(orgBId);
                startingRoles.ensureStartingRoles(orgBId);
            } finally {
                TenantContext.clear();
            }

            projectAttachmentAKey = "org-" + orgAId + "/docs/tower-alpha-" + runTag + ".txt";
            Attachment projectDoc = persistAttachment(orgA, "PROJECT", projectAId, projectA,
                    projectAttachmentAKey, "tower-alpha-spec.txt");
            projectAttachmentAId = projectDoc.getId();

            Attachment userDoc = persistAttachment(orgA, "USER", managerA.getUser().getId(), null,
                    "org-" + orgAId + "/user/passport-" + runTag + ".txt", "passport.txt");
            userAttachmentAId = userDoc.getId();

            Attachment orgBDoc = persistAttachment(orgB, "PROJECT", projectB.getId(), projectB,
                    "org-" + orgBId + "/docs/secret-" + runTag + ".txt", "secret.txt");
            orgBAttachmentId = orgBDoc.getId();
        });

        asOrgAManager();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        TenantContext.clear();
        fakeLlmClient.reset();
        if (orgAId == null) {
            return;
        }
        inCommittedTx(() -> {
            deleteForOrgs("DELETE FROM access_change_log WHERE organization_id IN (:a,:b)");
            deleteForOrgs("DELETE FROM assistant_query_log WHERE organization_id IN (:a,:b)");
            deleteForOrgs("DELETE FROM assistant_document_unit WHERE organization_id IN (:a,:b)");
            deleteForOrgs("DELETE FROM attachment WHERE organization_id IN (:a,:b)");
            deleteForOrgs("DELETE FROM employee WHERE organization_id IN (:a,:b)");
            entityManager.createNativeQuery("DELETE FROM users_table WHERE email LIKE :tag")
                    .setParameter("tag", "ingest-it-" + runTag + "-%").executeUpdate();
            deleteForOrgs("DELETE FROM project WHERE organization_id IN (:a,:b)");
            deleteForOrgs("DELETE FROM organization WHERE id IN (:a,:b)");
        });
    }

    @Test
    @DisplayName("Ingests project attachment via real services, skips re-embed on unchanged content, and cascades deletes")
    void ingestsDocumentReusesHashesAndCascadesDelete() {
        String docText = "Structural Specification for Tower Alpha:\n\n"
                + "The foundation consists of bored cast-in-situ concrete piles of 600mm diameter "
                + "extending to hard stratum at 18m depth. Grade M35 self-compacting concrete is specified.\n\n"
                + "All reinforcement bars shall be Fe500D TMT conforming to IS 1786.";
        byte[] docBytes = docText.getBytes(StandardCharsets.UTF_8);

        when(fileStorageService.generateDownloadUrl(eq(projectAttachmentAKey), org.mockito.ArgumentMatchers.any()))
                .thenReturn("https://cdn.echno.internal/" + projectAttachmentAKey);
        when(fileStorageService.readObject(eq(projectAttachmentAKey), anyLong()))
                .thenReturn(Optional.of(new FileStorageService.StoredObject(
                        projectAttachmentAKey, "text/plain", docBytes)));

        fakeLlmClient.beforeEmbed(() ->
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse());

        IngestStatusDto ingestResult = ingestionService.ingest(projectAttachmentAId, projectAId);
        assertThat(ingestResult.status()).isEqualTo("COMPLETED");
        assertThat(ingestResult.chunkCount()).isGreaterThan(0);
        int firstEmbedCalls = fakeLlmClient.embedCallCount();
        assertThat(firstEmbedCalls).isGreaterThan(0);

        List<AssistantDocumentUnit> units = inCommittedTx(() -> unitRepository.findByAttachmentId(projectAttachmentAId));
        assertThat(units).hasSize(ingestResult.chunkCount());
        for (AssistantDocumentUnit unit : units) {
            assertThat(unit.getOrganization().getId()).isEqualTo(orgAId);
            assertThat(unit.getProjectId()).isEqualTo(projectAId);
            assertThat(unit.getAttachmentId()).isEqualTo(projectAttachmentAId);
            assertThat(unit.getEmbedding()).hasSize(AssistantDocumentUnit.EMBEDDING_DIMENSION);
        }

        IngestStatusDto status = ingestionService.status(projectAttachmentAId);
        assertThat(status.status()).isEqualTo("COMPLETED");
        assertThat(status.chunkCount()).isEqualTo(units.size());

        List<Number> loggedUserIds = inCommittedTx(() -> entityManager.createNativeQuery(
                        "SELECT user_id FROM assistant_query_log WHERE organization_id = :org AND project_id = :proj")
                .setParameter("org", orgAId)
                .setParameter("proj", projectAId)
                .getResultList());
        assertThat(loggedUserIds).isNotEmpty();
        assertThat(loggedUserIds).allSatisfy(id -> assertThat(id.longValue()).isEqualTo(managerAUserId));

        // Re-ingesting unchanged text must reuse existing embeddings and make zero new embed calls.
        IngestStatusDto reingestResult = ingestionService.ingest(projectAttachmentAId, projectAId);
        assertThat(reingestResult.status()).isEqualTo("COMPLETED");
        assertThat(reingestResult.chunkCount()).isEqualTo(units.size());
        assertThat(fakeLlmClient.embedCallCount()).isEqualTo(firstEmbedCalls);

        // Cached embeddings from another model must not be reused or relabeled.
        assertThat(ingestionJob.loadExistingEmbeddings(orgAId, projectAttachmentAId, units.get(0).getEmbeddingModel()))
                .hasSize(units.size());
        assertThat(ingestionJob.loadExistingEmbeddings(orgAId, projectAttachmentAId, "different-model"))
                .isEmpty();

        // Cascade delete removes chunks when the owning attachment is deleted.
        inCommittedTx(() -> attachmentRepository.deleteById(projectAttachmentAId));
        assertThat(inCommittedTx(() -> unitRepository.findByAttachmentId(projectAttachmentAId))).isEmpty();
    }

    @Test
    @DisplayName("Refuses ingesting a USER record attachment with either null or project id")
    void refusesUserRecordAttachment() {
        assertThatThrownBy(() -> ingestionService.ingest(userAttachmentAId, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("projectId is required");

        assertThatThrownBy(() -> ingestionService.ingest(userAttachmentAId, projectAId))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("does not belong to project " + projectAId);

        assertThat(inCommittedTx(() -> unitRepository.findByAttachmentId(userAttachmentAId))).isEmpty();
    }

    @Test
    @DisplayName("Returns 404 for another organization's attachment on both ingest and status")
    void rejectsOtherOrganizationsAttachmentWithNotFound() {
        assertThatThrownBy(() -> ingestionService.ingest(orgBAttachmentId, projectAId))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> ingestionService.status(orgBAttachmentId))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> ingestionService.status(999_999_999L))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    private void asOrgAManager() {
        TenantContext.setCurrentOrgId(orgAId);
        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken(managerAEmail, null,
                        List.of(new SimpleGrantedAuthority(OrgRoleAuthority.of(orgAId, "project-manager")))));
    }

    private Organization persistOrg(String name) {
        Organization org = new Organization();
        org.setOrganizationName(name);
        org.setOrganizationAddress("123 Construction Ave");
        org.setOrganizationEmail("ingest-" + UUID.randomUUID() + "@test.org");
        org.setOrganizationPhone("0000000000");
        entityManager.persist(org);
        return org;
    }

    private Project persistProject(Organization org, String name) {
        Project project = new Project();
        project.setProjectName(name);
        project.setOrganization(org);
        entityManager.persist(project);
        return project;
    }

    private Employee persistEmployee(Organization org, String name) {
        String email = "ingest-it-" + runTag + "-" + UUID.randomUUID().toString().substring(0, 6) + "@test.org";
        User user = new User();
        user.setEmail(email);
        user.setName(name);
        entityManager.persist(user);
        TestIdentities.link(entityManager, user, user.getEmail());
        Employee employee = new Employee();
        employee.setOrganization(org);
        employee.setUser(user);
        employee.setEmployeeName(name);
        employee.setEmployeeId("ING-" + UUID.randomUUID().toString().substring(0, 8));
        employee.setGender("U");
        employee.setEmailAddress(email);
        employee.setPhoneNumber("9999999999");
        employee.setDesignation("Manager");
        employee.setDepartment("Projects");
        employee.setStatus(EmployeeStatus.active);
        entityManager.persist(employee);
        return employee;
    }

    private Attachment persistAttachment(Organization org, String entityType, Long entityId,
                                         Project project, String storageKey, String fileName) {
        Attachment attachment = new Attachment();
        attachment.setEntityType(entityType);
        attachment.setEntityId(entityId);
        attachment.setProject(project);
        attachment.setStorageKey(storageKey);
        attachment.setUrl("https://cdn.echno.internal/" + storageKey);
        attachment.setOriginalFilename(fileName);
        attachment.setContentType("text/plain");
        attachment.setFileSize(256L);
        attachment.setOrganization(org);
        entityManager.persist(attachment);
        return attachment;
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

    private <T> T inCommittedTx(java.util.function.Supplier<T> work) {
        TransactionTemplate tt = new TransactionTemplate(txManager);
        tt.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return tt.execute(status -> work.get());
    }
}
