package org.tornotron.echno_backend.modules.access.matrix.service;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.tornotron.echno_backend.modules.access.api.AccessSubject;

/**
 * The access facts the engine reads, in three layers.
 *
 * <ul>
 *   <li>Within one request, facts are memoized, so a per-record check in a list of any length runs
 *       its queries once. Outside a request there is nothing to hang a memo on, so background work
 *       that checks many records should take one {@code filter} and apply it.
 *   <li>Whether the person is an active member is asked fresh on every request, and never cached.
 *       That is what makes removal immediate.
 *   <li>What they hold comes from the {@value #CACHE} cache, loaded on a miss. It lives five minutes
 *       on whichever provider {@code echno.cache.provider} selects.
 * </ul>
 *
 * <p>A writer evicts through {@link #evictAfterCommit} or {@link #evictAllAfterCommit}, which run
 * after its transaction commits and not at all if it rolls back. Evicting before commit would let
 * a concurrent read put the old state back for the full five minutes.
 *
 * <p>Each cached entry carries two tokens: one for the person and one for everyone. A read takes both
 * before it loads from the database and stores them with what it loaded; an eviction replaces the
 * token, so an entry counts only while both tokens it carries are still current. A read that loaded
 * the old rows just before a commit and writes them just after the eviction therefore writes an entry
 * that is already out of date, and the next read loads again. A token that has expired or was never
 * written is replaced with a new one, which also only causes a reload.
 *
 * <p>The tokens only order the read correctly when the load sees what was committed when they were
 * taken. A load inside a transaction that was already open does not: on CockroachDB a transaction
 * reads at the timestamp it started with, so it can take tokens issued after a writer committed and
 * still load the rows from before that commit. Such a load is answered from the database and the
 * cache is left alone; only a load that runs in its own transaction, started after the tokens were
 * taken, writes an entry. Reads from the cache are unaffected, since an entry is never older than
 * the tokens it carries.
 *
 * <p>The cache only saves queries, so when it fails the answer comes from the database and the
 * failure is logged. It never turns into an allow or a refusal.
 */
@Component
@Slf4j
public class CachedAccessFactsSource implements AccessFactsSource {

    public static final String CACHE = "access-facts";

    static final String MEMO = CachedAccessFactsSource.class.getName() + ".memo";

    static final String EVERYONE_TOKEN = "token:everyone";

    private final DatabaseAccessFactsSource database;
    private final CacheManager cacheManager;

    public CachedAccessFactsSource(DatabaseAccessFactsSource database, CacheManager cacheManager) {
        this.database = database;
        this.cacheManager = cacheManager;
    }

    @Override
    public AccessFacts load(AccessSubject subject) {
        Map<AccessSubject, AccessFacts> memo = requestMemo();
        if (memo == null) {
            return loadFresh(subject);
        }
        AccessFacts memoized = memo.get(subject);
        if (memoized != null) {
            return memoized;
        }
        AccessFacts facts = loadFresh(subject);
        memo.put(subject, facts);
        return facts;
    }

    private AccessFacts loadFresh(AccessSubject subject) {
        if (!database.isActiveMember(subject)) {
            return AccessFacts.noAccess();
        }
        String key = key(subject.organizationId(), subject.employeeId());
        Tokens tokens = tokens(subject.organizationId(), subject.employeeId());
        if (tokens == null) {
            return database.loadHoldings(subject);
        }
        TaggedHoldings cached = read(key);
        if (cached != null && tokens.match(cached)) {
            return cached.holdings().toFacts();
        }
        // Checked before the load: an open transaction here is the caller's, and its snapshot may
        // predate the tokens. The load then runs inside it and must not be cached.
        boolean callerTransaction = TransactionSynchronizationManager.isActualTransactionActive();
        AccessFacts facts = database.loadHoldings(subject);
        if (callerTransaction) {
            log.debug("Access facts for {} loaded inside the caller's transaction; not cached", key);
            return facts;
        }
        write(key, new TaggedHoldings(tokens.person(), tokens.everyone(), CachedHoldings.of(facts)));
        return facts;
    }

    private record Tokens(String person, String everyone) {
        boolean match(TaggedHoldings cached) {
            return person.equals(cached.person()) && everyone.equals(cached.everyone());
        }
    }

    /** The current tokens, taken before the database is read; null if the cache cannot give them. */
    private Tokens tokens(Long organizationId, Long employeeId) {
        try {
            Cache cache = cacheManager.getCache(CACHE);
            if (cache == null) {
                return null;
            }
            return new Tokens(currentToken(cache, personToken(organizationId, employeeId)),
                    currentToken(cache, EVERYONE_TOKEN));
        } catch (RuntimeException e) {
            log.warn("Could not read the access facts cache tokens; loading from the database", e);
            return null;
        }
    }

