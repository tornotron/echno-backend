package org.tornotron.echno_backend.modules.access.guard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.env.Environment;
import org.springframework.core.type.AnnotationMetadata;
import org.springframework.core.type.classreading.MetadataReader;
import org.springframework.core.type.filter.AssignableTypeFilter;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.stereotype.Component;
import org.tornotron.echno_backend.common.module.EchnoModule;
import org.tornotron.echno_backend.modules.access.api.AccessPermission;

/**
 * Every permission a module manifest declares is checked by some guard or listed in a
 * {@code @ChecksAccess}. A declared permission nothing checks shows on the Roles screen, and a role
 * granted it gains nothing.
 */
class ManifestPermissionsEnforcedTest {

    private static final String APPLICATION_ROOT = "org.tornotron.echno_backend";

    /**
     * Declared permissions known to have no guard yet, each tracked by its own issue. Remove an
     * entry when its guard lands; the test fails on an entry that is no longer needed.
     */
    private static final Set<String> KNOWN_UNCHECKED = Set.of(
            // No ingest endpoint yet; the assistant build adds it (#1164).
            "assistant:ingest");

    @Test
    void everyManifestPermissionHasAGuardBehindIt() {
        Set<AccessPermission> enforced = enforcedPermissions();
        Set<String> unchecked = new LinkedHashSet<>();
        for (EchnoModule module : realModules()) {
            for (String key : module.manifest().permissions()) {
                if (!enforced.contains(AccessPermission.of(key))) {
                    unchecked.add(key);
                }
            }
        }
        assertThat(unchecked).as("manifest permissions no guard checks").containsExactlyInAnyOrderElementsOf(KNOWN_UNCHECKED);
    }

    @Test
    void theScanSeesTheChecksMadeInCode() {
        Set<AccessPermission> enforced = enforcedPermissions();
        assertThat(enforced).contains(
                AccessPermission.of("toolbox-talks:edit"),
                AccessPermission.of("progress:read"),
                AccessPermission.of("progress-bills:authorize-payment"),
                AccessPermission.of("vision:settings-manage"));
    }

    private static Set<AccessPermission> enforcedPermissions() {
        // A module switched off by a property still has its guards, so read every component
        // whatever its @Conditional says; the default scan would skip the vision module's.
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false) {
            @Override
            protected boolean isCandidateComponent(MetadataReader reader) {
                AnnotationMetadata metadata = reader.getAnnotationMetadata();
                return metadata.isConcrete() && (metadata.hasAnnotation(Component.class.getName())
                        || metadata.hasMetaAnnotation(Component.class.getName()));
            }
        };
        Set<AccessPermission> enforced = new LinkedHashSet<>();
        int classes = 0;
        for (BeanDefinition definition : scanner.findCandidateComponents(APPLICATION_ROOT)) {
            Class<?> type = load(definition);
            classes++;
            enforced.addAll(EnforcedPermissions.declaredOn(type));
            for (String expression : EnforcedPermissions.expressionsOn(type)) {
                enforced.addAll(AccessGuardExpressions.parse(expression).permissions());
            }
        }
        assertThat(classes).as("the scan found the application's components").isGreaterThan(100);
        return enforced;
    }

    private static List<EchnoModule> realModules() {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AssignableTypeFilter(EchnoModule.class));
        List<EchnoModule> modules = new ArrayList<>();
        for (BeanDefinition definition : scanner.findCandidateComponents(APPLICATION_ROOT + ".modules")) {
            modules.add(instantiate(load(definition)));
        }
        assertThat(modules).as("the scan found the modules").hasSizeGreaterThan(5);
        return modules;
    }

    private static EchnoModule instantiate(Class<?> type) {
        try {
            return (EchnoModule) BeanUtils.instantiateClass(type.getConstructor());
        } catch (NoSuchMethodException e) {
            try {
                return (EchnoModule) BeanUtils.instantiateClass(
                        type.getConstructor(Environment.class), new MockEnvironment());
            } catch (NoSuchMethodException f) {
                throw new AssertionError(type.getName() + " has neither a default nor an Environment constructor", f);
            }
        }
    }

    private static Class<?> load(BeanDefinition definition) {
        try {
            return Class.forName(definition.getBeanClassName());
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException(e);
        }
    }
}
