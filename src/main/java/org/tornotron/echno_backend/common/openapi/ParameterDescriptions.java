package org.tornotron.echno_backend.common.openapi;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Wording for the parameters that mean the same thing on every operation that takes them: record
 * ids, paging, date ranges and the common list filters. A handler that needs to say more writes
 * {@code @Parameter(description = ...)}, which is left as written.
 */
public final class ParameterDescriptions {

    private static final Pattern CAMEL_HUMP = Pattern.compile("(?<=[a-z0-9])(?=[A-Z])");

    /** Id parameters whose name alone does not say which record is meant. */
    private static final Map<String, String> IDS = Map.ofEntries(
            Map.entry("subContractId", "subcontract"),
            Map.entry("ncrId", "non-conformance report"),
            Map.entry("taxIdId", "tax registration"),
            Map.entry("wbsElementId", "WBS element"),
            Map.entry("spatialNodeId", "site structure node"),
            Map.entry("nodeId", "site structure node"),
            Map.entry("entityId", "record the attachments belong to"),
            Map.entry("targetId", "record asked about"),
            Map.entry("targetOrganizationId", "organization the policy is applied to"),
            Map.entry("globalId", "element, as its IFC GlobalId"),
            Map.entry("storeyGlobalId", "storey, as its IFC GlobalId"),
            Map.entry("sourceDocumentId", "source document"),
            Map.entry("actorId", "user who acted"),
            Map.entry("approvedById", "approving employee"),
            Map.entry("closedById", "employee who closed it"),
            Map.entry("raisedById", "employee who raised it"),
            Map.entry("requestedById", "requesting employee"),
            Map.entry("verifiedById", "verifying employee"),
            Map.entry("assigneeId", "assigned employee"),
            Map.entry("creatorId", "creating employee"));

    /** What a bare {@code {id}} names, by the path segment before it. */
    private static final Map<String, String> SEGMENTS = Map.ofEntries(
            Map.entry("attendance", "attendance record"),
            Map.entry("attendance-regularizations", "attendance regularization"),
            Map.entry("attendance-settings", "attendance settings record"),
            Map.entry("comments", "comment"),
            Map.entry("employee", "employee"),
            Map.entry("events", "event"),
            Map.entry("grns", "goods received note"),
            Map.entry("labour", "labour record"),
            Map.entry("messages", "chat message"),
            Map.entry("ncrs", "non-conformance report"),
            Map.entry("organization", "organization"),
            Map.entry("project", "project"),
            Map.entry("rooms", "chat room"),
            Map.entry("reverse", "journal entry to reverse"),
            Map.entry("runs", "run"),
            Map.entry("sub-contracts", "subcontract"),
            Map.entry("trades", "inspection trade"),
            Map.entry("user", "user"),
            Map.entry("work-categories", "work category"));

