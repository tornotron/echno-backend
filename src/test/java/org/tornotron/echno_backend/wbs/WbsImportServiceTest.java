package org.tornotron.echno_backend.wbs;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.AccessDeniedException;
import org.tornotron.echno_backend.common.exception.InvalidRequestException;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.modules.access.api.CallerAccess;
import org.tornotron.echno_backend.project.ProjectRepository;
import org.tornotron.echno_backend.wbs.dto.WbsElementCreationDto;
import org.tornotron.echno_backend.wbs.dto.WbsElementDto;
import org.tornotron.echno_backend.wbs.dto.WbsElementUpdateDto;
import org.tornotron.echno_backend.wbs.dto.WbsImportPreviewDto;
import org.tornotron.echno_backend.wbs.dto.WbsImportRowDto;
import org.tornotron.echno_backend.wbs.enums.WbsImportAction;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.tornotron.echno_backend.wbs.WbsSheets.HEADER;
import static org.tornotron.echno_backend.wbs.WbsSheets.xlsx;

/**
 * The import rules: matched by WBS code, filled cells set, empty cells leave, parents from the code,
 * nothing written while any row has an error, and a second import of the same sheet changes nothing.
 */
@ExtendWith(MockitoExtension.class)
class WbsImportServiceTest {

    private static final long ORG = 3L;
    private static final long PROJECT = 21L;

    @Mock private WbsElementRepository elements;
    @Mock private ProjectRepository projects;
    @Mock private WbsElementService wbs;
    @Mock private CallerAccess access;

    private WbsImportService service;
    private final List<WbsElement> inProject = new ArrayList<>();
    private final AtomicLong ids = new AtomicLong(100);

