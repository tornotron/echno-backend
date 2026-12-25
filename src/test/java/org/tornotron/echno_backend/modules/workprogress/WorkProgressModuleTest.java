package org.tornotron.echno_backend.modules.workprogress;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.tornotron.echno_backend.common.module.ModuleManifest;
import org.tornotron.echno_backend.common.module.ModuleRegistry;

/** The module's contract with the registry: the manifest and the permission vocabulary. */
class WorkProgressModuleTest {

    private static final long ORG = 7L;

    private final WorkProgressModule module = new WorkProgressModule();

    @Test
    void manifestIsThePaywalledWorkProgressModule() {
        ModuleManifest manifest = module.manifest();

        assertThat(manifest.id()).isEqualTo("work-progress");
        assertThat(manifest.name()).isEqualTo("Work Progress");
        assertThat(manifest.entitlementFeatureKey()).isEqualTo("MODULE_WORK_PROGRESS");
        assertThat(manifest.isPaywalled()).isTrue();
        assertThat(manifest.dependsOn()).isEmpty();
        assertThat(manifest.navDescriptors()).isEmpty();
    }

    @Test
    void permissionsUseTheColonVocabulary() {
        assertThat(module.manifest().permissions())
                .containsExactly("progress:read", "progress:create", "progress-bills:read", "progress-bills:prepare",
                        "progress-bills:edit", "progress-bills:verify", "progress-bills:certify",
                        "progress-bills:approve", "progress-bills:authorize-payment")
                .allMatch(ModuleManifest.PERMISSION_KEY.asMatchPredicate());
    }

    @Test
    void registersAndFollowsEntitlementAndTheKillSwitch() {
        ModuleRegistry entitled = new ModuleRegistry(List.of(module), (org, key) -> true, new MockEnvironment());
        ModuleRegistry dark = new ModuleRegistry(List.of(module), (org, key) -> false, new MockEnvironment());
        ModuleRegistry killed = new ModuleRegistry(List.of(module), (org, key) -> true,
                new MockEnvironment().withProperty("echno.modules.work-progress.enabled", "false"));

        assertThat(entitled.isEnabledForOrg("work-progress", ORG)).isTrue();
        assertThat(dark.isEnabledForOrg("work-progress", ORG)).isFalse();
        assertThat(killed.isEnabledForOrg("work-progress", ORG)).isFalse();
    }
}
