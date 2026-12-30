package org.tornotron.echno_backend.modules.documentingestion.apply;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;
import org.tornotron.echno_backend.common.exception.InvalidRequestException;
import org.tornotron.echno_backend.common.exception.ResourceNotFoundException;
import org.tornotron.echno_backend.common.retry.TransactionRetryTemplate;
import org.tornotron.echno_backend.modules.documentingestion.domain.BoqSheet;
import org.tornotron.echno_backend.modules.documentingestion.domain.Candidate;
import org.tornotron.echno_backend.modules.documentingestion.domain.CandidateKind;
import org.tornotron.echno_backend.modules.documentingestion.domain.CandidateStatus;
import org.tornotron.echno_backend.modules.documentingestion.domain.IngestPackage;
import org.tornotron.echno_backend.modules.documentingestion.domain.PackageStatus;
import org.tornotron.echno_backend.modules.documentingestion.domain.Provenance;
import org.tornotron.echno_backend.modules.documentingestion.domain.SourceRef;
import org.tornotron.echno_backend.modules.documentingestion.dto.BoqWbsResultDto;
import org.tornotron.echno_backend.modules.documentingestion.extraction.boq.BoqCandidates;
import org.tornotron.echno_backend.modules.documentingestion.extraction.boq.BoqField;
import org.tornotron.echno_backend.modules.documentingestion.repository.BoqSheetRepository;
import org.tornotron.echno_backend.modules.documentingestion.repository.CandidateRepository;
import org.tornotron.echno_backend.modules.documentingestion.repository.IngestPackageRepository;
import org.tornotron.echno_backend.modules.documentingestion.repository.ProvenanceRepository;
import org.tornotron.echno_backend.modules.documentingestion.repository.SourceRefRepository;
import org.tornotron.echno_backend.user.UserContextService;
import org.tornotron.echno_backend.wbs.WbsElementService;
import org.tornotron.echno_backend.wbs.dto.WbsElementCreationDto;
import org.tornotron.echno_backend.wbs.dto.WbsElementFlatDto;

/**
 * Builds a WBS in the package's project from the sections of its BOQ, the "BOQ sections become WBS
 * levels" and "section totals as the cost baseline" parts of design section 4.1. Each BOQ sheet
 * becomes an element {@code BOQ-n} and each of its section headings a child {@code BOQ-n.m}, whose
 * budgeted cost is the sum of the accepted rows under that heading: the amount as accepted, or
 * quantity times rate where the row has no amount. A sheet's budget is the sum of its sections.
 *
 * <p>Only rows a person accepted (or already applied) are counted. Codes are numbered from every row
 * read, accepted or not, in the order of the file, so building again after more rows are accepted
 * finds the same codes: an element already there is kept as it is, with its budget and any hand edits,
 * and reported. Each counted row leaves a provenance line on its section's budget, so the cost baseline
 * points back at the rows and cells it was added up from.
 *
 * <p>The write goes through the WBS service and asks the WBS create guard, as creating the elements by
 * hand would. Nothing here runs outside a signed-in person's request.
 */
@Component
@PreAuthorize("isAuthenticated()")
public class BoqWbsBuilder {

    public static final String TARGET_TYPE = MilestoneApplier.TARGET_WBS;
    public static final String WRITE_GUARD = "@access.can('wbs', 'create')";
    static final String CODE_PREFIX = "BOQ-";
    static final String NO_SECTION = "Items before the first section heading";
    static final int TITLE_MAX = 255;
    /** Rows of a package read for one build; more than any BOQ we expect, and a bound on one request. */
    static final int MAX_ROWS = 50_000;
    static final int PAGE = 500;
    static final Set<CandidateStatus> COUNTED = Set.of(CandidateStatus.ACCEPTED, CandidateStatus.APPLIED);

