package org.tornotron.echno_backend.modules.access.web.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;

/**
 * The whole set of roles a role's holders may assign; it replaces the current set.
 *
 * @param roleIds the roles; empty clears the set
 */
@Schema(description = "The roles to assign.")
public record AccessRoleIdsRequest(@Schema(description = "Roles that holders may assign; empty clears the set.") @NotNull List<@NotNull UUID> roleIds) {
}
