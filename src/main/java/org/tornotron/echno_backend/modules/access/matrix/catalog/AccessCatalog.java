package org.tornotron.echno_backend.modules.access.matrix.catalog;

import java.util.List;
import java.util.stream.Stream;
import org.tornotron.echno_backend.modules.access.api.AccessPermission;

/**
 * Every area the matrix covers that is not declared by a module manifest, the section the Roles
 * &amp; Permissions screen lists it under, and the actions it offers.
 *
 * <p>Sections follow the roles guide's twelve areas. Each area offers the five common actions; an
 * area may add named ones, such as the steps of a contractor bill. A module's own permissions come
 * from its manifest and are added by {@link AccessCatalogReader}, which also says which of them
 * are enforced.
 */
public final class AccessCatalog {

    /** The five actions every area offers, in the order the screen shows them. */
    public static final List<String> COMMON_ACTIONS = List.of(
            AccessPermission.READ, AccessPermission.CREATE, AccessPermission.EDIT,
            AccessPermission.APPROVE, AccessPermission.DELETE);

    /** One area: its id, its label, its section, and the actions beyond the common five. */
    public record Area(String id, String label, String section, List<String> namedActions) {

        public Area {
            namedActions = List.copyOf(namedActions);
        }

        /** The common actions followed by the area's named ones. */
        public List<String> actions() {
            return Stream.concat(COMMON_ACTIONS.stream(), namedActions.stream()).toList();
        }
    }

    /** The sections, in the order the screen shows them. */
    public static final List<String> SECTIONS = List.of(
            "Projects", "Progress", "Bills", "Inspect", "Talks", "Stores", "Buying", "Money",
            "People", "Docs", "Chat", "Setup");