    private final IngestPackageRepository packages;
    private final BoqSheetRepository sheets;
    private final CandidateRepository candidates;
    private final SourceRefRepository sources;
    private final ProvenanceRepository provenance;
    private final WbsElementService wbs;
    private final ApplyGuard guard;
    private final TransactionRetryTemplate retry;
    private final UserContextService userContextService;

    public BoqWbsBuilder(IngestPackageRepository packages, BoqSheetRepository sheets, CandidateRepository candidates,
                         SourceRefRepository sources, ProvenanceRepository provenance, WbsElementService wbs,
                         ApplyGuard guard, TransactionRetryTemplate retry, UserContextService userContextService) {
        this.packages = packages;
        this.sheets = sheets;
        this.candidates = candidates;
        this.sources = sources;
        this.provenance = provenance;
        this.wbs = wbs;
        this.guard = guard;
        this.retry = retry;
        this.userContextService = userContextService;
    }

    public BoqWbsResultDto build(UUID packageId) {
        ApplyGuard.requireSignedIn();
        guard.require(WRITE_GUARD);
        IngestPackage pkg = retry.execute("DocumentIngestion.boqWbsPackage", () -> packages.findByIdScoped(packageId)
                .orElseThrow(() -> new ResourceNotFoundException("No document package " + packageId)));
        if (pkg.getStatus() != PackageStatus.OPEN) {
            throw new InvalidRequestException("The package is archived");
        }
        if (pkg.getProjectId() == null) {
            throw new InvalidRequestException("Link the package to a project first; the WBS is built in a project");
        }
        Long projectId = pkg.getProjectId();
        List<BoqSheet> packageSheets = retry.execute("DocumentIngestion.boqWbsSheets", () -> sheets.findForPackage(packageId));
        List<Candidate> rows = retry.execute("DocumentIngestion.boqWbsRows", () -> loadRows(packageId));
        List<SheetPlan> plan = plan(packageSheets, rows);
        if (plan.stream().noneMatch(s -> s.rows() > 0)) {
            throw new InvalidRequestException("Accept BOQ rows first; the WBS is built from accepted rows only");
        }

        Long userId = userContextService.getCurrentUserId();
        Map<String, Long> existing = retry.execute("DocumentIngestion.boqWbsExisting", () ->
                wbs.getWbsFlatList(projectId).stream()
                        .collect(Collectors.toMap(WbsElementFlatDto::wbsCode, WbsElementFlatDto::id, (a, b) -> a)));
        List<BoqWbsResultDto.BoqWbsElement> out = new ArrayList<>();
        int created = 0;
        int kept = 0;
        int counted = 0;
        int noAmount = 0;
        for (SheetPlan sheet : plan) {
            if (sheet.rows() == 0) {
                continue;
            }
            Long sheetId = existing.get(sheet.code());
            boolean sheetCreated = sheetId == null;
            if (sheetCreated) {
                sheetId = retry.execute("DocumentIngestion.boqWbsSheet", () -> create(projectId, sheet.code(),
                        sheet.title(), "Built from the sections of BOQ sheet " + sheet.title() + ". The budget is the "
                                + "sum of its sections.", null, sheet.ordinal(), sheet.budget(), userId));
                created++;
            } else {
                kept++;
            }
            out.add(new BoqWbsResultDto.BoqWbsElement(sheetId, sheet.code(), sheet.title(), sheet.budget(), sheet.rows(),
                    sheetCreated ? "CREATED" : "KEPT", null));
            for (SectionPlan section : sheet.sections()) {
                if (section.rows().isEmpty()) {
                    continue;
                }
                counted += section.rows().size();
                noAmount += (int) section.rows().stream().filter(r -> r.amount() == null).count();
                Long sectionId = existing.get(section.code());
                boolean sectionCreated = sectionId == null;
                if (sectionCreated) {
                    Long parent = sheetId;
                    sectionId = retry.execute("DocumentIngestion.boqWbsSection", () -> {
                        Long id = create(projectId, section.code(), section.title(), "BOQ section of " + sheet.title()
                                + ". The budget is the sum of its accepted rows.", parent, section.ordinal(),
                                section.budget(), userId);
                        recordProvenance(id, section, userId);
                        return id;
                    });
                    created++;
                } else {
                    kept++;
                }
                out.add(new BoqWbsResultDto.BoqWbsElement(sectionId, section.code(), section.title(), section.budget(),
                        section.rows().size(), sectionCreated ? "CREATED" : "KEPT", sheetId));
            }
        }
        return new BoqWbsResultDto(projectId, created, kept, counted, noAmount, out);
    }

