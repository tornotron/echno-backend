package org.tornotron.echno_backend.common.pagination;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.data.domain.Page;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * The one shape a paged list endpoint answers with.
 *
 * <p>Five fields carry the page: the rows, the zero-based page index, the page size that was
 * applied, the number of rows across every page, and the number of pages. A client that knows
 * these five can page through any list in the API the same way.
 *
 * <p>Until this type existed the paged endpoints returned Spring Data's {@code Page} as-is, and
 * Jackson wrote out whatever its getters happened to expose: {@code number} for the page index,
 * {@code first} and {@code last}, {@code numberOfElements}, {@code empty}, and the
 * {@code pageable} and {@code sort} objects. None of that was a contract anyone chose, and Spring
 * Data itself warns against serialising {@code PageImpl} this way.
 *
 * <p>The released Android and iOS apps and the {@code echno-core} client read {@code number},
 * {@code first} and {@code last}, so those three are still written, derived from the five fields
 * exactly as Spring derived them. They are marked deprecated in the API document and will be
 * removed once no shipped client reads them. The remaining Spring fields are dropped: no client
 * reads {@code numberOfElements}, {@code empty}, {@code pageable} or {@code sort}.
 *
 * <p>Each list keeps the schema name it already had in the published document
 * ({@code PageEmployeeDto} and so on), so a client generated from the document keeps its type
 * names; {@link PageSchemaNameCustomizer} sees to that.
 *
 * @param content       The rows on this page.
 * @param page          The zero-based index of this page.
 * @param size          The page size that was applied.
 * @param totalElements The number of rows across every page.
 * @param totalPages    The number of pages at this page size.
 * @param <T>           The row type.
 */
@Schema(description = "One page of a list.")
@JsonIgnoreProperties(ignoreUnknown = true)
public record PageResponse<T>(
        @Schema(description = "The rows on this page.")
        List<T> content,
        @Schema(description = "Zero-based index of this page.")
        int page,
        @Schema(description = "Page size that was applied.")
        int size,
        @Schema(description = "Rows across every page.")
        long totalElements,
        @Schema(description = "Pages at this page size.")
        int totalPages
) {

    public PageResponse {
        content = content == null ? List.of() : content;
    }

    /**
     * The envelope for a Spring Data page, field for field.
     *
     * <p>A {@code null} page passes through as {@code null}, which Spring writes as an empty
     * body, exactly what returning the {@code null} page itself produced. No service returns one;
     * a stubbed service in a test does.
     *
     * @param page A page as a repository or service returned it.
     * @param <T>  The row type.
     * @return The same page in the shared shape, or {@code null} for a {@code null} page.
     */
    public static <T> PageResponse<T> of(Page<T> page) {
        if (page == null) {
            return null;
        }
        return new PageResponse<>(page.getContent(), page.getNumber(), page.getSize(),
                page.getTotalElements(), page.getTotalPages());
    }

    /**
     * The envelope for a Spring Data page whose rows still need mapping.
     *
     * @param page   A page of entities or intermediate rows.
     * @param mapper Turns one row into what the endpoint returns.
     * @param <S>    The row type of the page.
     * @param <T>    The row type of the response.
     * @return The mapped page in the shared shape, or {@code null} for a {@code null} page.
     */
    public static <S, T> PageResponse<T> of(Page<S> page, Function<? super S, ? extends T> mapper) {
        return page == null ? null : of(page.map(mapper));
    }

    /**
     * One page cut from a list the service has already read in full.
     *
     * <p>For a listing scoped to one parent and small by nature, such as a contract's BOQ or a
     * bill's timeline, where the service returns every row and a database page would buy nothing.
     * A page past the end comes back empty with the true totals.
     *
     * @param rows  Every row of the list, in the order it is served.
     * @param query The page index and size the caller asked for.
     * @param <T>   The row type.
     * @return The requested page.
     */
    public static <T> PageResponse<T> ofList(List<T> rows, PageQuery query) {
        List<T> all = rows == null ? List.of() : rows;
        int size = query.getPageSize();
        int page = query.getPageNo();
        int from = (int) Math.min((long) page * size, all.size());
        int to = (int) Math.min((long) from + size, all.size());
        int totalPages = (int) ((all.size() + (long) size - 1) / size);
        return new PageResponse<>(new ArrayList<>(all.subList(from, to)), page, size, all.size(),
                totalPages);
    }

    /**
     * The page index under the name Spring Data gave it.
     *
     * @return The same value as {@link #page()}.
     * @deprecated Read {@code page}. Still written because released mobile apps read it.
     */
    @Deprecated
    @JsonProperty("number")
    @Schema(description = "Deprecated: the same value as page. Read page instead.", deprecated = true)
    public int number() {
        return page;
    }

    /**
     * Whether this is the first page, as Spring Data computed it.
     *
     * @return {@code true} when {@link #page()} is zero.
     * @deprecated Compare {@code page} with zero. Still written because released mobile apps read it.
     */
    @Deprecated
    @JsonProperty("first")
    @Schema(description = "Deprecated: true when page is 0. Compare page with 0 instead.",
            deprecated = true)
    public boolean first() {
        return page == 0;
    }

    /**
     * Whether this is the last page, as Spring Data computed it.
     *
     * @return {@code true} when no page follows this one.
     * @deprecated Compare {@code page + 1} with {@code totalPages}. Still written because released
     *             mobile apps read it.
     */
    @Deprecated
    @JsonProperty("last")
    @Schema(description = "Deprecated: true when no page follows this one. Compare page + 1 with "
            + "totalPages instead.", deprecated = true)
    public boolean last() {
        return page + 1 >= totalPages;
    }
}
