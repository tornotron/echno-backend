package org.tornotron.echno_backend.common.pagination;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The shared page envelope against the Spring Data JSON it replaces.
 *
 * <p>The released Android and iOS apps and {@code echno-core} parse the paged endpoints by the
 * field names Jackson used to write for a {@code PageImpl}. Every field one of them reads must come
 * out of the envelope with the value it had before, on every kind of page: the first, a middle one,
 * the last, an empty listing, and a page asked for past the end.
 */
class PageResponseTest {

    private final ObjectMapper mapper = new ObjectMapper();

    /** The fields a shipped client reads, which must keep their values. */
    private static final List<String> READ_BY_CLIENTS =
            List.of("content", "number", "size", "totalElements", "totalPages", "first", "last");

    static Stream<Page<String>> pages() {
        return Stream.of(
                new PageImpl<>(rows(10), PageRequest.of(0, 10), 37),
                new PageImpl<>(rows(10), PageRequest.of(2, 10, Sort.by("name")), 37),
                new PageImpl<>(rows(7), PageRequest.of(3, 10), 37),
                new PageImpl<>(List.of(), PageRequest.of(0, 20), 0),
                new PageImpl<>(List.of(), PageRequest.of(9, 10), 37),
                new PageImpl<>(rows(1), PageRequest.of(0, 1), 1));
    }

    @ParameterizedTest
    @MethodSource("pages")
    void everyFieldAClientReadsKeepsItsValue(Page<String> page) {
        JsonNode before = mapper.valueToTree(page);
        JsonNode after = mapper.valueToTree(PageResponse.of(page));

        for (String field : READ_BY_CLIENTS) {
            assertThat(after.get(field)).as(field).isEqualTo(before.get(field));
        }
        assertThat(after.get("page")).as("page carries what number carried").isEqualTo(before.get("number"));
    }

    @Test
    void writesTheFiveFieldsAndTheThreeAliasesAndNothingElse() {
        JsonNode json = mapper.valueToTree(PageResponse.of(new PageImpl<>(rows(3), PageRequest.of(0, 3), 9)));

        Set<String> names = new TreeSet<>();
        json.fieldNames().forEachRemaining(names::add);
        assertThat(names).containsExactlyInAnyOrder(
                "content", "page", "size", "totalElements", "totalPages", "number", "first", "last");
    }

    @Test
    void anUnpagedPageSerialisesWhereThePageImplCouldNot() {
        // The one-argument PageImpl constructor leaves an Unpaged pageable behind, which Jackson
        // cannot write. The envelope never touches the pageable, so this listing now answers.
        Page<String> unpaged = new PageImpl<>(rows(4));

        JsonNode json = mapper.valueToTree(PageResponse.of(unpaged));

        assertThat(json.get("page").asInt()).isZero();
        assertThat(json.get("size").asInt()).isEqualTo(4);
        assertThat(json.get("totalElements").asLong()).isEqualTo(4);
        assertThat(json.get("totalPages").asInt()).isEqualTo(1);
        assertThat(json.get("first").asBoolean()).isTrue();
        assertThat(json.get("last").asBoolean()).isTrue();
    }

    @Test
    void mapsTheRowsWhenAskedTo() {
        PageResponse<Integer> lengths = PageResponse.of(
                new PageImpl<>(List.of("a", "bbb"), PageRequest.of(1, 2), 4), String::length);

        assertThat(lengths.content()).containsExactly(1, 3);
        assertThat(lengths.page()).isEqualTo(1);
        assertThat(lengths.totalPages()).isEqualTo(2);
        assertThat(lengths.last()).isTrue();
    }

    @Test
    void cutsAPageFromAListHeldInMemory() {
        PageResponse<String> second = PageResponse.ofList(rows(5), query(1, 2));

        assertThat(second.content()).containsExactly("row-2", "row-3");
        assertThat(second.page()).isEqualTo(1);
        assertThat(second.size()).isEqualTo(2);
        assertThat(second.totalElements()).isEqualTo(5);
        assertThat(second.totalPages()).isEqualTo(3);
        assertThat(second.last()).isFalse();
    }

    @Test
    void servesTheWholeListWhenItFitsOnePage() {
        PageResponse<String> all = PageResponse.ofList(rows(3), new PageQueryLookup());

        assertThat(all.content()).hasSize(3);
        assertThat(all.size()).isEqualTo(PageQueryLookup.PAGE_SIZE);
        assertThat(all.totalPages()).isEqualTo(1);
        assertThat(all.last()).isTrue();
    }

    @Test
    void aPagePastTheEndOrANullListIsEmptyWithTheTrueTotals() {
        PageResponse<String> past = PageResponse.ofList(rows(3), query(5, 2));
        PageResponse<String> none = PageResponse.ofList(null, query(0, 2));

        assertThat(past.content()).isEmpty();
        assertThat(past.totalElements()).isEqualTo(3);
        assertThat(past.totalPages()).isEqualTo(2);
        assertThat(none.content()).isEmpty();
        assertThat(none.totalElements()).isZero();
        assertThat(none.totalPages()).isZero();
    }

    private static PageQuery query(int page, int size) {
        PageQuery query = new PageQuery();
        query.setPageNo(page);
        query.setPageSize(size);
        return query;
    }

    @Test
    void readsBackFromItsOwnJson() throws Exception {
        PageResponse<?> read = mapper.readValue(
                mapper.writeValueAsString(PageResponse.of(new PageImpl<>(rows(2), PageRequest.of(1, 2), 5))),
                PageResponse.class);

        assertThat(read.page()).isEqualTo(1);
        assertThat(read.totalElements()).isEqualTo(5);
        assertThat(read.content()).hasSize(2);
    }

    private static List<String> rows(int count) {
        List<String> rows = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            rows.add("row-" + i);
        }
        return rows;
    }
}