    private List<Candidate> loadRows(UUID packageId) {
        List<Candidate> all = new ArrayList<>();
        for (int page = 0; ; page++) {
            List<Candidate> batch = candidates.findForReview(packageId, CandidateKind.BOQ_ITEM, null, null,
                    PageRequest.of(page, PAGE)).getContent();
            all.addAll(batch);
            if (batch.size() < PAGE) {
                return all;
            }
            if (all.size() > MAX_ROWS) {
                throw new InvalidRequestException("The package holds more than " + MAX_ROWS + " BOQ rows, more than "
                        + "one WBS build reads");
            }
        }
    }

    private Long create(Long projectId, String code, String title, String description, Long parentId, int order,
                        BigDecimal budget, Long userId) {
        WbsElementCreationDto dto = WbsElementCreationDto.builder()
                .wbsCode(code)
                .title(title)
                .description(description)
                .parentId(parentId)
                .sortOrder(order)
                .budgetedCost(budget)
                .build();
        return wbs.createWbsElement(projectId, dto).id();
    }

    private void recordProvenance(Long elementId, SectionPlan section, Long userId) {
        List<UUID> ids = section.rows().stream().map(r -> r.candidate().getId()).toList();
        Map<UUID, SourceRef> amountRefs = sources.findForCandidates(ids).stream()
                .filter(r -> BoqField.AMOUNT.key().equals(r.getField()))
                .collect(Collectors.toMap(SourceRef::getCandidateId, Function.identity(), (a, b) -> a));
        LocalDateTime now = LocalDateTime.now();
        for (CountedRow row : section.rows()) {
            Candidate c = row.candidate();
            SourceRef ref = row.fromAmount() ? amountRefs.get(c.getId()) : null;
            Provenance p = new Provenance();
            p.setOrganization(c.getOrganization());
            p.setTargetType(TARGET_TYPE);
            p.setTargetId(elementId.toString());
            p.setTargetField("budgetedCost");
            Object extracted = c.getPayload().get(BoqField.AMOUNT.key());
            p.setValueExtracted(extracted == null ? null : extracted.toString());
            p.setValueAccepted(row.amount() == null ? null : row.amount().toPlainString());
            p.setSourceRefId(ref == null ? null : ref.getId());
            p.setEnteredByHand(false);
            p.setCandidateId(c.getId());
            p.setAcceptedBy(c.getReviewedBy());
            p.setAcceptedAt(c.getReviewedAt());
            p.setAppliedBy(userId);
            p.setAppliedAt(now);
            provenance.save(p);
        }
    }

    // ------------------------------------------------------------------------------------------ the plan

    /** A counted row: its candidate and the amount it adds, or null when it states none. */
    record CountedRow(Candidate candidate, BigDecimal amount, boolean fromAmount) {
    }

    record SectionPlan(int ordinal, String code, String title, List<CountedRow> rows) {

        BigDecimal budget() {
            return rows.stream().map(CountedRow::amount).filter(a -> a != null).reduce(BigDecimal.ZERO, BigDecimal::add);
        }
    }

    record SheetPlan(int ordinal, String code, String title, List<SectionPlan> sections) {

        int rows() {
            return sections.stream().mapToInt(s -> s.rows().size()).sum();
        }

