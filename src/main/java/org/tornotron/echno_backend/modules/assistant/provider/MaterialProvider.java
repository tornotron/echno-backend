package org.tornotron.echno_backend.modules.assistant.provider;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;
import org.tornotron.echno_backend.inventoryTransaction.InventoryService;
import org.tornotron.echno_backend.material.MaterialService;
import org.tornotron.echno_backend.material.dto.MaterialDto;
import org.tornotron.echno_backend.modules.assistant.AssistantModuleEnabled;
import org.tornotron.echno_backend.modules.assistant.api.AssistantProvider;
import org.tornotron.echno_backend.modules.assistant.api.CostProfile;
import org.tornotron.echno_backend.modules.assistant.api.EvidenceUnit;
import org.tornotron.echno_backend.modules.assistant.api.FieldSpec;
import org.tornotron.echno_backend.modules.assistant.api.ProviderDescriptor;
import org.tornotron.echno_backend.modules.assistant.api.ProviderResult;
import org.tornotron.echno_backend.modules.assistant.api.Question;
import org.tornotron.echno_backend.modules.assistant.api.Scope;
import org.tornotron.echno_backend.modules.assistant.api.SourceRef;
import org.tornotron.echno_backend.modules.assistant.api.Subject;

/**
 * Answers questions about materials, current stock on site, and reorder levels.
 *
 * <p>Uses {@link MaterialService#searchMaterialsByName(String, int, int)} when the question names
 * specific materials and ranks candidates before capping to avoid discarding relevant entries
 * behind an arbitrary catalogue prefix. Queries project stock through
 * {@link InventoryService#getCurrentStock(Long, Long)} under the same guard as
 * {@code MaterialController#getMaterialWithStock} and
 * {@code MaterialControllerWeb#getMaterialWithStock}.
 */
@Slf4j
@Component
@AssistantModuleEnabled
public class MaterialProvider implements AssistantProvider {

    public static final String ID = "material";
    public static final String READ_GUARD = "@access.can('materials', 'read')";
    private static final int PAGE_SIZE = 100;
    private static final int SEARCH_PAGE_SIZE = 25;
    private static final int MAX_SEARCH_TERMS = 5;
    static final int MAX_UNITS = 20;

    private static final Set<String> STOP_WORDS = Set.of(
            "how", "much", "many", "what", "which", "where", "when", "who",
            "the", "and", "for", "with", "are", "was", "were", "has", "have", "had",
            "our", "your", "this", "that", "from", "into", "about", "there", "left",
            "site", "project", "current", "stock", "stocks", "level", "levels",
            "quantity", "quantities", "available", "material", "materials", "inventory",
            "reorder", "below", "under", "above", "low", "short", "shortage", "running",
            "empty", "out", "need", "needs", "needed", "missing", "minimum", "min", "max",
            "status", "remaining", "show", "list", "give", "tell", "check",
            "find", "get", "any", "all", "total", "please", "now", "today"
    );

    private record RankedMaterial(MaterialDto material, double relevance) {
    }

    private final MaterialService materialService;
    private final InventoryService inventoryService;

    public MaterialProvider(MaterialService materialService, InventoryService inventoryService) {
        this.materialService = materialService;
        this.inventoryService = inventoryService;
    }

    @Override
    public ProviderDescriptor describe() {
        return new ProviderDescriptor(
                ID,
                "Answers questions about materials, stock quantities on site, and reorder levels for a project.",
                List.of(
                        new FieldSpec("materialId", "id", "Unique identifier of the material."),
                        new FieldSpec("materialName", "name", "Descriptive name of the material."),
                        new FieldSpec("sku", "code", "Stock Keeping Unit or item code."),
                        new FieldSpec("unit", "unit", "Unit of measurement (e.g. bags, tonnes, meters)."),
                        new FieldSpec("currentStock", "quantity", "Quantity currently on hand for the project."),
                        new FieldSpec("reorderLevel", "quantity", "Minimum stock threshold before reordering is needed."),
                        new FieldSpec("catalogueCoverage", "text", "Present when results cover only a partial subset of the catalogue.")
                ),
                Set.of(Subject.MATERIAL),
                false,
                false,
                new CostProfile(500, 0)
        );
    }

