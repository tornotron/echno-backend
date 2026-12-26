# Client and owner project scope

Issue: echno-backend #1105. Builds on the access matrix design note
(`2026-10-30-access-matrix-and-identity-provider.md`, sections 2.3 and 2.7) and the starting roles
of #1104 (`access-031`).

## Problem

The approved table gives the Client / Owner read access to their own projects' schedule (WBS),
progress, inspections and NCRs, shared documents and reports. Those areas answered on the whole
organization: a plain `@access.can` guard held for any grant, and nothing narrowed the queries. A
client grant there would have shown every project, so #1104 left the cells out and the client saw only
the project header.

## Rule

A client or owner reads a record when its project is one they are a member of (`project_employees`),
the same rule as their `projects:read`. Their grants carry scope `ASSIGNED_PROJECTS`. A role given on
one project narrows further to that project, as design note 2.7 already says.

## Areas told apart by project

The records in these areas name a project and no owner or related person a grant could follow. An
area declares this with `ScopeAwareArea.byProject()`. For such an area:

1. **The writer offers two scopes**: `ALL` and `ASSIGNED_PROJECTS`. `OWN` and `RELATED` are refused,
   since no record could match them.
2. **A plain guard counts only an organization-wide `ALL` grant.** `@access.can('wbs', 'edit')` on
   one of these areas ignores a grant held on a project or limited to assigned projects. Every handler
   that nobody converted therefore behaves exactly as before the area registered, and a client is
   refused there. This is the fail-closed part: forgetting a handler costs the client a 403, never
   another project's data.
3. **A converted handler asks about the project**, in one of two ways:
   - `@access.canOn(#projectId, '<area>', '<action>')` when the path names the project. The engine's
     record check runs on `RecordFacts.of(organization, projectId)`.
   - `@access.canOnAnyProject('<area>', '<action>')` on the handler, with the service narrowing to
     `CallerAccess.projectsReached(area, action)`: a list query adds the project condition (so page
     and total agree) and a read of one record outside the reach reports it missing.

`ProjectReach` is the project-only reading of an `AccessFilter`: everything, or the filter's whole
projects. Links never match a record that names only a project, so they are left out.

## Areas and handlers

| Area | Registered by | Converted reads | Client grant |
| --- | --- | --- | --- |
| `wbs` | `WbsAccess` | tree, flat list, one element, leaves, schedule (`canOn`, both twins) | `wbs:read` (access-034) |
| `progress` | `ProgressAccess` | list, one inspection, its evidence (`canOnAnyProject`, service narrows) | `progress:read` (access-034) |
| `inspections` | `InspectionAreas` | one inspection, its annotations, PDF, evidence and timeline, one reinspection (`canOnAnyProject` and `@inspectionReads`); the list narrows in the query | `inspections:read` (access-035) |
| `ncrs` | `InspectionAreas` | one report, its PDF, timeline and reinspections; the register narrows in the query | `ncrs:read` (access-035) |
| `documents` | `DocumentsAccess` | the attachment list and a project's files (shared files only); the PDF report (`canOnAnyProject`, `ReportScope` narrows) | `documents:read` (access-036), `documents:read-reports` (access-039) |
| `progress-bills` | `BillingArea` | every handler, reads and writes (see below) | none |

