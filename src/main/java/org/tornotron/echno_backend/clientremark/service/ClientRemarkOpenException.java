package org.tornotron.echno_backend.clientremark.service;

import java.util.UUID;
import lombok.Getter;
import org.tornotron.echno_backend.clientremark.ClientRemarkItemType;

/**
 * A staff write was refused because the item has a client remark nobody has resolved yet. Answered as
 * 409 with the remark's id, so a client can open it.
 */
@Getter
public class ClientRemarkOpenException extends RuntimeException {

    private final UUID remarkId;
    private final ClientRemarkItemType itemType;
    private final String itemId;

    public ClientRemarkOpenException(String message, UUID remarkId, ClientRemarkItemType itemType, String itemId) {
        super(message);
        this.remarkId = remarkId;
        this.itemType = itemType;
        this.itemId = itemId;
    }
}
