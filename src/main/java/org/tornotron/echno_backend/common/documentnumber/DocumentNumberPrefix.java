package org.tornotron.echno_backend.common.documentnumber;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * The organization prefix that opens every document number: what a valid one looks like, and the
 * default an organization gets from its name until its admin sets another.
 *
 * <p>The default is three uppercase letters. It is taken from the first word of the name
 * ({@code Schreiner Interiors} gives {@code SCH}), after dropping words that say nothing about the
 * organization ({@code The}, {@code Pvt}, {@code Ltd} and the like). When that candidate is already
 * used by another organization, or would read as something nobody wants on an invoice, the next
 * candidate is tried: the initials of the name filled from its following letters, then the first
 * letter followed by any two later ones in order. When every candidate is taken the first one is
 * used anyway: prefixes may repeat across organizations, since each organization's numbers are
 * unique within that organization only.
 */
public final class DocumentNumberPrefix {

    /** 2 to 5 uppercase letters or digits. */
    public static final String REGEX = "^[A-Z0-9]{2,5}$";

    private static final Pattern VALID = Pattern.compile(REGEX);

    /** Length of a derived prefix. */
    static final int DEFAULT_LENGTH = 3;

    /** What an organization whose name holds no letter or digit at all is given. */
    static final String FALLBACK = "ORG";

    /** Words that carry no part of an organization's identity. */
    private static final Set<String> NOISE = Set.of(
            "THE", "AND", "OF", "M", "S", "MS",
            "PVT", "PRIVATE", "LTD", "LIMITED", "LLP", "LLC", "INC", "CO", "COMPANY",
            "CORP", "CORPORATION", "GROUP", "INDIA");

    /** Three-letter candidates that are skipped as a default. */
    private static final Set<String> BLOCKED = Set.of(
            "ASS", "SEX", "FUK", "FUC", "CUM", "KKK", "XXX", "WTF", "DIE", "GAY", "NAZ", "PIG", "POO");

    private static final int MAX_CANDIDATES = 200;

    private DocumentNumberPrefix() {
    }

    /** Whether {@code prefix} may be stored: 2 to 5 uppercase letters or digits. */
    public static boolean isValid(String prefix) {
        return prefix != null && VALID.matcher(prefix).matches();
    }

    /** The default prefix for an organization of this name, with no regard to other organizations. */
    public static String deriveFrom(String organizationName) {
        return deriveFrom(organizationName, candidate -> false);
    }

    /**
     * The default prefix for an organization of this name: the first candidate {@code taken} does
     * not claim, or the first candidate when it claims them all.
     */
    public static String deriveFrom(String organizationName, Predicate<String> taken) {
        List<String> candidates = candidates(organizationName);
        return candidates.stream()
                .filter(candidate -> !taken.test(candidate))
                .findFirst()
                .orElse(candidates.get(0));
    }

    /** Every default this name can give, best first. Never empty, every entry valid. */
    static List<String> candidates(String organizationName) {
        List<String> words = words(organizationName);
        if (words.isEmpty()) {
            return List.of(FALLBACK);
        }
        String letters = String.join("", words);
        Set<String> ordered = new LinkedHashSet<>();

        ordered.add(fill(letters));

        StringBuilder initials = new StringBuilder();
        for (String word : words) {
            if (initials.length() == DEFAULT_LENGTH) {
                break;
            }
            initials.append(word.charAt(0));
        }
        String last = words.get(Math.min(words.size(), DEFAULT_LENGTH) - 1);
        ordered.add(fill(initials + last.substring(1) + letters));

        for (int second = 1; second < letters.length() && ordered.size() < MAX_CANDIDATES; second++) {
            for (int third = second + 1; third < letters.length() && ordered.size() < MAX_CANDIDATES; third++) {
                ordered.add("" + letters.charAt(0) + letters.charAt(second) + letters.charAt(third));
            }
        }

        List<String> usable = new ArrayList<>(ordered.stream().filter(c -> !BLOCKED.contains(c)).toList());
        if (usable.isEmpty()) {
            usable.add(FALLBACK);
        }
        return usable;
    }

    /** The first three characters of {@code letters}, padded with {@code X} when it is shorter. */
    private static String fill(String letters) {
        String head = letters.length() >= DEFAULT_LENGTH ? letters.substring(0, DEFAULT_LENGTH) : letters;
        return head + "X".repeat(DEFAULT_LENGTH - head.length());
    }

    /** The name's words, uppercased, reduced to ASCII letters and digits, noise words dropped. */
    private static List<String> words(String organizationName) {
        if (organizationName == null) {
            return List.of();
        }
        String ascii = Normalizer.normalize(organizationName, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .toUpperCase(Locale.ROOT);
        List<String> all = Arrays.stream(ascii.split("[^A-Z0-9]+"))
                .filter(word -> !word.isEmpty())
                .toList();
        List<String> meaningful = all.stream().filter(word -> !NOISE.contains(word)).toList();
        return meaningful.isEmpty() ? all : meaningful;
    }
}
