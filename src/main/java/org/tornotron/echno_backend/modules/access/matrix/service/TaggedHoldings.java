package org.tornotron.echno_backend.modules.access.matrix.service;

/**
 * A cached {@link CachedHoldings} with the tokens that were current when its rows were read. It
 * counts only while both are still current; see {@link CachedAccessFactsSource}.
 *
 * @param person   the person's token
 * @param everyone the token every entry shares, replaced by a change that reaches many people
 * @param holdings what the person held
 */
public record TaggedHoldings(String person, String everyone, CachedHoldings holdings) {
}
