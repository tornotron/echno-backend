package org.tornotron.echno_backend.billing.services;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.tornotron.echno_backend.billing.Feature;
import org.tornotron.echno_backend.billing.dto.FeatureCreateDto;
import org.tornotron.echno_backend.billing.enums.FeatureType;
import org.tornotron.echno_backend.billing.repositories.FeatureRepository;
import org.tornotron.echno_backend.common.exception.ResourceNotFoundException;

import java.util.List;

@Service
@Slf4j
@RequiredArgsConstructor
public class FeatureService {

    private final FeatureRepository featureRepository;

    public List<Feature> getAllActiveFeatures() {
        return featureRepository.findByIsActiveTrueOrderByCategoryAscIdAsc();
    }

    /**
     * Returns the whole billing feature catalogue, including features not currently on sale.
     *
     * <p>Deliberately unpaginated. The catalogue is a fixed enum-like table describing what the
     * product can sell; it changes when the product changes, not with tenant activity, and it is
     * not per-tenant data. Callers need it whole in order to resolve a subscription's feature
     * codes.
     *
     * @return Every feature in the catalogue.
     */
    public List<Feature> getAllFeatures() {
        return featureRepository.findAll();
    }

    public Feature getFeatureById(Long id) {
        return featureRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Feature with ID " + id + " was not found"));
    }

    public Feature getFeatureByCode(String code) {
        return featureRepository.findByCodeAndIsActiveTrue(code)
                .orElseThrow(() -> new ResourceNotFoundException("Active feature with code '" + code + "' was not found"));
    }

    @Transactional
    public Feature createFeature(FeatureCreateDto dto) {
        Feature feature = Feature.builder()
                .code(dto.code())
                .name(dto.name())
                .description(dto.description())
                .featureType(FeatureType.valueOf(dto.featureType()))
                .category(dto.category())
                .build();

        feature = featureRepository.save(feature);
        log.info("Created feature: {}", feature.getCode());
        return feature;
    }

    @Transactional
    public Feature updateFeature(Long id, FeatureCreateDto dto) {
        Feature feature = getFeatureById(id);

        feature.setCode(dto.code());
        feature.setName(dto.name());
        feature.setDescription(dto.description());
        feature.setFeatureType(FeatureType.valueOf(dto.featureType()));
        feature.setCategory(dto.category());

        feature = featureRepository.save(feature);
        log.info("Updated feature: {}", feature.getCode());
        return feature;
    }

    @Transactional
    public void deactivateFeature(Long id) {
        Feature feature = getFeatureById(id);
        feature.setIsActive(false);
        featureRepository.save(feature);
        log.info("Deactivated feature: {}", feature.getCode());
    }

    @Transactional
    public void activateFeature(Long id) {
        Feature feature = featureRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Feature with ID " + id + " was not found"));
        feature.setIsActive(true);
        featureRepository.save(feature);
        log.info("Activated feature: {}", feature.getCode());
    }
}
