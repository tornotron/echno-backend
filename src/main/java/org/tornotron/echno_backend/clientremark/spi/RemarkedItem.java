package org.tornotron.echno_backend.clientremark.spi;

import org.tornotron.echno_backend.clientremark.ClientRemarkItemType;

/**
 * One item as its owner describes it to the remark service, answered for the caller of the request.
 *
 * @param type            what kind of item it is
 * @param id              its id as text
 * @param projectId       the project it sits on; every item a remark can be left on names one
 * @param label           its name as a person reads it, such as a task title or an inspection number
 * @param responsibleId   the employee a remark on it goes to; null when nobody can be named
 * @param callerMayRead   whether the caller may read the item
 * @param callerMayEdit   whether the caller may change the item
 * @param actionUrl       the web page of the item, for the notification
 */
public record RemarkedItem(
        ClientRemarkItemType type,
        String id,
        Long projectId,
        String label,
        Long responsibleId,
        boolean callerMayRead,
        boolean callerMayEdit,
        String actionUrl) {
}
