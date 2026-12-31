package org.tornotron.echno_backend.modules.inspections;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Seed data is global: every organization on every database reads the starter checklists,
 * catalogues and other rows the changelog ships, so none of it may name a customer or carry a
 * customer's internal document reference. The same holds for the published API description.
 * A ratchet over the shipped files: add a name here when a new customer signs on.
 */
class StarterSeedNeutralityTest {

    private static final Pattern CUSTOMER_TRACE = Pattern.compile(
            "asset\\s*homes|schreiner|\\bAH/F/\\d", Pattern.CASE_INSENSITIVE);

    @Test
    void noShippedSeedOrChangelog_namesACustomer() throws IOException {
        // Read from the source tree: on the test classpath a db/ folder under src/test/resources
        // would shadow the shipped one for getResource, and the scan would then miss it.
        List<String> hits = new ArrayList<>();
        for (String root : List.of("src/main/resources/db/seed", "src/main/resources/db/changelog")) {
            Path dir = Path.of(root);
            assertThat(dir).as("shipped %s", root).isDirectory();
            try (Stream<Path> files = Files.walk(dir)) {
                files.filter(Files::isRegularFile).forEach(file -> scan(file, hits));
            }
        }
        assertThat(hits).as("customer traces in shipped seed data").isEmpty();
    }

    @Test
    void thePublishedApiDescription_namesNoCustomer() {
        List<String> hits = new ArrayList<>();
        scan(Path.of("docs/openapi.json"), hits);
        assertThat(hits).as("customer traces in docs/openapi.json").isEmpty();
    }

    private static void scan(Path file, List<String> hits) {
        try {
            List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
            for (int i = 0; i < lines.size(); i++) {
                if (CUSTOMER_TRACE.matcher(lines.get(i)).find()) {
                    hits.add(file.getFileName() + ":" + (i + 1));
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException("cannot read " + file, e);
        }
    }
}
