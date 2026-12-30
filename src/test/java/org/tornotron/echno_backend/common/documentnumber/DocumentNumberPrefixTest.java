package org.tornotron.echno_backend.common.documentnumber;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class DocumentNumberPrefixTest {

    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource({
            "Schreiner Interiors, SCH",
            "Schreiner Interiors Pvt. Ltd., SCH",
            "Tornotron Technologies Private Limited, TOR",
            "The Riverside Builders, RIV",
            "écho Builders, ECH",
            "3M India, 3MX",
            "Ab, ABX",
            // ASS is skipped as a default: initials filled from the next word instead.
            "Asset Homes, AHO",
            "'  ***  ', ORG"
    })
    void theDefaultComesFromTheName(String name, String expected) {
        assertThat(DocumentNumberPrefix.deriveFrom(name)).isEqualTo(expected);
    }

    @Test
    void theDefaultIsThreeUppercaseCharacters() {
        for (String name : List.of("Schreiner Interiors", "Asset Homes", "x", "Fereydon", "Larsen & Toubro")) {
            assertThat(DocumentNumberPrefix.deriveFrom(name)).hasSize(3).matches("[A-Z0-9]{3}");
        }
    }

    @Test
    void aNamelessOrganizationStillGetsAValidDefault() {
        assertThat(DocumentNumberPrefix.deriveFrom(null)).isEqualTo("ORG");
    }

    @Test
    void theDefaultAvoidsAPrefixAnotherOrganizationAlreadyUses() {
        assertThat(DocumentNumberPrefix.deriveFrom("Schreiner Interiors", Set.of("SCH")::contains))
                .isEqualTo("SIN");
        assertThat(DocumentNumberPrefix.deriveFrom("Schreiner Interiors", Set.of("SCH", "SIN")::contains))
                .isNotIn("SCH", "SIN")
                .matches("S[A-Z0-9]{2}");
    }

    @Test
    void whenEveryCandidateIsTaken_theDefaultRepeatsAcrossOrganizations() {
        assertThat(DocumentNumberPrefix.deriveFrom("Schreiner Interiors", candidate -> true)).isEqualTo("SCH");
    }

    @Test
    void everyCandidateIsAValidPrefix() {
        for (String name : List.of("Schreiner Interiors", "Asset Homes", "Ab", "3M India", "The Co")) {
            assertThat(DocumentNumberPrefix.candidates(name)).isNotEmpty().allMatch(DocumentNumberPrefix::isValid);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"AB", "SCH", "ABCDE", "A1B2", "12"})
    void acceptsTwoToFiveUppercaseLettersOrDigits(String prefix) {
        assertThat(DocumentNumberPrefix.isValid(prefix)).isTrue();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"A", "ABCDEF", "sch", "Sch", "SC-H", "SC/H", "SC H", " SCH", "ÉCH"})
    void refusesAnythingElse(String prefix) {
        assertThat(DocumentNumberPrefix.isValid(prefix)).isFalse();
    }
}