Writes keep their plain guards in this change, so they stay organization-wide. So do the
observation reads and the inspection event search: a client is refused there. The NCR punch-list PDF
was converted later (#1105): it asks `canOnAnyProject` and narrows its query to the NCRs reached.
The checklist templates (`inspection-checklists`) are the organization's catalogue and sit on no
project, so the client gets no grant on them; an inspection carries its own check points.

For one inspection, report or reinspection, `InspectionReads` looks up the record's project (a
report takes its inspection's) and asks `CallerAccess.canOn`. An inspection may have no project; it,
and a report on it, needs an organization-wide read. A record this organization does not hold passes,
so the service answers 404, the convention `InspectionSecurityService` already follows.

A read of one WBS element now checks that the element is on the project in the path. Before, the
path's project was ignored and any element of the organization was returned.

## Contractor bills

`progress-bills` registered later, for staff rather than the client: a role given a billing
permission on one project (a project manager or finance manager on a single site) did nothing before,
because the engine drops a project-limited grant on an area that is not scope aware. It counts now,
on that project only. That includes `progress-bills:authorize-payment`, which `PaymentAuthorizers`
already asked through `canOn`, as the billing spec says it should.

Unlike the areas above, every handler is converted, writes included, so no plain guard is left on
the billing surface:

- the lists (overview, projects, activity, contracts, bills) ask `canOnAnyProject` and narrow in
  the query to `ProjectReach`; a list filtered to a project outside the reach is refused (403);
- the handlers whose path names the project (one project, its payment authorizer) ask `canOn`;
- every other handler asks `canOnAnyProject` and `@billingAccess` about the record its path names:
  a contract or a bill answers for its own project, a BOQ item, deduction rule or milestone
  requirement for its contract's, and a payment for its bill's. A record outside the reach is
  refused (403); one this organization does not hold passes, so the service answers 404.

The payment authorizer view's `readerMayChange` asks `canOn` for the project. The one plain guard
left on the area is the document ingestion's BOQ write (`ContractBoqPort.WRITE_GUARD`), which stays
organization-wide. Staff read billing through the baseline's organization-wide `progress-bills:read`,
so nothing changes for a role given across the organization (`BillingProjectScopeIT`,
`ContractBillServiceIT`).

A bill keeps the project it was raised on, and the checks on a contract ask about the contract's
project. The two must agree, so a contract with bills, a BOQ, deduction rules or milestone
requirements can no longer move to another project (`SubContractService`, through
`SubContractRecords`, the same check that guards deleting it).

## Documents and reports

Documents were finished in #1144: attachments carry a "shared with the client" flag, and a reader
without an organization-wide `documents:read` gets only the shared files of the projects they reach
(`ClientDocuments`).

The PDF report (`GET /generate-report/pdf`) asks `@access.canOnAnyProject('documents', 'read-reports')`.
`ReportScope` decides what it covers from `CallerAccess.projectsReached('documents', 'read-reports')`:

- a reader across the organization gets the organization's report, exactly as before;
- a reader limited to some projects, such as the client or owner, gets a report built from those
  projects' tasks, stage counts and indents only (`TaskService.getTasksOnProjectsForReport`,
  `countTasksByStageOnProjects`, `IndentService.getIndentsOnProjectsForReport`), never from the
  organization-wide reads;
- `projectId` narrows the report to one project. A project outside the reach is refused (403); one the
  organization does not hold is missing (404).

The report's tasks and indents follow the report grant, not `tasks:read` or `indents:read`: the client
holds neither, and the report on their project is what the approved table gives them.

## Tests

- `AccessGuardTest`: the plain guard on a by-project area, `canOn`, and the projects reached.
- `ClientProjectScopeIT`: the client-owner starting role on the real engine, given across the
  organization and on a project, reads its own project only; staff still read every project.
- `ProgressInspectionServiceIT`: the list, total, one record and evidence narrow to the reach.
- `WbsScheduleServiceIT`: an element read through another project is missing.
- `NcrServiceIT`: the register and the inspection list narrow to the reach, page and total alike.
- `InspectionReadsTest`: one inspection, report and reinspection are decided on their project.
- `ReportScopeTest`, `ReportPdfRenderTest`: the report covers the whole organization, the projects
  reached, or one named project, and refuses a project outside the reach.
- `TaskAccessFilterIT`, `IndentAccessFilterIT`: the report's task and indent queries keep only the
  named projects of the caller's organization.
- `NcrReportPdfServiceTest`: the punch list passes the reach into its query.
- `NcrServiceIT`: the inspection and NCR figures (`/stats`) count only the projects reached.
- The equivalence ITs and guard tests for both areas pass unchanged apart from the new guard strings.
