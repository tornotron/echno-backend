package org.tornotron.echno_backend.common.stats;

import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import jakarta.persistence.criteria.AbstractQuery;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Selection;
import org.springframework.data.jpa.domain.Specification;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Grouped counts over the same {@link Specification} a module's listing uses (#1130).
 *
 * <p>A stats endpoint has to count exactly the rows its listing would return, across every page.
 * Writing the counts as a second hand-written query would give the two a chance to disagree, most
 * dangerously on who may see what, so the stats read takes the listing's own specification
 * (filters, project reach and all) and only swaps the select list for a {@code GROUP BY}. The
 * organization filter applies as it does to the listing, because the read runs in the same
 * session.
 */
public final class SpecificationAggregates {

    private SpecificationAggregates() {}

    /** The grouping and the aggregates of one read. */
    public interface Shape<T> {

        /** The expressions rows are grouped by. They come first in each tuple, in this order. */
        List<Expression<?>> groups(Root<T> root, CriteriaBuilder cb);

        /**
         * The aggregates, selected after the groups, in this order. The query is passed so a
         * measure can be built on a subquery of it.
         */
        List<Expression<?>> measures(Root<T> root, AbstractQuery<?> query, CriteriaBuilder cb);
    }

    /**
     * Runs one grouped read: one tuple per distinct combination of the group expressions, holding
     * the group values and then the measures.
     *
     * @param entityManager The entity manager of the calling transaction.
     * @param entity        The entity counted.
     * @param spec          The listing's specification; null counts every visible row.
     * @param shape         The grouping and the aggregates.
     * @return The tuples, in no particular order.
     */
    public static <T> List<Tuple> groupBy(EntityManager entityManager, Class<T> entity,
                                          Specification<T> spec, Shape<T> shape) {
        CriteriaBuilder cb = entityManager.getCriteriaBuilder();
        CriteriaQuery<Tuple> query = cb.createTupleQuery();
        Root<T> root = query.from(entity);
        List<Expression<?>> groups = shape.groups(root, cb);
        List<Selection<?>> select = new ArrayList<>(groups);
        select.addAll(shape.measures(root, query, cb));
        query.multiselect(select);
        Predicate where = spec == null ? null : spec.toPredicate(root, query, cb);
        if (where != null) {
            query.where(where);
        }
        if (!groups.isEmpty()) {
            query.groupBy(groups);
        }
        return entityManager.createQuery(query).getResultList();
    }

    /**
     * A breakdown with every constant of the enum present, zero where nothing was counted, keyed
     * by the wire value, in declaration order. A client then never has to tell a missing key from
     * a zero.
     */
    public static <E extends Enum<E>> Map<String, Long> breakdown(Class<E> type, Map<E, Long> counts,
                                                                  Function<E, String> wireValue) {
        Map<String, Long> out = new LinkedHashMap<>();
        for (E constant : type.getEnumConstants()) {
            out.put(wireValue.apply(constant), counts.getOrDefault(constant, 0L));
        }
        return out;
    }

    /** An empty tally for the enum, to add counts into. */
    public static <E extends Enum<E>> Map<E, Long> tally(Class<E> type) {
        return new EnumMap<>(type);
    }

    /** Adds {@code count} to {@code key}; a null key (an unset column) is not tallied. */
    public static <E extends Enum<E>> void add(Map<E, Long> tally, E key, long count) {
        if (key != null) {
            tally.merge(key, count, Long::sum);
        }
    }

    /** A number read from an aggregate column as a long; SUM over no rows is null and reads as 0. */
    public static long asLong(Object value) {
        return value == null ? 0L : ((Number) value).longValue();
    }

    /** A number read from an aggregate column as a double; null stays 0. */
    public static double asDouble(Object value) {
        return value == null ? 0d : ((Number) value).doubleValue();
    }

    /**
     * A percentage of {@code part} in {@code whole}, rounded to one decimal place, or null when
     * {@code whole} is zero, so "no data" is not reported as 0%.
     */
    public static Double percent(long part, long whole) {
        return whole == 0 ? null : Math.round(part * 1000.0 / whole) / 10.0;
    }

    /** A mean rounded to one decimal place, or null when nothing was averaged. */
    public static Double mean(double sum, long count) {
        return count == 0 ? null : Math.round(sum * 10.0 / count) / 10.0;
    }
}
