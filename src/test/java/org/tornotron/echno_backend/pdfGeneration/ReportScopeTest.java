package org.tornotron.echno_backend.pdfGeneration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.tornotron.echno_backend.common.exception.ResourceNotFoundException;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.modules.access.api.CallerAccess;
import org.tornotron.echno_backend.modules.access.api.ProjectReach;
import org.tornotron.echno_backend.project.ProjectRepository;

/**
 * The projects the PDF report covers follow the caller's reach on {@code documents:read-reports}
 * (#1105): the whole organization for a reader across it, the projects they are on for a client or
 * owner, and one project when it is named and reached.
 */
class ReportScopeTest {

    private static final long ORG = 11L;
    private static final long THEIRS = 7L;
    private static final long ANOTHER = 8L;

    private final CallerAccess access = mock(CallerAccess.class);
    private final ProjectRepository projects = mock(ProjectRepository.class);
    private final ReportScope scope = new ReportScope(access, projects);

    @BeforeEach
    void tenant() {
        TenantContext.setCurrentOrgId(ORG);
        when(projects.existsByIdAndOrganization_Id(THEIRS, ORG)).thenReturn(true);
        when(projects.existsByIdAndOrganization_Id(ANOTHER, ORG)).thenReturn(true);
    }

    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    @Test
    void aReaderAcrossTheOrganizationGetsTheWholeOrganizationUnlessTheyNameAProject() {
        reach(ProjectReach.all());

        assertThat(scope.projects(null)).isEmpty();
        assertThat(scope.projects(ANOTHER)).contains(Set.of(ANOTHER));
    }

    @Test
    void aProjectThisOrganizationDoesNotHoldIsMissing() {
        reach(ProjectReach.all());

        assertThatThrownBy(() -> scope.projects(99L)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void aClientGetsTheProjectsTheyAreOnAndIsRefusedAnyOther() {
        reach(new ProjectReach(false, Set.of(THEIRS)));

        assertThat(scope.projects(null)).contains(Set.of(THEIRS));
        assertThat(scope.projects(THEIRS)).contains(Set.of(THEIRS));
        assertThatThrownBy(() -> scope.projects(ANOTHER)).isInstanceOf(AccessDeniedException.class);
        // Another organization's project is outside the reach too, so it is refused before any lookup.
        assertThatThrownBy(() -> scope.projects(99L)).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void aReaderOnNoProjectGetsNothing() {
        reach(ProjectReach.none());

        assertThat(scope.projects(null)).contains(Set.of());
        assertThatThrownBy(() -> scope.projects(THEIRS)).isInstanceOf(AccessDeniedException.class);
    }

    private void reach(ProjectReach reach) {
        when(access.projectsReached("documents", "read-reports")).thenReturn(reach);
    }
}