    private static String currentToken(Cache cache, String key) {
        String held = cache.get(key, String.class);
        if (held != null) {
            return held;
        }
        String fresh = UUID.randomUUID().toString();
        Cache.ValueWrapper existing = cache.putIfAbsent(key, fresh);
        return existing != null && existing.get() instanceof String other ? other : fresh;
    }

    /** The entry, or null on a miss, a failure, or a value in a form this release does not write. */
    private TaggedHoldings read(String key) {
        try {
            Cache cache = cacheManager.getCache(CACHE);
            Cache.ValueWrapper value = cache == null ? null : cache.get(key);
            return value != null && value.get() instanceof TaggedHoldings tagged ? tagged : null;
        } catch (RuntimeException e) {
            log.warn("Could not read {} from the access facts cache; loading from the database", key, e);
            return null;
        }
    }

    private void write(String key, TaggedHoldings holdings) {
        try {
            Cache cache = cacheManager.getCache(CACHE);
            if (cache != null) {
                cache.put(key, holdings);
            }
        } catch (RuntimeException e) {
            log.warn("Could not write {} to the access facts cache", key, e);
        }
    }

    /** Drops one person's cached holdings once the current transaction commits. */
    public void evictAfterCommit(Long organizationId, Long employeeId) {
        afterCommit(() -> {
            replaceToken(personToken(organizationId, employeeId));
            evictNow(key(organizationId, employeeId));
            Map<AccessSubject, AccessFacts> memo = requestMemo();
            if (memo != null) {
                memo.keySet().removeIf(subject -> subject.organizationId().equals(organizationId)
                        && subject.employeeId().equals(employeeId));
            }
        });
    }

    /**
     * Drops every cached holding once the current transaction commits, for a change that reaches
     * many people at once, such as editing a role. The cache is not partitioned by organization,
     * so this clears all of them; such edits are rare and the next request reloads.
     */
    public void evictAllAfterCommit() {
        afterCommit(() -> {
            try {
                Cache cache = cacheManager.getCache(CACHE);
                if (cache != null) {
                    cache.clear();
                }
            } catch (RuntimeException e) {
                log.error("Could not clear the access facts cache; changes may take up to {} to show",
                        AccessFactsCacheConfiguration.TIME_TO_LIVE, e);
            }
            replaceToken(EVERYONE_TOKEN);
            Map<AccessSubject, AccessFacts> memo = requestMemo();
            if (memo != null) {
                memo.clear();
            }
        });
    }

    /** Makes every entry written with the old token out of date, including one written later. */
    private void replaceToken(String key) {
        try {
            Cache cache = cacheManager.getCache(CACHE);
            if (cache != null) {
                cache.put(key, UUID.randomUUID().toString());
            }
        } catch (RuntimeException e) {
            log.error("Could not replace {} in the access facts cache; the change may take up to {} to show",
                    key, AccessFactsCacheConfiguration.TIME_TO_LIVE, e);
        }
    }

    private void evictNow(String key) {
        try {
            Cache cache = cacheManager.getCache(CACHE);
            if (cache != null) {
                cache.evict(key);
            }
        } catch (RuntimeException e) {
            log.error("Could not evict {} from the access facts cache; the change may take up to {} to show",
                    key, AccessFactsCacheConfiguration.TIME_TO_LIVE, e);
        }
    }

    /** Runs the action after the current transaction commits; at once when there is none. */
    private static void afterCommit(Runnable action) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            action.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                action.run();
            }
        });
    }

    @SuppressWarnings("unchecked")
    private static Map<AccessSubject, AccessFacts> requestMemo() {
        RequestAttributes request = RequestContextHolder.getRequestAttributes();
        if (request == null) {
            return null;
        }
        Object memo = request.getAttribute(MEMO, RequestAttributes.SCOPE_REQUEST);
        if (memo != null) {
            return (Map<AccessSubject, AccessFacts>) memo;
        }
        Map<AccessSubject, AccessFacts> created = new ConcurrentHashMap<>();
        request.setAttribute(MEMO, created, RequestAttributes.SCOPE_REQUEST);
        return created;
    }

    static String key(Long organizationId, Long employeeId) {
        return organizationId + ":" + employeeId;
    }

    static String personToken(Long organizationId, Long employeeId) {
        return "token:" + key(organizationId, employeeId);
    }
}
