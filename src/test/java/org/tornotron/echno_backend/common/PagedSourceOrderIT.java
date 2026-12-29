package org.tornotron.echno_backend.common;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.tornotron.echno_backend.billing.Feature;
import org.tornotron.echno_backend.billing.enums.FeatureType;
import org.tornotron.echno_backend.billing.repositories.FeatureRepository;
import org.tornotron.echno_backend.modules.inspections.dataset.DatasetExportRun;
import org.tornotron.echno_backend.modules.inspections.dataset.DatasetExportRunRepository;
import org.tornotron.echno_backend.organization.Organization;
import org.tornotron.echno_backend.support.AbstractIntegrationTest;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Lists that are sliced into pages after they are read need an order with no ties. Every row
 * here shares its primary sort value, which leaves the id to decide.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class PagedSourceOrderIT extends AbstractIntegrationTest {

    @Autowired
    private DatasetExportRunRepository runRepository;

    @Autowired
    private FeatureRepository featureRepository;

    @Autowired
    private TestEntityManager em;

    @Test
    void exportRunsStartedAtTheSameMomentListByIdDescending() {
        Organization org = new Organization();
        org.setOrganizationName("Run Order Org");
        org.setOrganizationAddress("address");
        org.setOrganizationEmail("run-order@example.test");
        org.setOrganizationPhone("0000000000");
        em.persist(org);

        List<String> ids = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            DatasetExportRun run = new DatasetExportRun();
            run.setOrganization(org);
            run.setRunKey("run-order-" + i);
            run.setTriggeredBy("test");
            run.setStartedAt(LocalDateTime.of(2026, 1, 1, 9, 0));
            em.persist(run);
            ids.add(run.getId().toString());
        }
        em.flush();
        em.clear();

        // The database compares UUIDs as unsigned bytes, which is the order of their text form.
        ids.sort(Comparator.reverseOrder());

        assertThat(runRepository.findByOrganization_IdOrderByStartedAtDescIdDesc(org.getId()))
                .extracting(run -> run.getId().toString())
                .containsExactlyElementsOf(ids);
    }

    @Test
    void featuresOfOneCategoryListByIdAscending() {
        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            Feature feature = Feature.builder()
                    .code("order-test-" + i)
                    .name("Order test " + i)
                    .featureType(FeatureType.values()[0])
                    .category("order-test")
                    .build();
            em.persist(feature);
            ids.add(feature.getId());
        }
        em.flush();
        // Rewriting the first rows moves them behind the others in storage.
        em.getEntityManager()
                .createQuery("UPDATE Feature f SET f.name = 'renamed' WHERE f.id IN :ids")
                .setParameter("ids", ids.subList(0, 3))
                .executeUpdate();
        em.clear();

        assertThat(featureRepository.findByIsActiveTrueOrderByCategoryAscIdAsc())
                .filteredOn(feature -> "order-test".equals(feature.getCategory()))
                .extracting(Feature::getId)
                .containsExactlyElementsOf(ids);
    }
}