        BigDecimal budget() {
            return sections.stream().map(SectionPlan::budget).reduce(BigDecimal.ZERO, BigDecimal::add);
        }
    }

    /**
     * The elements to build, from the package's sheets in the order they were found and every BOQ row
     * read from them. Sections are numbered in the order of the file from 1; rows above the first
     * heading go to section 0. A section or sheet with no counted row is in the plan with no rows.
     */
    static List<SheetPlan> plan(List<BoqSheet> sheets, List<Candidate> rows) {
        Map<UUID, List<Candidate>> bySegment = new HashMap<>();
        for (Candidate c : rows) {
            if (c.getSegmentId() != null && c.getStatus() != CandidateStatus.SUPERSEDED) {
                bySegment.computeIfAbsent(c.getSegmentId(), k -> new ArrayList<>()).add(c);
            }
        }
        List<SheetPlan> plan = new ArrayList<>();
        int sheetOrdinal = 0;
        for (BoqSheet sheet : sheets) {
            if (sheet.getSegmentId() == null) {
                continue;
            }
            sheetOrdinal++;
            List<Candidate> sheetRows = new ArrayList<>(bySegment.getOrDefault(sheet.getSegmentId(), List.of()));
            sheetRows.sort(Comparator.comparingInt(BoqWbsBuilder::rowOf));
            // Numbered from the rows as read, so the codes stay put whichever rows are accepted.
            Map<String, Integer> ordinals = new LinkedHashMap<>();
            Map<Integer, String> titles = new HashMap<>();
            Map<Integer, List<CountedRow>> counted = new java.util.TreeMap<>();
            for (Candidate c : sheetRows) {
                String section = text(c.getPayload().get(BoqCandidates.SECTION));
                int ordinal = 0;
                if (section != null) {
                    ordinal = ordinals.computeIfAbsent(section, k -> ordinals.size() + 1);
                    titles.putIfAbsent(ordinal, section);
                }
                List<CountedRow> list = counted.computeIfAbsent(ordinal, k -> new ArrayList<>());
                if (COUNTED.contains(c.getStatus())) {
                    list.add(counted(c, payload(c)));
                }
            }
            String sheetCode = CODE_PREFIX + sheetOrdinal;
            List<SectionPlan> sections = new ArrayList<>();
            counted.forEach((n, list) -> sections.add(new SectionPlan(n, sheetCode + "." + n,
                    n == 0 ? NO_SECTION : cut(titles.get(n)), list)));
            plan.add(new SheetPlan(sheetOrdinal, sheetCode, cut(sheet.getSheetName()), sections));
        }
        return plan;
    }

    private static CountedRow counted(Candidate c, Map<String, Object> payload) {
        BigDecimal amount = number(payload.get(BoqField.AMOUNT.key()));
        if (amount != null) {
            return new CountedRow(c, amount, true);
        }
        BigDecimal quantity = number(payload.get(BoqField.QUANTITY.key()));
        BigDecimal rate = number(payload.get(BoqField.RATE.key()));
        return new CountedRow(c, quantity != null && rate != null ? quantity.multiply(rate) : null, false);
    }

    private static Map<String, Object> payload(Candidate c) {
        return c.getAcceptedPayload() != null ? c.getAcceptedPayload() : c.getPayload();
    }

    private static int rowOf(Candidate c) {
        Object row = c.getPayload().get(BoqCandidates.ROW);
        return row instanceof Number n ? n.intValue() : Integer.MAX_VALUE;
    }

    private static BigDecimal number(Object value) {
        if (value == null || value.toString().isBlank()) {
            return null;
        }
        try {
            return new BigDecimal(value.toString().strip().replace(",", ""));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String text(Object value) {
        if (value == null) {
            return null;
        }
        String s = value.toString().strip();
        return s.isEmpty() ? null : s;
    }

    private static String cut(String s) {
        return s.length() <= TITLE_MAX ? s : s.substring(0, TITLE_MAX);
    }
}