    @Override
    @PreAuthorize(READ_GUARD)
    public ProviderResult retrieve(Question question, Scope scope) {
        if (scope == null || scope.projectId() == null) {
            return new ProviderResult.Unavailable("A project is required to check material stock.");
        }

        String rawQuestion = question != null && question.text() != null ? question.text() : "";
        String normalizedQuestion = rawQuestion.toLowerCase(Locale.ROOT);
        List<String> terms = extractSearchTerms(normalizedQuestion);

        Map<Long, MaterialDto> candidates = new LinkedHashMap<>();
        boolean incompleteCoverage = false;

        try {
            if (!terms.isEmpty()) {
                for (String term : terms) {
                    Page<MaterialDto> found = materialService.searchMaterialsByName(term, 0, SEARCH_PAGE_SIZE);
                    if (found == null) {
                        continue;
                    }
                    addCandidates(found.getContent(), candidates);
                    if (found.hasNext()) {
                        incompleteCoverage = true;
                    }
                }
            }

            if (candidates.isEmpty()) {
                Page<MaterialDto> page = materialService.getAllMaterials(0, PAGE_SIZE);
                if (page == null || page.isEmpty()) {
                    return new ProviderResult.Empty("materials in project " + scope.projectId());
                }
                addCandidates(page.getContent(), candidates);
                if (page.hasNext()) {
                    incompleteCoverage = true;
                }
            }
        } catch (AccessDeniedException e) {
            throw e;
        } catch (Exception e) {
            log.error("Failed to read materials for project {}: {}", scope.projectId(), e.getMessage(), e);
            return new ProviderResult.Unavailable("Material service could not be reached.");
        }

        if (candidates.isEmpty()) {
            return new ProviderResult.Empty("materials matching question in project " + scope.projectId());
        }

        List<RankedMaterial> ranked = candidates.values().stream()
                .map(mat -> new RankedMaterial(mat, score(mat, terms, normalizedQuestion)))
                .sorted(Comparator.comparingDouble(RankedMaterial::relevance).reversed()
                        .thenComparing(r -> safeLower(r.material().materialName()))
                        .thenComparing(r -> r.material().id()))
                .toList();

        if (ranked.size() > MAX_UNITS) {
            incompleteCoverage = true;
            ranked = ranked.subList(0, MAX_UNITS);
        }

        List<EvidenceUnit> units = new ArrayList<>(ranked.size());
        for (RankedMaterial item : ranked) {
            MaterialDto mat = item.material();
            Double stock;
            try {
                stock = inventoryService.getCurrentStock(mat.id(), scope.projectId());
            } catch (AccessDeniedException e) {
                throw e;
            } catch (Exception e) {
                log.error("Failed to read stock for material {} at project {}: {}",
                        mat.id(), scope.projectId(), e.getMessage(), e);
                return new ProviderResult.Unavailable("Material stock could not be read right now.");
            }
            if (stock == null) {
                stock = 0.0;
            }

            Map<String, Object> values = new HashMap<>();
            values.put("materialId", mat.id());
            values.put("materialName", mat.materialName() != null ? mat.materialName() : "");
            values.put("sku", mat.sku() != null ? mat.sku() : "");
            values.put("unit", mat.unit() != null ? mat.unit() : "units");
            values.put("currentStock", stock);
            values.put("reorderLevel", mat.reorderLevel() != null ? mat.reorderLevel() : 0.0);
            if (incompleteCoverage) {
                values.put("catalogueCoverage",
                        "partial: additional materials exist beyond the returned subset");
            }

            units.add(new EvidenceUnit(
                    "material:" + mat.id() + ":project-" + scope.projectId(),
                    ID,
                    "material-stock",
                    values,
                    SourceRef.entity("material", Long.toString(mat.id())),
                    item.relevance()
            ));
        }

        return new ProviderResult.Evidence(units);
    }

    private static void addCandidates(List<MaterialDto> items, Map<Long, MaterialDto> into) {
        if (items == null) {
            return;
        }
        for (MaterialDto mat : items) {
            if (mat != null && mat.id() != null) {
                into.putIfAbsent(mat.id(), mat);
            }
        }
    }

    private static List<String> extractSearchTerms(String normalizedQuestion) {
        if (normalizedQuestion.isBlank()) {
            return List.of();
        }
        Set<String> terms = new LinkedHashSet<>();
        for (String token : normalizedQuestion.split("[^a-z0-9]+")) {
            if (token.length() >= 3 && !STOP_WORDS.contains(token)) {
                terms.add(token);
                if (terms.size() >= MAX_SEARCH_TERMS) {
                    break;
                }
            }
        }
        return List.copyOf(terms);
    }

    private static double score(MaterialDto mat, List<String> terms, String normalizedQuestion) {
        String name = safeLower(mat.materialName());
        String sku = safeLower(mat.sku());
        if (!sku.isEmpty() && sku.length() >= 3 && containsWholePhrase(normalizedQuestion, sku)) {
            return 1.0;
        }
        if (!name.isEmpty() && containsWholePhrase(normalizedQuestion, name)) {
            return 1.0;
        }
        if (terms.isEmpty()) {
            return 0.1;
        }
        Set<String> nameTokens = tokensOf(name);
        Set<String> skuTokens = tokensOf(sku);
        int matched = 0;
        for (String term : terms) {
            if (nameTokens.contains(term) || skuTokens.contains(term)) {
                matched++;
            }
        }
        return matched == 0 ? 0.1 : 0.5 + 0.45 * ((double) matched / terms.size());
    }

    private static boolean containsWholePhrase(String text, String phrase) {
        Pattern pattern = Pattern.compile("(?<![a-z0-9])" + Pattern.quote(phrase) + "(?![a-z0-9])");
        return pattern.matcher(text).find();
    }

    private static Set<String> tokensOf(String value) {
        if (value.isBlank()) {
            return Set.of();
        }
        Set<String> tokens = new LinkedHashSet<>();
        for (String token : value.split("[^a-z0-9]+")) {
            if (!token.isEmpty()) {
                tokens.add(token);
            }
        }
        return tokens;
    }

    private static String safeLower(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT);
    }
}
