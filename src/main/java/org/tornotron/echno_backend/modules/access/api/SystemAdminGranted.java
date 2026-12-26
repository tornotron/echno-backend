package org.tornotron.echno_backend.modules.access.api;

/**
 * Published, inside the change's transaction, when a person is given the System Admin role across an
 * organization they did not already hold it in, whichever way it was given: the Roles and Permissions
 * screen, an accepted invitation, or a new organization's first administrator.
 */
public record SystemAdminGranted(Long organizationId, Long employeeId) {
}
