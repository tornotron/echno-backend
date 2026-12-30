package org.tornotron.echno_backend.search;

import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import org.tornotron.echno_backend.modules.access.api.AccessPermission;
import org.tornotron.echno_backend.modules.access.api.CallerAccess;
import org.tornotron.echno_backend.modules.access.api.ProjectReach;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Quick search across the records the navigation palette can jump to.
 *
 * <p>Answers the question a search box actually asks, which is "what matches this", not "give me
 * the first page of everything". The palette used to be fed by whole-collection reads that the
 * browser then filtered, so it could only find what had already been downloaded and it downloaded
 * the collections whether or not anyone opened it. Matching in the database instead makes the
 * result independent of what the client happens to be holding, and makes the response a few tens
 * of rows regardless of how much history the tenant has.
 */
@Service
public class SearchService {

    /**
     * Shortest term worth running. A single character matches most of a tenant's records, which
     * costs a full scan to produce a result nobody can use.
     */
    public static final int MIN_TERM_LENGTH = 2;

    /** Default rows per kind when the caller does not ask for a specific limit. */
    public static final int DEFAULT_LIMIT = 10;

    /**
     * Most rows per kind a caller may ask for. A palette shows a couple of screens at most, and the
     * ceiling is what stops this endpoint being turned back into the bulk read it replaced.
     */
    public static final int MAX_LIMIT = 25;

    private final SearchRepository searchRepository;
    private final CallerAccess access;

    /**
     * Constructs the service with its read model.
     *
     * @param searchRepository The cross-entity search queries.
     * @param access           Which projects the caller reads projects, tasks and issues on.
     */
    public SearchService(SearchRepository searchRepository, CallerAccess access) {
        this.searchRepository = searchRepository;
        this.access = access;
    }

    /**
     * Finds projects, tasks and issues whose name matches the term.
     *
     * <p>Each kind is narrowed to the projects the caller reads it on: projects by
     * {@code projects:read}, tasks by {@code tasks:read} and issues by {@code issues:read}, each
     * across the organization or on the projects the grant reaches. A client or owner therefore
     * finds the projects and tasks they are on and no issues, which is what the lists of each kind
     * already show them; a kind the caller reads nowhere is not queried.
     *
     * <p>Hits come back grouped by kind, projects first, and ranked shortest name first within each
     * kind. A term shorter than {@link #MIN_TERM_LENGTH} returns nothing without touching the
     * database, so an empty search box costs no query.
     *
     * @param term  The raw search term as the user typed it.
     * @param limit Rows per kind, clamped to {@link #MAX_LIMIT}.
     * @return Matching hits, at most {@code limit} of each kind.
     */
    @Transactional(readOnly = true)
    public List<SearchHit> search(String term, Integer limit) {
        String pattern = searchPattern(term);
        if (pattern == null) {
            return List.of();
        }

        Pageable rows = PageRequest.ofSize(
                Math.clamp(limit == null ? DEFAULT_LIMIT : limit, 1, MAX_LIMIT));

        List<SearchHit> hits = new ArrayList<>();
        hits.addAll(find(access.projectsReached("projects", AccessPermission.READ),
                () -> searchRepository.findProjects(pattern, rows),
                ids -> searchRepository.findProjectsIn(pattern, ids, rows)));
        hits.addAll(find(access.projectsReached("tasks", AccessPermission.READ),
                () -> searchRepository.findTasks(pattern, rows),
                ids -> searchRepository.findTasksIn(pattern, ids, rows)));
        hits.addAll(find(access.projectsReached("issues", AccessPermission.READ),
                () -> searchRepository.findIssues(pattern, rows),
                ids -> searchRepository.findIssuesIn(pattern, ids, rows)));
        return hits;
    }

    /** One kind's hits: all of them across the organization, those on the reached projects, or none. */
    private static List<SearchHit> find(ProjectReach reach, Supplier<List<SearchHit>> everywhere,
                                        Function<Set<Long>, List<SearchHit>> onProjects) {
        if (reach.everything()) {
            return everywhere.get();
        }
        if (reach.isEmpty()) {
            return List.of();
        }
        return onProjects.apply(reach.projectIds());
    }

    /**
     * Builds the lower-cased {@code %...%} LIKE pattern for a term, or null when the term is too
     * short to run.
     *
     * <p>Wildcards the user typed are escaped, so searching for a per-cent sign finds records
     * containing one rather than every record in the tenant.
     *
     * @param term The raw search term.
     * @return The LIKE pattern, or null when there is nothing worth searching for.
     */
    private static String searchPattern(String term) {
        if (term == null) {
            return null;
        }
        String trimmed = term.trim();
        if (trimmed.length() < MIN_TERM_LENGTH) {
            return null;
        }
        String escaped = trimmed.toLowerCase(Locale.ROOT)
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
        return "%" + escaped + "%";
    }
}