    @BeforeEach
    void setUp() {
        TenantContext.setCurrentOrgId(ORG);
        service = new WbsImportService(elements, projects, wbs, access);
        lenient().when(access.can("wbs", "edit")).thenReturn(true);
        lenient().when(projects.existsByIdAndOrganization_Id(PROJECT, ORG)).thenReturn(true);
        lenient().when(elements.findByProjectIdAndOrganization_IdOrderByWbsCodeAsc(PROJECT, ORG)).thenReturn(inProject);
        lenient().when(wbs.createWbsElement(eq(PROJECT), any())).thenAnswer(invocation -> {
            WbsElementDto dto = new WbsElementDto();
            dto.setId(ids.incrementAndGet());
            return dto;
        });
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private static MockMultipartFile file(byte[] bytes) {
        return new MockMultipartFile("file", "wbs.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", bytes);
    }

    private WbsElement existing(long id, String code, String title, WbsElement parent) {
        WbsElement e = new WbsElement();
        e.setId(id);
        e.setWbsCode(code);
        e.setTitle(title);
        e.setParent(parent);
        inProject.add(e);
        return e;
    }

    @Test
    void newRowsAreCreatedParentsFirstUnderTheCodeOneLevelUp() {
        byte[] sheet = xlsx(HEADER,
                new Object[]{"1.1.1", 3, "Appoint building designer", null, "Owner", "A010"},
                new Object[]{"1.1", 2, "Appointments", "OC"},
                new Object[]{"1", 1, "Pre-construction", "OC", null, null, 147960});

        WbsImportPreviewDto preview = service.preview(PROJECT, file(sheet));
        assertThat(preview.createCount()).isEqualTo(3);
        assertThat(preview.errorCount()).isZero();
        assertThat(preview.rows()).extracting(WbsImportRowDto::parentWbsCode).containsExactly("1.1", "1", null);
        verify(wbs, never()).createWbsElement(anyLong(), any());

        WbsImportPreviewDto done = service.importSheet(PROJECT, file(sheet));
        assertThat(done.applied()).isTrue();
        ArgumentCaptor<WbsElementCreationDto> created = ArgumentCaptor.forClass(WbsElementCreationDto.class);
        verify(wbs, times(3)).createWbsElement(eq(PROJECT), created.capture());
        List<WbsElementCreationDto> order = created.getAllValues();
        assertThat(order).extracting(WbsElementCreationDto::getWbsCode).containsExactly("1", "1.1", "1.1.1");
        assertThat(order.get(0).getParentId()).isNull();
        assertThat(order.get(0).getBudgetedCost()).isEqualByComparingTo("147960");
        assertThat(order.get(1).getParentId()).isEqualTo(101L);
        assertThat(order.get(2).getParentId()).isEqualTo(102L);
        assertThat(order.get(2).getScheduleId()).isEqualTo("A010");
        assertThat(order.get(2).getDoneBy()).isEqualTo("Owner");
        assertThat(order.get(1).getWorkPackage()).isEqualTo("OC");
    }

    @Test
    void reimportingTheSameSheetChangesNothing() {
        WbsElement top = existing(1, "1", "Pre-construction", null);
        top.setWorkPackage("OC");
        top.setBudgetedCost(new BigDecimal("147960.00"));
        WbsElement leaf = existing(2, "1.1", "Appointments", top);
        leaf.setScheduleId("A010");

        WbsImportPreviewDto done = service.importSheet(PROJECT, file(xlsx(HEADER,
                new Object[]{"1", 1, "Pre-construction", "OC", null, null, 147960},
                new Object[]{"1.1", 2, "Appointments", null, null, "A010"})));

        assertThat(done.unchangedCount()).isEqualTo(2);
        verify(wbs, never()).createWbsElement(anyLong(), any());
        verify(wbs, never()).updateWbsElement(anyLong(), anyLong(), any());
    }

    @Test
    void aMatchedRowUpdatesOnlyItsFilledCellsThatDiffer() {
        WbsElement top = existing(1, "1", "Pre-construction", null);
        top.setDoneBy("Owner");

        service.importSheet(PROJECT, file(xlsx(HEADER, new Object[]{"1", 1, "Pre-construction works", "P1"})));

        ArgumentCaptor<WbsElementUpdateDto> update = ArgumentCaptor.forClass(WbsElementUpdateDto.class);
        verify(wbs).updateWbsElement(eq(PROJECT), eq(1L), update.capture());
        assertThat(update.getValue().getTitle()).isEqualTo("Pre-construction works");
        assertThat(update.getValue().getWorkPackage()).isEqualTo("P1");
        assertThat(update.getValue().getDoneBy()).isNull();
        assertThat(update.getValue().getBudgetedCost()).isNull();
    }

    @Test
    void aSheetThatUpdatesElementsNeedsWbsEditAndWritesNothingWithoutIt() {
        existing(1, "1", "Pre-construction", null);
        when(access.can("wbs", "edit")).thenReturn(false);

        assertThatThrownBy(() -> service.importSheet(PROJECT, file(xlsx(HEADER,
                new Object[]{"1", 1, "Pre-construction works"},
                new Object[]{"1.1", 2, "Appointments"}))))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessageContaining("may not edit the WBS");
        verify(wbs, never()).createWbsElement(anyLong(), any());
        verify(wbs, never()).updateWbsElement(anyLong(), anyLong(), any());
    }

    @Test
    void aSheetOfNewElementsOnlyNeedsNoEditPermission() {
        existing(1, "1", "Pre-construction", null);
        lenient().when(access.can("wbs", "edit")).thenReturn(false);

        WbsImportPreviewDto done = service.importSheet(PROJECT, file(xlsx(HEADER,
                new Object[]{"1", 1, "Pre-construction"},
                new Object[]{"1.1", 2, "Appointments"})));

        assertThat(done.applied()).isTrue();
        verify(wbs, times(1)).createWbsElement(eq(PROJECT), any());
        verify(wbs, never()).updateWbsElement(anyLong(), anyLong(), any());
    }

    @Test
    void anExistingElementUnderAnotherParentIsNotMovedAndSaysSo() {
        existing(1, "1.2", "Survey", null);

        WbsImportPreviewDto preview = service.preview(PROJECT, file(xlsx(HEADER, new Object[]{"1.2", 2, "Survey"})));

        assertThat(preview.rows().get(0).action()).isEqualTo(WbsImportAction.UNCHANGED);
        assertThat(preview.rows().get(0).warnings()).singleElement().asString().contains("does not move");
    }

    @Test
    void aMissingParentStopsTheWholeImport() {
        byte[] sheet = xlsx(HEADER,
                new Object[]{"1", 1, "Pre-construction"},
                new Object[]{"2.1", 2, "Orphan"});

        WbsImportPreviewDto preview = service.preview(PROJECT, file(sheet));
        assertThat(preview.errorCount()).isEqualTo(1);
        assertThat(preview.rows().get(1).errors()).singleElement().asString().contains("parent 2");

        assertThatThrownBy(() -> service.importSheet(PROJECT, file(sheet)))
                .isInstanceOf(InvalidRequestException.class);
        verify(wbs, never()).createWbsElement(anyLong(), any());
    }

    @Test
    void aScheduleIdTwiceInTheSheetOrHeldByAnotherElementIsAnError() {
        WbsElement other = existing(9, "9", "Handover", null);
        other.setScheduleId("A900");

        WbsImportPreviewDto preview = service.preview(PROJECT, file(xlsx(HEADER,
                new Object[]{"1", 1, "One", null, null, "A010"},
                new Object[]{"2", 1, "Two", null, null, "A010"},
                new Object[]{"3", 1, "Three", null, null, "A900"})));

        assertThat(preview.rows().get(0).errors()).isEmpty();
        assertThat(preview.rows().get(1).errors()).singleElement().asString().contains("also on row 2");
        assertThat(preview.rows().get(2).errors()).singleElement().asString().contains("already used by 9");
    }

    @Test
    void aRepeatedCodeIsAnError() {
        WbsImportPreviewDto preview = service.preview(PROJECT, file(xlsx(HEADER,
                new Object[]{"1", 1, "One"},
                new Object[]{"1", 1, "One again"})));

        assertThat(preview.rows().get(1).errors()).singleElement().asString().contains("also on row 2");
    }

    @Test
    void aFileThatIsNotAWorkbookCannotBeImported() {
        MockMultipartFile csv = new MockMultipartFile("file", "wbs.csv", "text/csv", "1,Site".getBytes());

        assertThat(service.preview(PROJECT, csv).fileErrors()).hasSize(1);
        assertThatThrownBy(() -> service.importSheet(PROJECT, csv)).isInstanceOf(InvalidRequestException.class);
    }

    @Test
    void anEmptyUploadIsRefused() {
        assertThatThrownBy(() -> service.preview(PROJECT, file(new byte[0])))
                .isInstanceOf(InvalidRequestException.class);
    }
}
