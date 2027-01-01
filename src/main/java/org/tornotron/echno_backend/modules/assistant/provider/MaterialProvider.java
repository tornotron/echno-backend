package org.tornotron.echno_backend.modules.assistant.provider;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
 * <p>Reads the material catalogue through {@link MaterialService} and queries stock levels
 * through {@link InventoryService#getCurrentStock(Long, Long)} for the project under the same
 * guard as {@code MaterialController#getAllMaterialsPaginated} and
 * {@code MaterialControllerWeb#getAllMaterialsPaginated}.
 */
@Slf4j
@Component
@AssistantModuleEnabled
public class MaterialProvider implements AssistantProvider {

    public static final String ID = "material";
    public static final String READ_GUARD = "@access.can('materials', 'read')";
    private static final int PAGE_SIZE = 100;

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
                        new FieldSpec("reorderLevel", "quantity", "Minimum stock threshold before reordering is needed.")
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

        Page<MaterialDto> page;
        try {
            page = materialService.getAllMaterials(0, PAGE_SIZE);
        } catch (AccessDeniedException e) {
            throw e;
        } catch (Exception e) {
            log.error("Failed to read materials for project {}: {}", scope.projectId(), e.getMessage(), e);
            return new ProviderResult.Unavailable("Material service could not be reached.");
        }

        if (page == null || page.isEmpty()) {
            return new ProviderResult.Empty("materials in project " + scope.projectId());
        }

        List<EvidenceUnit> units = new ArrayList<>();
        for (MaterialDto mat : page.getContent()) {
            if (mat == null || mat.id() == null) {
                continue;
            }

            Double stock;
            try {
                stock = inventoryService.getCurrentStock(mat.id(), scope.projectId());
            } catch (AccessDeniedException e) {
                throw e;
            } catch (Exception e) {
                log.warn("Failed to get stock for material {} at project {}: {}",
                        mat.id(), scope.projectId(), e.getMessage());
                stock = 0.0;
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

            units.add(new EvidenceUnit(
                    "material:" + mat.id() + ":project-" + scope.projectId(),
                    ID,
                    "material-stock",
                    values,
                    SourceRef.entity("material", Long.toString(mat.id())),
                    1.0
            ));
        }

        if (units.isEmpty()) {
            return new ProviderResult.Empty("materials matching question in project " + scope.projectId());
        }

        return new ProviderResult.Evidence(units);
    }
}