    private static final List<Area> AREAS = List.of(
            // Marking a project completed by hand, before its tasks are, is the system admin's alone.
            new Area("projects", "Projects & Settings", "Projects", List.of("complete")),
            area("wbs", "WBS & Schedule", "Projects"),
            area("tasks", "Tasks", "Projects"),
            // Every member reads, leaves and edits a comment, while only the system admin and project
            // manager raise or change an issue, so comments are an area of their own.
            area("issues", "Issues", "Projects"),
            area("issue-comments", "Issue Comments", "Projects"),
            // Remarks a client or owner leaves on a task, inspection or bill they can see. The client
            // creates; staff read and resolve. Resolving lifts the remark's hold on the item, and an
            // organization may give it to some roles only, so it is a named action.
            new Area("client-remarks", "Client Remarks", "Projects", List.of("resolve")),
            area("bim", "3D Models & Site Layout", "Projects"),
            // Labour is the workforce register, which HR and the system admin keep, while every member
            // reads the subcontracts, so the two are areas of their own.
            area("construction", "Subcontracts", "Projects"),
            area("labour", "Labour", "Projects"),
            area("assets", "Assets & Equipment", "Projects"),
            area("compliance", "Risk Register", "Projects"),
            area("progress", "Progress Tracking", "Progress"),
            // The last step of a bill's chain, finance paying it: the second signature on a payment.
            new Area("progress-bills", "Contractor Bills", "Bills",
                    List.of("prepare", "verify", "certify", "authorize-payment")),
            // Inspections, observations and their defects. Starting a compliance check and reading its
            // jobs is the system admin's and the project manager's, and exporting a training dataset is
            // the system admin's alone, so each is a named action. Seeing a model's detections is the
            // detection reviewer's (decision A4 of the computer vision note, still open). Posting through
            // the machine intake is the system admin's and the observation producer's, which create does
            // not match, so it is a named action too.
            new Area("inspections", "Inspections & Defects", "Inspect",
                    List.of("generate-compliance", "export-datasets", "read-detections", "intake-observations")),
            // The criteria work is judged against: checklist templates, element types and trades. Every
            // inspection reader reads them, while only the system admin and the QA engineer define them.
            area("inspection-checklists", "Checklists & Trades", "Inspect"),
            // Non-conformance reports. The corrective work is reported by the site engineer, and each
            // discipline signs off its own reports, so those are named actions.
            new Area("ncrs", "Non-conformance Reports", "Inspect",
                    List.of("report-corrective-action", "sign-off-quality", "sign-off-safety")),
            area("toolbox-talks", "Toolbox Talks", "Talks"),
            // Stock adjustments and the stock ledger. The ledger listed over the whole organization is
            // the store's and the system admin's, while a project manager reads the movements behind a
            // material, location, project or task, so the whole ledger is a named read.
            new Area("inventory", "Stock Adjustments & Ledger", "Stores", List.of("read-ledger")),
            // The catalogue is changed by the system admin and project manager, while the store keeper
            // also tunes the reorder thresholds at a storage location, so setting one is a named action.
            new Area("materials", "Materials", "Stores", List.of("set-thresholds")),
            // Both ends of a transfer are worked by a store; the project manager reads them.
            area("site-transfers", "Site Transfers", "Stores"),
            area("material-consumption", "Material Consumption", "Stores"),
            area("storage-locations", "Storage Locations", "Stores"),
            area("goods-receipts", "Goods Receipts", "Stores"),
            // Whoever raised a site transfer, purchase order or goods receipt asks for its reversal and may
            // withdraw the request, while only the system admin and project manager decide it, so
            // reversals are an area of their own beside the risk register's compliance.
            area("document-reversals", "Document Reversals", "Stores"),
            area("indents", "Material Requests", "Buying"),
            area("purchase-orders", "Purchase Orders", "Buying"),
            // A vendor's bank accounts, tax identifiers, payment terms and spend summary are read by the
            // system admin alone, while the store keeper reads the rest of a vendor.
            new Area("vendors", "Vendors", "Buying", List.of("read-financials")),
            // Expenses and receipts are read by every member, the rest of finance by the pair, so they
            // are an area of their own; payables are the system admin's alone. Configure is the
            // system admin's part of finance: the chart's import and defaults, the posting mappings
            // and the finance settings.
            area("expenses", "Expenses & Receipts", "Money"),
            new Area("finance", "Finance", "Money", List.of("configure")),
            area("payables", "Payables", "Money"),
            // Reversing a posted payment: the project manager asks, the finance manager approves and
            // executes it, and a reversal touching several bills needs a second approval from whichever
            // role the organization gives it, so the second approval is a named action.
            new Area("payment-reversals", "Payment Reversals", "Money", List.of("approve-multi-bill")),
            // Every employee reads and edits their own record and sees who reports to them, the system admin,
            // HR admin and project manager read everyone's, and only the system admin and HR admin change
            // records or read anyone's reports, so reading a reporting line is a named action. Attendance
            // records are the same area: every employee records and reads their own, the three manage
            // everyone's, and deleting one is the project manager's too while deleting an employee is
            // not, so that is a named action as well. The user accounts behind the records are too: the
            // system admin and HR admin list them and only the system admin changes or deletes another
            // person's account, which no other action in the area matches, so both are named actions. Inviting
            // a person to join is the system admin's and the HR admin's, and so is a named action too.
            new Area("team", "Team & Attendance", "People", List.of("read-reporting-lines", "delete-attendance",
                    "read-user-accounts", "manage-user-accounts", "invite")),
            // The organization's working calendar: holidays, the working week, attendance settings and
            // shift timings. Every member reads them, while only the system admin and HR admin change
            // them, so they are an area of their own beside the team.
            area("working-time", "Holidays, Shifts & Attendance Settings", "People"),
            // Every employee raises, changes and decides leave on their own, while the system admin and
            // HR admin act on anyone's; recalculating or adjusting a balance is theirs alone, so it is a
            // named action.
            new Area("leave", "Leave", "People", List.of("adjust-balances")),
            // Leave policies are read and kept by the system admin and HR admin, while only the system
            // admin creates one, so keeping a policy (changing, activating, deactivating or copying it)
            // is a named action rather than edit, which would have to come with create.
            new Area("leave-policies", "Leave Policies", "People", List.of("maintain")),
            area("leave-regularisation", "Attendance Regularisation", "People"),
            // The People dashboard's figures: headcount, on site and attendance. The system admin, HR
            // admin and management director read them across the organization, while the project
            // manager reads on site and attendance for their own projects, so the area is told apart by
            // project (PeopleDashboardAccess). Only read means anything here.
            area("people-dashboard", "People Dashboard", "People"),
            // Every member reads, files, renames and removes an attachment, while the organization's PDF
            // report is the system admin's, the HR admin's and the project manager's, so it is a named read.
            new Area("documents", "Documents", "Docs", List.of("read-reports")),
            area("chat", "Chat", "Chat"),
            // Every member reads the organization, its switched-on modules and its plan's features, and
            // records usage, while the system admin and HR admin change its details; the rest of the
            // organization's administration is the system admin's alone, so the member side is an area
            // of its own.
            area("org-profile", "Organisation Profile", "Setup"),
            // Approving a document one raised oneself, recorded as such, is the system admin's alone.
            new Area("org-admin", "Organisation Settings", "Setup", List.of("approve-own-documents")),
            area("access", "Roles & Permissions", "Setup"));

    private AccessCatalog() {
    }

    public static List<Area> areas() {
        return AREAS;
    }

    private static Area area(String id, String label, String section) {
        return new Area(id, label, section, List.of());
    }
}
