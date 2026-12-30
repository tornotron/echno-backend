package org.tornotron.echno_backend.wbs;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.tornotron.echno_backend.common.exception.InvalidRequestException;
import org.tornotron.echno_backend.common.exception.ResourceNotFoundException;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.modules.access.api.CallerAccess;
import org.tornotron.echno_backend.project.ProjectRepository;
import org.tornotron.echno_backend.wbs.WbsWorkbookReader.SheetRow;
import org.tornotron.echno_backend.wbs.dto.WbsElementCreationDto;
import org.tornotron.echno_backend.wbs.dto.WbsElementDto;
import org.tornotron.echno_backend.wbs.dto.WbsElementUpdateDto;
import org.tornotron.echno_backend.wbs.dto.WbsImportPreviewDto;
import org.tornotron.echno_backend.wbs.dto.WbsImportRowDto;
import org.tornotron.echno_backend.wbs.enums.WbsImportAction;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Imports a client's WBS from an Excel sheet into a project (ClickUp 14zdkkvwtnk), so a WBS the
 * client already has is not typed in one element at a time.
 *
 * <p>The same file is read twice: once for a preview, which writes nothing, and once to import.
 * The rules, which make a second import of the same sheet change nothing:
 * <ul>
 *   <li>A row is matched to an element of the project by its WBS code. No match creates the
 *       element; a match updates it.</li>
 *   <li>A filled cell sets its field; an empty cell leaves the field as it is. An import never
 *       clears a value and never deletes an element missing from the sheet.</li>
 *   <li>A new element goes under the element whose code is its own code without the last part
 *       (1.2.3 under 1.2); a code with no dot is top level. The parent must be in the sheet or
 *       already in the project. An existing element is never moved.</li>
 *   <li>A Schedule ID may appear once in the sheet, and not on an element of the project with
 *       another code.</li>
 *   <li>Any error anywhere stops the whole import; nothing is written until the sheet is clean.</li>
 * </ul>
 * New elements are created through {@link WbsElementService#createWbsElement} and changes go
 * through {@link WbsElementService#updateWbsElement}, so an import is checked the same way as the
 * screens.
 */
@Service
public class WbsImportService {

    static final long MAX_FILE_BYTES = 5L * 1024 * 1024;

    private final WbsElementRepository elements;
    private final ProjectRepository projects;
    private final WbsElementService wbs;
    private final CallerAccess access;

    public WbsImportService(WbsElementRepository elements, ProjectRepository projects, WbsElementService wbs,
                            CallerAccess access) {
        this.elements = elements;
        this.projects = projects;
        this.wbs = wbs;
        this.access = access;
    }

    @Transactional(readOnly = true)
    public WbsImportPreviewDto preview(Long projectId, MultipartFile file) {
        return plan(projectId, file).preview(false);
    }

    /**
     * Creates and updates activities from the sheet in one transaction, parents before children.
     *
     * <p>The endpoint's guard asks for {@code wbs:create}. A sheet that also changes existing
     * elements needs {@code wbs:edit} as well, the permission the element edit endpoints ask for,
     * so a role that may only add elements cannot rewrite the ones already there through an
     * import. A sheet of new elements only still needs nothing more than create.
     *
     * @throws InvalidRequestException if any row has a problem, in which case nothing is imported
     * @throws AccessDeniedException   if the sheet updates elements and the caller may not edit the WBS
     */
    @Transactional
    public WbsImportPreviewDto importSheet(Long projectId, MultipartFile file) {
        Plan plan = plan(projectId, file);
        if (plan.errorCount() > 0) {
            throw new InvalidRequestException("The sheet has " + plan.errorCount()
                    + " problem(s), so nothing was imported. Preview it to see them.");
        }
        boolean updates = plan.rows.stream().anyMatch(r -> r.action == WbsImportAction.UPDATE);
        if (updates && !access.can(WbsAccess.AREA, "edit")) {
            throw new AccessDeniedException("This sheet changes existing WBS elements, and you may not edit the WBS");
        }
        Map<String, Long> idByCode = new HashMap<>();
        plan.existing.forEach((code, element) -> idByCode.put(code, element.getId()));

        // Parents before children, whatever order the sheet has them in.
        List<PlannedRow> creates = plan.rows.stream()
                .filter(r -> r.action == WbsImportAction.CREATE)
                .sorted(Comparator.comparingInt((PlannedRow r) -> depth(r.row.wbsCode()))
                        .thenComparingInt(r -> r.row.rowNumber()))
                .toList();
        for (PlannedRow r : creates) {
            SheetRow row = r.row;
            WbsElementCreationDto dto = WbsElementCreationDto.builder()
                    .wbsCode(row.wbsCode())
                    .title(row.title())
                    .parentId(r.parentCode == null ? null : idByCode.get(r.parentCode))
                    .sortOrder(row.rowNumber())
                    .workPackage(row.workPackage())
                    .doneBy(row.doneBy())
                    .scheduleId(row.scheduleId())
                    .budgetedCost(row.budget())
                    .build();
            WbsElementDto created = wbs.createWbsElement(projectId, dto);
            idByCode.put(row.wbsCode(), created.id());
        }
        for (PlannedRow r : plan.rows) {
            if (r.action == WbsImportAction.UPDATE) {
                wbs.updateWbsElement(projectId, plan.existing.get(r.row.wbsCode()).getId(), r.update);
            }
        }
        return plan.preview(true);
    }

    private Plan plan(Long projectId, MultipartFile file) {
        Long orgId = TenantContext.getCurrentOrgId();
        if (!projects.existsByIdAndOrganization_Id(projectId, orgId)) {
            throw new ResourceNotFoundException("Project with ID " + projectId + " was not found in this organization");
        }
        if (file == null || file.isEmpty()) {
            throw new InvalidRequestException("Choose an Excel file (.xlsx) to import");
        }
        if (file.getSize() > MAX_FILE_BYTES) {
            throw new InvalidRequestException("The file is larger than 5 MB");
        }
        WbsWorkbookReader.Result read;
        try (InputStream in = file.getInputStream()) {
            read = WbsWorkbookReader.read(in);
        } catch (IOException e) {
            throw new InvalidRequestException("The uploaded file could not be read");
        }

        Map<String, WbsElement> existing = new HashMap<>();
        Map<String, WbsElement> bySchedule = new HashMap<>();
        for (WbsElement e : elements.findByProjectIdAndOrganization_IdOrderByWbsCodeAsc(projectId, orgId)) {
            existing.put(e.getWbsCode(), e);
            if (e.getScheduleId() != null) {
                bySchedule.put(e.getScheduleId(), e);
            }
        }

        Set<String> sheetCodes = new HashSet<>();
        for (SheetRow row : read.rows()) {
            if (row.wbsCode() != null) {
                sheetCodes.add(row.wbsCode());
            }
        }

        Map<String, Integer> codeSeenAt = new HashMap<>();
        Map<String, Integer> scheduleSeenAt = new HashMap<>();
        List<PlannedRow> planned = new ArrayList<>();
        for (SheetRow row : read.rows()) {
            List<String> errors = new ArrayList<>(row.errors());
            List<String> warnings = new ArrayList<>(row.warnings());
            String code = row.wbsCode();
            String parentCode = code == null ? null : parentOf(code);

            if (code != null) {
                Integer first = codeSeenAt.putIfAbsent(code, row.rowNumber());
                if (first != null) {
                    errors.add("WBS code " + code + " is also on row " + first + ".");
                }
            }
            if (row.scheduleId() != null) {
                Integer first = scheduleSeenAt.putIfAbsent(row.scheduleId(), row.rowNumber());
                if (first != null) {
                    errors.add("Schedule ID " + row.scheduleId() + " is also on row " + first + ".");
                }
                WbsElement holder = bySchedule.get(row.scheduleId());
                if (holder != null && !holder.getWbsCode().equals(code)) {
                    errors.add("Schedule ID " + row.scheduleId() + " is already used by " + holder.getWbsCode()
                            + " in this project.");
                }
            }

            WbsElement match = code == null ? null : existing.get(code);
            WbsImportAction action;
            WbsElementUpdateDto update = null;
            if (match == null) {
                action = WbsImportAction.CREATE;
                if (parentCode != null && !sheetCodes.contains(parentCode) && !existing.containsKey(parentCode)) {
                    errors.add("Its parent " + parentCode + " is neither in the sheet nor in the project.");
                }
            } else {
                update = changes(match, row);
                action = update == null ? WbsImportAction.UNCHANGED : WbsImportAction.UPDATE;
                String currentParent = match.getParent() == null ? null : match.getParent().getWbsCode();
                if (!Objects.equals(currentParent, parentCode)) {
                    warnings.add("Already in the project under " + (currentParent == null ? "the top level" : currentParent)
                            + "; the import does not move it.");
                }
            }
            planned.add(new PlannedRow(row, parentCode, action, update, errors, warnings));
        }
        return new Plan(read, planned, existing);
    }

    // The fields a filled cell would change; null when there are none.
    private static WbsElementUpdateDto changes(WbsElement e, SheetRow row) {
        WbsElementUpdateDto.WbsElementUpdateDtoBuilder dto = WbsElementUpdateDto.builder();
        boolean changed = false;
        if (row.title() != null && !row.title().equals(e.getTitle())) {
            dto.title(row.title());
            changed = true;
        }
        if (row.workPackage() != null && !row.workPackage().equals(e.getWorkPackage())) {
            dto.workPackage(row.workPackage());
            changed = true;
        }
        if (row.doneBy() != null && !row.doneBy().equals(e.getDoneBy())) {
            dto.doneBy(row.doneBy());
            changed = true;
        }
        if (row.scheduleId() != null && !row.scheduleId().equals(e.getScheduleId())) {
            dto.scheduleId(row.scheduleId());
            changed = true;
        }
        if (row.budget() != null && !sameAmount(row.budget(), e.getBudgetedCost())) {
            dto.budgetedCost(row.budget());
            changed = true;
        }
        return changed ? dto.build() : null;
    }

    private static boolean sameAmount(BigDecimal a, BigDecimal b) {
        return b != null && a.compareTo(b) == 0;
    }

    static String parentOf(String code) {
        int dot = code.lastIndexOf('.');
        return dot <= 0 ? null : code.substring(0, dot);
    }

    private static int depth(String code) {
        return code.split("\\.", -1).length;
    }

    private record PlannedRow(SheetRow row, String parentCode, WbsImportAction action,
                              WbsElementUpdateDto update, List<String> errors, List<String> warnings) {}

    private record Plan(WbsWorkbookReader.Result read, List<PlannedRow> rows, Map<String, WbsElement> existing) {

        int errorCount() {
            return read.fileErrors().size() + (int) rows.stream().filter(r -> !r.errors.isEmpty()).count();
        }

        WbsImportPreviewDto preview(boolean applied) {
            int create = 0;
            int update = 0;
            int unchanged = 0;
            List<WbsImportRowDto> out = new ArrayList<>(rows.size());
            for (PlannedRow r : rows) {
                switch (r.action) {
                    case CREATE -> create++;
                    case UPDATE -> update++;
                    case UNCHANGED -> unchanged++;
                }
                SheetRow s = r.row;
                out.add(new WbsImportRowDto(s.rowNumber(), s.wbsCode(), s.level(), s.title(), s.workPackage(),
                        s.doneBy(), s.scheduleId(), s.budget(), r.parentCode, r.action, List.copyOf(r.errors),
                        List.copyOf(r.warnings)));
            }
            return new WbsImportPreviewDto(read.sheetName(), out, read.fileErrors(), create, update, unchanged,
                    errorCount(), applied);
        }
    }
}
