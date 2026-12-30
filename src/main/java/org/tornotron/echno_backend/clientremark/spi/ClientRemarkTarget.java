package org.tornotron.echno_backend.clientremark.spi;

import java.util.Optional;
import org.tornotron.echno_backend.clientremark.ClientRemarkItemType;

/**
 * One kind of item a client may leave a remark on, registered by the code that owns the item.
 *
 * <p>The remark service knows nothing about tasks, inspections or bills: it asks the target for the
 * item's project, the person responsible for it, and whether the caller may read or change it. Each
 * target answers from its own records and access rules, so module boundaries stay where they are.
 */
public interface ClientRemarkTarget {

    /** The kind of item this target describes. */
    ClientRemarkItemType type();

    /**
     * The item with this id in the request's organization, answered for the caller, or empty when there
     * is no such item there. An id that does not parse is an item that does not exist.
     */
    Optional<RemarkedItem> describe(String itemId);
}
