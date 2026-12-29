package org.tornotron.echno_backend.issue;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.data.domain.PageRequest;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.issue.enums.IssueStatus;
import org.tornotron.echno_backend.issue.enums.IssueType;
import org.tornotron.echno_backend.organization.Organization;
import org.tornotron.echno_backend.project.Project;
import org.tornotron.echno_backend.support.AbstractIntegrationTest;
import org.tornotron.echno_backend.user.User;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The issue listings are paged, so they need an order with no ties: newest first, then highest id.
 * Every issue here carries the same creation time, which leaves the id to decide.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class IssueListingOrderIT extends AbstractIntegrationTest {

    @Autowired
    private IssueRepository issueRepository;

    @Autowired
    private TestEntityManager em;

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void issuesCreatedAtTheSameMomentListByIdDescending() {
        Organization org = new Organization();
        org.setOrganizationName("Issue Order Org");
        org.setOrganizationAddress("address");
        org.setOrganizationEmail("issue-order@example.test");
        org.setOrganizationPhone("0000000000");
        em.persist(org);

        User user = new User();
        user.setName("issue-order");
        em.persist(user);

        Employee raiser = new Employee();
        raiser.setOrganization(org);
        raiser.setUser(user);
        raiser.setEmployeeName("issue-order");
        raiser.setGender("U");
        raiser.setPhoneNumber("0000000000");
        raiser.setEmailAddress("issue-order@example.test");
        raiser.setDateOfBirth(LocalDateTime.of(1990, 1, 1, 0, 0));
        em.persist(raiser);

        Project project = new Project();
        project.setProjectName("Issue Order Project");
        project.setOrganization(org);
        em.persist(project);

        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            Issue issue = new Issue();
            issue.setTitle("Issue " + i);
            issue.setDescription("description");
            issue.setType(IssueType.safety);
            issue.setStatus(IssueStatus.open);
            issue.setOrganization(org);
            issue.setProject(project);
            issue.setCreatedBy(raiser);
            em.persist(issue);
            ids.add(issue.getId());
        }
        em.flush();
        em.getEntityManager()
                .createQuery("UPDATE Issue i SET i.createdAt = :at WHERE i.organization.id = :org")
                .setParameter("at", LocalDateTime.of(2026, 1, 1, 9, 0))
                .setParameter("org", org.getId())
                .executeUpdate();
        em.clear();

        List<Long> expected = ids.stream().sorted(Comparator.reverseOrder()).toList();

        assertThat(issueRepository.findAllInProject(project.getId(), org.getId()))
                .extracting(Issue::getId)
                .containsExactlyElementsOf(expected);

        List<Long> paged = new ArrayList<>();
        for (int page = 0; page < 3; page++) {
            issueRepository.search(project.getId(), null, null, null, null, null,
                            PageRequest.of(page, 2, IssueService.LISTING_ORDER))
                    .forEach(issue -> paged.add(issue.getId()));
        }
        assertThat(paged).containsExactlyElementsOf(expected);
    }
}
