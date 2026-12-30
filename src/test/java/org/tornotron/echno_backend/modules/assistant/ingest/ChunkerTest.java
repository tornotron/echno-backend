package org.tornotron.echno_backend.modules.assistant.ingest;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import org.tornotron.echno_backend.modules.assistant.AssistantProperties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ChunkerTest {

    private final Chunker chunker = new Chunker(new AssistantProperties());

    @Test
    @DisplayName("Single short paragraph produces exactly one chunk with valid hash")
    void shortSinglePageProducesOneChunk() {
        String text = "Foundation concrete specifications: Grade M25 with slump 100mm.";
        ExtractedDocument doc = new ExtractedDocument(List.of(new ExtractedPage(1, text)));

        List<DocChunk> chunks = chunker.chunk(doc);

        assertThat(chunks).hasSize(1);
        DocChunk c0 = chunks.get(0);
        assertThat(c0.chunkIndex()).isEqualTo(0);
        assertThat(c0.pageNo()).isEqualTo(1);
        assertThat(c0.charStart()).isEqualTo(0);
        assertThat(c0.charEnd()).isEqualTo(text.length());
        assertThat(c0.content()).isEqualTo(text);
        assertThat(c0.contentHash()).hasSize(64); // SHA-256 in hex
    }

    @Test
    @DisplayName("Long text produces multiple chunks with overlap")
    void longTextProducesMultipleChunksWithOverlap() {
        // Construct paragraphs totaling > 2000 chars
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i <= 10; i++) {
            sb.append("Section ").append(i).append(": ")
                    .append("The structural integrity of beam ").append(i)
                    .append(" is verified under standard load testing conditions as per ISO 9001 quality guidelines.\n\n");
        }
        String fullText = sb.toString();
        ExtractedDocument doc = new ExtractedDocument(List.of(new ExtractedPage(1, fullText)));

        List<DocChunk> chunks = chunker.chunk(doc);

        assertThat(chunks.size()).isGreaterThan(1);
        for (int i = 0; i < chunks.size(); i++) {
            assertThat(chunks.get(i).chunkIndex()).isEqualTo(i);
            assertThat(chunks.get(i).pageNo()).isEqualTo(1);
            assertThat(chunks.get(i).content()).isNotBlank();
            assertThat(chunks.get(i).contentHash()).isNotBlank();
        }

        // Check overlap between consecutive chunks
        DocChunk first = chunks.get(0);
        DocChunk second = chunks.get(1);
        // Overlap means second chunk start < first chunk end
        assertThat(second.charStart()).isLessThan(first.charEnd());
    }

    @Test
    @DisplayName("Multiple pages track page numbers accurately")
    void multiplePagesTrackPageNumbers() {
        ExtractedDocument doc = new ExtractedDocument(List.of(
                new ExtractedPage(1, "Page 1: Project overview and stakeholder roster."),
                new ExtractedPage(2, "Page 2: Bill of quantities and delivery schedule.")
        ));

        List<DocChunk> chunks = chunker.chunk(doc);

        assertThat(chunks).hasSize(2);
        assertThat(chunks.get(0).pageNo()).isEqualTo(1);
        assertThat(chunks.get(0).content()).contains("Page 1");
        assertThat(chunks.get(1).pageNo()).isEqualTo(2);
        assertThat(chunks.get(1).content()).contains("Page 2");
    }

    @Test
    @DisplayName("Empty or whitespace pages are ignored")
    void ignoresEmptyPages() {
        ExtractedDocument doc = new ExtractedDocument(List.of(
                new ExtractedPage(1, "   \n\t  "),
                new ExtractedPage(2, "Valid content on page two.")
        ));

        List<DocChunk> chunks = chunker.chunk(doc);

        assertThat(chunks).hasSize(1);
        assertThat(chunks.get(0).pageNo()).isEqualTo(2);
        assertThat(chunks.get(0).content()).isEqualTo("Valid content on page two.");
    }

    @Test
    @DisplayName("Rejects non-positive targetSize and negative overlap while allowing zero overlap")
    void validatesTargetSizeAndOverlap() {
        ExtractedDocument doc = new ExtractedDocument(List.of(new ExtractedPage(1, "abcdefghij")));

        assertThatThrownBy(() -> chunker.chunk(doc, 0, 0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("targetSize");
        assertThatThrownBy(() -> chunker.chunk(doc, -5, 0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("targetSize");
        assertThatThrownBy(() -> chunker.chunk(doc, 4, -2))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("overlap");

        List<DocChunk> zeroOverlap = chunker.chunk(doc, 4, 0);
        assertThat(zeroOverlap).extracting(DocChunk::content).containsExactly("abcd", "efgh", "ij");
    }

    @Test
    @DisplayName("Handles natural break at window end and ignores breaks before minAcceptableBreak")
    void searchesOnlyWithinAcceptableBoundaryWindow() {
        // Put "\n\n" right at maxEnd (index 10) for targetSize=10: windowEnd must include maxEnd+2.
        String atEnd = "0123456789\n\nrest";
        List<DocChunk> chunksAtEnd = chunker.chunk(new ExtractedDocument(List.of(new ExtractedPage(1, atEnd))), 10, 0);
        assertThat(chunksAtEnd.get(0).charEnd()).isEqualTo(12);
        assertThat(chunksAtEnd.get(0).content()).isEqualTo("0123456789");

        // Space only before minAcceptableBreak (index 2 < 5): must hard-cut at maxEnd=10.
        String earlySpace = "ab cdefghijklmnop";
        List<DocChunk> chunksEarly = chunker.chunk(new ExtractedDocument(List.of(new ExtractedPage(1, earlySpace))), 10, 0);
        assertThat(chunksEarly.get(0).charEnd()).isEqualTo(10);

        // Large delimiter-free page stays bounded to chunk windows (no quadratic scan).
        String noDelims = "a".repeat(200_000);
        List<DocChunk> bigChunks = chunker.chunk(new ExtractedDocument(List.of(new ExtractedPage(1, noDelims))), 800, 100);
        assertThat(bigChunks).hasSizeGreaterThan(200);
    }

    @Test
    @DisplayName("Keeps chunk start and end boundaries outside UTF-16 surrogate pairs")
    void keepsBoundariesOutsideSurrogatePairs() {
        String emoji = "\uD83D\uDE00"; // U+1F600 (2 UTF-16 code units)

        // targetEnd=800 would fall inside the pair at 799..800.
        String endBoundary = "a".repeat(799) + emoji;
        List<DocChunk> endChunks = chunker.chunk(new ExtractedDocument(List.of(new ExtractedPage(1, endBoundary))), 800, 100);
        assertThat(endChunks).allSatisfy(c -> assertNoOrphanSurrogate(c.content()));
        assertThat(endChunks.get(endChunks.size() - 1).content()).endsWith(emoji);

        // nextStart=700 would fall inside the pair at 699..700.
        String overlapBoundary = "a".repeat(699) + emoji + "b".repeat(200);
        List<DocChunk> overlapChunks = chunker.chunk(new ExtractedDocument(List.of(new ExtractedPage(1, overlapBoundary))), 800, 100);
        assertThat(overlapChunks).hasSizeGreaterThan(1);
        assertThat(overlapChunks).allSatisfy(c -> assertNoOrphanSurrogate(c.content()));
        assertThat(overlapChunks.get(1).content()).startsWith(emoji);

        // Small targetSize=1 with zero overlap still keeps the pair intact and makes forward progress.
        List<DocChunk> tiny = chunker.chunk(new ExtractedDocument(List.of(new ExtractedPage(1, emoji + "abc"))), 1, 0);
        assertThat(tiny).extracting(DocChunk::content).containsExactly(emoji, "a", "b", "c");
    }

    private static void assertNoOrphanSurrogate(String text) {
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (Character.isHighSurrogate(ch)) {
                assertThat(i + 1).isLessThan(text.length());
                assertThat(Character.isLowSurrogate(text.charAt(i + 1))).isTrue();
                i++;
            } else {
                assertThat(Character.isLowSurrogate(ch)).isFalse();
            }
        }
    }
}
