package org.tornotron.echno_backend.modules.assistant.provider;

import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.security.access.AccessDeniedException;
import org.tornotron.echno_backend.inventoryTransaction.InventoryService;
import org.tornotron.echno_backend.material.MaterialService;
import org.tornotron.echno_backend.material.dto.MaterialDto;
import org.tornotron.echno_backend.modules.assistant.api.EvidenceUnit;
import org.tornotron.echno_backend.modules.assistant.api.ProviderDescriptor;
import org.tornotron.echno_backend.modules.assistant.api.ProviderResult;
import org.tornotron.echno_backend.modules.assistant.api.Question;
import org.tornotron.echno_backend.modules.assistant.api.Scope;
import org.tornotron.echno_backend.modules.assistant.api.Subject;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MaterialProviderTest {

    private final MaterialService materialService = mock(MaterialService.class);
    private final InventoryService inventoryService = mock(InventoryService.class);
    private final MaterialProvider provider = new MaterialProvider(materialService, inventoryService);

    @Test
    @DisplayName("Descriptor accurately declares subjects, capabilities, and fields")
    void describesItself() {
        ProviderDescriptor descriptor = provider.describe();

        assertThat(descriptor.id()).isEqualTo("material");
        assertThat(descriptor.subjects()).containsExactly(Subject.MATERIAL);
        assertThat(descriptor.needsPeriod()).isFalse();
        assertThat(descriptor.carriesPersonalData()).isFalse();
        assertThat(descriptor.fields()).extracting("name")
                .containsExactly("materialId", "materialName", "sku", "unit",
                        "currentStock", "reorderLevel", "catalogueCoverage");
    }

    @Test
    @DisplayName("Retrieves project stock and builds evidence units")
    void retrievesProjectStockAndBuildsEvidence() {
        Long projectId = 101L;
        Question question = new Question("How much cement and steel is on site?");
        Scope scope = new Scope(projectId, LocalDate.now(), LocalDate.now(), null);

        MaterialDto cement = new MaterialDto(
                1L, "CEM-001", "OPC 53 Cement", "BAGS", null, null, null, null,
                null, null, null, null, null, null, 50.0, null, null);
        MaterialDto steel = new MaterialDto(
                2L, "STL-002", "12mm TMT Steel Rebars", "TONNES", null, null, null, null,
                null, null, null, null, null, null, 10.0, null, null);

        when(materialService.getAllMaterials(anyInt(), anyInt()))
                .thenReturn(new PageImpl<>(List.of(cement, steel)));
        when(inventoryService.getCurrentStock(eq(1L), eq(projectId))).thenReturn(25.0);
        when(inventoryService.getCurrentStock(eq(2L), eq(projectId))).thenReturn(15.0);

        ProviderResult result = provider.retrieve(question, scope);

        assertThat(result).isInstanceOf(ProviderResult.Evidence.class);
        List<EvidenceUnit> units = ((ProviderResult.Evidence) result).units();
        assertThat(units).hasSize(2);

        EvidenceUnit cementUnit = units.stream()
                .filter(u -> "1".equals(u.source().id()))
                .findFirst().orElseThrow();
        assertThat(cementUnit.providerId()).isEqualTo("material");
        assertThat(cementUnit.source().type()).isEqualTo("material");
        assertThat(cementUnit.values()).containsEntry("materialName", "OPC 53 Cement")
                .containsEntry("currentStock", 25.0)
                .containsEntry("reorderLevel", 50.0);

        EvidenceUnit steelUnit = units.stream()
                .filter(u -> "2".equals(u.source().id()))
                .findFirst().orElseThrow();
        assertThat(steelUnit.values()).containsEntry("materialName", "12mm TMT Steel Rebars")
                .containsEntry("currentStock", 15.0)
                .containsEntry("reorderLevel", 10.0);
    }

    @Test
    @DisplayName("Returns Empty when catalogue has no materials")
    void returnsEmptyWhenNoMaterials() {
        when(materialService.getAllMaterials(anyInt(), anyInt()))
                .thenReturn(new PageImpl<>(List.of()));

        ProviderResult result = provider.retrieve(new Question("Any materials?"),
                new Scope(101L, LocalDate.now(), LocalDate.now(), null));

        assertThat(result).isInstanceOf(ProviderResult.Empty.class);
        assertThat(((ProviderResult.Empty) result).lookedFor()).contains("materials in project 101");
    }

    @Test
    @DisplayName("Rethrows AccessDeniedException and sanitizes unexpected errors")
    void rethrowsAccessDeniedAndSanitizesUnexpectedErrors() {
        Scope scope = new Scope(101L, LocalDate.now(), LocalDate.now(), null);
        when(materialService.getAllMaterials(anyInt(), anyInt()))
                .thenThrow(new AccessDeniedException("denied"))
                .thenThrow(new RuntimeException("internal-db-secret"));

        assertThatThrownBy(() -> provider.retrieve(new Question("Any materials?"), scope))
                .isInstanceOf(AccessDeniedException.class);

        ProviderResult fallback = provider.retrieve(new Question("Any materials?"), scope);
        assertThat(fallback).isInstanceOf(ProviderResult.Unavailable.class);
        assertThat(((ProviderResult.Unavailable) fallback).reason()).doesNotContain("internal-db-secret");
    }

    @Test
    @DisplayName("Searches by question terms and ranks exact matches before truncation")
    void searchesByQuestionTermsAndRanksMatches() {
        Long projectId = 101L;
        MaterialDto cement = new MaterialDto(
                205L, "CEM-OPC53", "OPC 53 Cement", "BAGS", null, null, null, null,
                null, null, null, null, null, null, 50.0, null, null);
        MaterialDto additive = new MaterialDto(
                10L, "ADD-001", "Cement Plasticizer", "LITERS", null, null, null, null,
                null, null, null, null, null, null, 5.0, null, null);

        when(materialService.searchMaterialsByName(eq("cement"), eq(0), anyInt()))
                .thenReturn(new PageImpl<>(List.of(additive, cement)));
        when(inventoryService.getCurrentStock(eq(205L), eq(projectId))).thenReturn(120.0);
        when(inventoryService.getCurrentStock(eq(10L), eq(projectId))).thenReturn(null);

        ProviderResult result = provider.retrieve(
                new Question("How much OPC 53 Cement is left?"),
                new Scope(projectId, LocalDate.now(), LocalDate.now(), null));

        assertThat(result).isInstanceOf(ProviderResult.Evidence.class);
        List<EvidenceUnit> units = ((ProviderResult.Evidence) result).units();
        assertThat(units).hasSize(2);
        assertThat(units.get(0).values()).containsEntry("materialId", 205L).containsEntry("currentStock", 120.0);
        assertThat(units.get(1).values()).containsEntry("materialId", 10L).containsEntry("currentStock", 0.0);
        assertThat(units.get(0).relevance()).isGreaterThan(units.get(1).relevance());
        verify(materialService, never()).getAllMaterials(anyInt(), anyInt());
    }

    @Test
    @DisplayName("Marks catalogueCoverage partial when broad query exceeds unit limit")
    void marksCatalogueCoveragePartialWhenExceedingLimit() {
        Long projectId = 101L;
        List<MaterialDto> many = new java.util.ArrayList<>();
        for (long i = 1; i <= 25; i++) {
            many.add(new MaterialDto(i, "SKU-" + i, "Item " + i, "UNITS", null, null, null, null,
                    null, null, null, null, null, null, 1.0, null, null));
        }
        when(materialService.getAllMaterials(0, 100)).thenReturn(new PageImpl<>(many));
        when(inventoryService.getCurrentStock(anyLong(), eq(projectId)))
                .thenReturn(10.0);

        ProviderResult result = provider.retrieve(
                new Question("Show all material stock"),
                new Scope(projectId, LocalDate.now(), LocalDate.now(), null));

        assertThat(result).isInstanceOf(ProviderResult.Evidence.class);
        List<EvidenceUnit> units = ((ProviderResult.Evidence) result).units();
        assertThat(units).hasSize(MaterialProvider.MAX_UNITS);
        assertThat(units).allSatisfy(u ->
                assertThat(u.values().get("catalogueCoverage").toString()).startsWith("partial:"));
    }

    @Test
    @DisplayName("Returns sanitized Unavailable when getCurrentStock fails instead of reporting zero stock")
    void returnsUnavailableWhenStockLookupFails() {
        Long projectId = 101L;
        MaterialDto cement = new MaterialDto(
                1L, "CEM-001", "OPC 53 Cement", "BAGS", null, null, null, null,
                null, null, null, null, null, null, 50.0, null, null);
        when(materialService.getAllMaterials(anyInt(), anyInt()))
                .thenReturn(new PageImpl<>(List.of(cement)));
        when(inventoryService.getCurrentStock(1L, projectId))
                .thenThrow(new RuntimeException("inventory-db-secret"));

        ProviderResult result = provider.retrieve(
                new Question("Show all stock"),
                new Scope(projectId, LocalDate.now(), LocalDate.now(), null));

        assertThat(result).isInstanceOf(ProviderResult.Unavailable.class);
        assertThat(((ProviderResult.Unavailable) result).reason())
                .doesNotContain("inventory-db-secret")
                .contains("stock could not be read");
    }

    @Test
    @DisplayName("Treats low-on-stock questions as broad catalogue reads and marks partial coverage")
    void treatsLowStockQuestionAsBroadReadWithPartialCoverage() {
        Long projectId = 101L;
        List<MaterialDto> many = new java.util.ArrayList<>();
        many.add(new MaterialDto(1L, "PNT-001", "Low-VOC Paint", "LITERS", null, null, null, null,
                null, null, null, null, null, null, 5.0, null, null));
        for (long i = 2; i <= 25; i++) {
            many.add(new MaterialDto(i, "SKU-" + i, "Item " + i, "UNITS", null, null, null, null,
                    null, null, null, null, null, null, 1.0, null, null));
        }
        when(materialService.getAllMaterials(0, 100)).thenReturn(new PageImpl<>(many));
        when(inventoryService.getCurrentStock(anyLong(), eq(projectId))).thenReturn(1.0);

        ProviderResult result = provider.retrieve(
                new Question("Which materials are low on stock?"),
                new Scope(projectId, LocalDate.now(), LocalDate.now(), null));

        verify(materialService, never()).searchMaterialsByName(eq("low"), anyInt(), anyInt());
        verify(materialService).getAllMaterials(0, 100);
        assertThat(result).isInstanceOf(ProviderResult.Evidence.class);
        List<EvidenceUnit> units = ((ProviderResult.Evidence) result).units();
        assertThat(units).hasSize(MaterialProvider.MAX_UNITS);
        assertThat(units).allSatisfy(u ->
                assertThat(u.values().get("catalogueCoverage").toString()).startsWith("partial:"));
    }

    @Test
    @DisplayName("Matches whole words only so short material names do not match inside longer words")
    void matchesWholeWordsOnlyAndScoresExactSku() {
        Long projectId = 101L;
        MaterialDto sand = new MaterialDto(
                1L, "SND-001", "Sand", "TONNES", null, null, null, null,
                null, null, null, null, null, null, 10.0, null, null);
        MaterialDto tie = new MaterialDto(
                2L, "TIE-001", "Tie", "UNITS", null, null, null, null,
                null, null, null, null, null, null, 50.0, null, null);
        MaterialDto brick = new MaterialDto(
                3L, "BRK-999", "Red Bricks", "UNITS", null, null, null, null,
                null, null, null, null, null, null, 500.0, null, null);

        when(materialService.getAllMaterials(anyInt(), anyInt()))
                .thenReturn(new PageImpl<>(List.of(sand, tie, brick)));
        when(inventoryService.getCurrentStock(anyLong(), eq(projectId))).thenReturn(100.0);

        ProviderResult result = provider.retrieve(
                new Question("How many thousand tied BRK-999 bricks?"),
                new Scope(projectId, LocalDate.now(), LocalDate.now(), null));

        assertThat(result).isInstanceOf(ProviderResult.Evidence.class);
        List<EvidenceUnit> units = ((ProviderResult.Evidence) result).units();
        EvidenceUnit sandUnit = units.stream().filter(u -> "1".equals(u.source().id())).findFirst().orElseThrow();
        EvidenceUnit tieUnit = units.stream().filter(u -> "2".equals(u.source().id())).findFirst().orElseThrow();
        EvidenceUnit brickUnit = units.stream().filter(u -> "3".equals(u.source().id())).findFirst().orElseThrow();

        assertThat(sandUnit.relevance()).isEqualTo(0.1);
        assertThat(tieUnit.relevance()).isEqualTo(0.1);
        assertThat(brickUnit.relevance()).isEqualTo(1.0);
    }
}
