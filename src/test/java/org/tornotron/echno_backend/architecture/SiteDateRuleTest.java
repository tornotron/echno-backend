package org.tornotron.echno_backend.architecture;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

import java.time.LocalDate;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/**
 * Ratchet against reading today's date in the JVM's zone.
 *
 * <p>The JVM runs in UTC, so {@code LocalDate.now()} with no zone is yesterday's date at the sites
 * between 00:00 and 05:30 IST. That refused journal entries dated today as future-dated and
 * counted leave notice from the wrong day (#1109). A site date is read from the
 * {@code @SiteClock} bean ({@code common.time.SiteClockConfiguration}) or a module's own site
 * clock, both in the sites' zone.
 *
 * <p>Runs under {@code @AnalyzeClasses} so the imported class graph comes from ArchUnit's shared
 * cache; see {@link UnboundedRepositoryReadTest}.
 */
@AnalyzeClasses(
        packages = "org.tornotron.echno_backend",
        importOptions = ImportOption.DoNotIncludeTests.class)
class SiteDateRuleTest {

    @ArchTest
    static final ArchRule noClassReadsTodayInTheJvmZone = noClasses()
            .should().callMethod(LocalDate.class, "now")
            .because("the JVM runs in UTC, so a zone-less LocalDate.now() is yesterday at the sites "
                    + "until 05:30 IST; read today from the @SiteClock clock (#1109)");
}
