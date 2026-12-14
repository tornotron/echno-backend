package org.tornotron.echno_backend.modules.assistant.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class SourceRefTest {

    @Test
    void validEntityAndDocumentPassagesAreAccepted() {
        SourceRef entity = SourceRef.entity("project-attendance", "42/2026-08-10");
        assertThat(entity.type()).isEqualTo("project-attendance");
        assertThat(entity.page()).isNull();

        SourceRef doc = SourceRef.document(42L, 3, 10, 20);
        assertThat(doc.charStart()).isEqualTo(10);
        assertThat(doc.charEnd()).isEqualTo(20);

        SourceRef zeroLength = SourceRef.document(42L, 1, 0, 0);
        assertThat(zeroLength.charStart()).isZero();
        assertThat(zeroLength.charEnd()).isZero();
    }

    @Test
    void negativeOffsetsAndInvertedRangesAreRejected() {
        assertThatThrownBy(() -> SourceRef.document(42L, 3, -1, 10))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SourceRef.document(42L, 3, 0, -1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SourceRef.document(42L, 3, 20, 10))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
