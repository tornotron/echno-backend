package org.tornotron.echno_backend.modules.inspections.service;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.tornotron.echno_backend.modules.access.api.ScopeAwareArea;

/**
 * Registers {@code inspections} and {@code ncrs} as areas told apart by project; what that means for
 * their handlers is on {@link InspectionReads}.
 */
@Configuration(proxyBeanMethods = false)
public class InspectionAreas {

    @Bean
    ScopeAwareArea inspectionsArea() {
        return ScopeAwareArea.byProject(InspectionReads.INSPECTIONS);
    }

    @Bean
    ScopeAwareArea ncrsArea() {
        return ScopeAwareArea.byProject(InspectionReads.NCRS);
    }
}