    private static final Map<String, String> NAMES = Map.ofEntries(
            Map.entry("page", "Page to return, counted from 0."),
            Map.entry("size", "Number of records on a page."),
            Map.entry("pageable", "Paging and sorting: `page` (from 0), `size` and `sort`."),
            Map.entry("limit", "Largest number of results to return."),
            Map.entry("search", "Free-text filter on the records listed."),
            Map.entry("q", "Text to search for."),
            Map.entry("name", "Name, or part of one, to search for."),
            Map.entry("startDate", "First date of the range."),
            Map.entry("endDate", "Last date of the range."),
            Map.entry("fromDate", "Start of the date range."),
            Map.entry("toDate", "End of the date range."),
            Map.entry("from", "Start of the time range."),
            Map.entry("to", "End of the time range."),
            Map.entry("asOfDate", "Date the figures are reported as of."),
            Map.entry("date", "Date the request applies to."),
            Map.entry("month", "Month, 1 to 12."),
            Map.entry("year", "Calendar year."),
            Map.entry("withinDays", "How many days ahead to look."),
            Map.entry("includeInactive", "Also return inactive records."),
            Map.entry("includeArchived", "Also return archived records."),
            Map.entry("includeRetired", "Also return retired elements."),
            Map.entry("includeRetiredRegions", "Also return retired regions."),
            Map.entry("activeOnly", "Return only active records."),
            Map.entry("currentOnly", "Return only the current revisions."),
            Map.entry("active", "Filter by whether the record is active."),
            Map.entry("open", "Filter by whether the record is still open."),
            Map.entry("converted", "Filter by whether the item has been turned into a purchase order."),
            Map.entry("requiresApproval", "Filter by whether approval is required."),
            Map.entry("hasRegions", "Filter by whether regions are marked."),
            Map.entry("status", "Status to filter by."),
            Map.entry("approvalStatus", "Approval status to filter by."),
            Map.entry("reviewStatus", "Review status to filter by."),
            Map.entry("type", "Type to filter by."),
            Map.entry("kind", "Kind of value."),
            Map.entry("category", "Category to filter by."),
            Map.entry("result", "Result to filter by."),
            Map.entry("trade", "Trade code."),
            Map.entry("source", "Source to filter by."),
            Map.entry("department", "Department name."),
            Map.entry("billingModel", "Billing model to filter by."),
            Map.entry("elementType", "Element type code."),
            Map.entry("projectType", "Project type."),
            Map.entry("entityType", "Kind of record the attachments belong to."),
            Map.entry("targetType", "Kind of record asked about."),
            Map.entry("subjectType", "Kind of record the event is about."),
            Map.entry("eventType", "Event type to filter by."),
            Map.entry("documentType", "Kind of document."),
            Map.entry("sourceDocumentType", "Kind of source document."),
            Map.entry("consumptionType", "Consumption type."),
            Map.entry("transactionType", "Transaction type."),
            Map.entry("locationType", "Storage location type."),
            Map.entry("payeeType", "Kind of payee."),
            Map.entry("modelName", "Name of the detecting model."),
            Map.entry("modelVersion", "Version of the detecting model."),
            Map.entry("minConfidence", "Lowest detection confidence to return."),
            Map.entry("maxConfidence", "Highest detection confidence to return."),
            Map.entry("purchaseOrderNumber", "Number of the purchase order."),
            Map.entry("reason", "Reason, kept with the record."),
            Map.entry("amount", "Amount of money."),
            Map.entry("raisedBy", "Employee who raised it."),
            Map.entry("verifiedBy", "Employee who verified it."),
            Map.entry("key", "Key of the item."),
            Map.entry("code", "Code of the record."),
            Map.entry("role", "Role name."),
            Map.entry("featureCode", "Feature code."),
            Map.entry("data", "Details of the clock event, sent as query fields."),
            Map.entry("Idempotency-Key",
                    "Client-chosen key that makes a retry of the same request take effect once."));

    /** Methods on which an optional id in the query narrows what is returned. */
    private static final Set<String> READS = Set.of("GET");

    private ParameterDescriptions() {
    }

    /**
     * The wording for one parameter, or empty when its name is not one of the shared ones.
     *
     * @param method the HTTP method, upper case
     * @param path the operation's path template
     * @param in where the parameter is carried: {@code path}, {@code query} or {@code header}
     * @param name the parameter's name
     * @param required whether the caller must send it
     */
    public static Optional<String> describe(String method, String path, String in, String name, boolean required) {
        if ("id".equals(name)) {
            return Optional.of("Id of the " + recordBefore(path, name) + ".");
        }
        if ("version".equals(name)) {
            return Optional.of("path".equals(in)
                    ? "Version of the model."
                    : "Record version the caller last read; a stale one is refused.");
        }
        if ("page".equals(name) && "path".equals(in)) {
            return Optional.of("Page of the document, counted from 1.");
        }
        if (name.endsWith("Id")) {
            String record = IDS.getOrDefault(name, words(name.substring(0, name.length() - 2)));
            boolean filter = "query".equals(in) && !required && READS.contains(method);
            return Optional.of(filter
                    ? "Only records for this " + record + " (its id)."
                    : "Id of the " + record + ".");
        }
        return Optional.ofNullable(NAMES.get(name));
    }

    private static String recordBefore(String path, String name) {
        String[] segments = path.split("/");
        String previous = "record";
        for (String segment : segments) {
            if (segment.equals("{" + name + "}")) {
                break;
            }
            if (!segment.equals("web") && !segment.startsWith("{")) {
                previous = segment;
            }
        }
        String known = SEGMENTS.get(previous);
        if (known != null) {
            return known;
        }
        String singular = previous.endsWith("ies")
                ? previous.substring(0, previous.length() - 3) + "y"
                : previous.replaceAll("s$", "");
        return singular.replace('-', ' ');
    }

    private static String words(String camelCase) {
        return String.join(" ", CAMEL_HUMP.split(camelCase)).toLowerCase(java.util.Locale.ROOT);
    }
}
