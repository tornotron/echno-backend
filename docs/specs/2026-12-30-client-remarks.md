# Client remarks

Product decision of 30 Dec 2026 (Anand, product owner). Builds on the client project scope note
(`2026-12-14-client-project-scope.md`) and the default roles of access-041.

## Rule

A Client / Owner login stays view-only: it approves nothing and gets none of the staff features
(company directory, internal chat, raising issues). It may leave a remark on an item it can see. The
remark goes to the person responsible for the item, and until that person (or someone who may edit the
item) resolves it with a note, staff cannot change or add to the item. Each organization decides
whether an open remark holds the item: the setting `client_remarks_block_changes` is on by default.

## What a client sees today

From the template grants (access-031 to access-041), the Client / Owner holds, all with scope
`ASSIGNED_PROJECTS`: `projects:read`, `wbs:read`, `progress:read`, `inspections:read`, `ncrs:read`,
`documents:read`, `documents:read-reports`, and `assistant:read` and `assistant:ask` across the
organization. It holds no baseline (`DatabaseAccessFactsSource.WITHHOLDING_THE_BASELINE`).

Before this change a client read inspections but not tasks (`tasks:read` is the employee baseline's,
which the client withholds) or contractor bills (`progress-bills:read`).

The product owner described a client commenting on a task, so access-044 also gives the Client / Owner
`tasks:read` on its assigned projects. It is a read and nothing more. Bills stay unread by default.

### What a client reads of people, files and issues

`TaskDto`, `ProjectDto`, `WbsElementDto` and `OrganizationDto` were built for staff. Before this change
a client reading them got more than the item: every `EmployeeDto` in full (phone, email, address, date
of birth, blood group, emergency contact, CV link, personal files), every file on a task whatever its
sharing, a task's issues with their comments (staff discussion), and, through the organization list,
the whole roster and project tree of the organization.

`ReaderView` (common.service) now decides what each caller reads, from the caller's own grants and
never from the request. Each part follows the permission that governs that data elsewhere:

| Part | Full for | Anyone else gets |
| --- | --- | --- |
| People (`creator`, `assignees`, `employees`, `createdBy`) | `team:read` across the organization, the staff-directory test `TeamAccess` uses | a summary: id, organization id, name, designation, photo |
| Files (`attachments` on a task or project) | `documents:read` across the organization | only the files shared with the client, on a project they reach (the `ClientDocuments` rule) |
| Issues (`issues` on a task) | `issues:read` on the task's project | an empty list |
| An organization in a list | `team:read` across that organization | the membership shape (no roster, no project tree) |

The client-or-owner role holds none of these reads, so it gets the reduced form everywhere; every staff
role holds all of them through the employee baseline and sees what it saw before. A caller who cannot
be resolved gets the least. The responses keep their schemas: the reduced parts are left null or empty.

The task, project, WBS, organization and user services map every read through the view. Inspection,
observation and progress-inspection evidence lists apply the files rule, so a client sees only evidence
shared with the client. Quick search narrows projects, tasks and issues to the projects the caller reads
each on, so a client finds the projects and tasks they are on and no issues.
`ReaderViewRatchetTest` holds every handler the client role can call to narrowing what its response
type carries: employees and issues through the view, files through the view or `ClientDocuments`, search
hits through the caller's project reach; or to an exempt entry with the reason. The Echno Bot's task
provider reads only scalar fields (title, status, progress, dates) through the task service, so its
answers carry none of these.

## Items

A remark names its item by type and id, so the record does not depend on any one module.

| Type | Item | Who it goes to | A client may remark when |
| --- | --- | --- | --- |
| `TASK` | a task | the assignee (lowest id when there are several), else a project manager on the project | the client reads the task (`tasks:read` reaching it) |
| `INSPECTION` | an inspection | its inspector, else a project manager on the project | the client reads the inspection (`inspections:read` on its project) |
| `BILL` | a running (RA) or milestone bill | whoever prepared it, else whoever submitted it, else a finance manager on the project, else a project manager | the client reads the bill (`progress-bills:read` on it) |

Bills are built in full, so an organization that gives its client role `progress-bills:read` on its
Roles screen gets remarks on them with no further change.

Each item type is a `ClientRemarkTarget` registered by the code that owns the item (tasks, the
inspections module, work progress billing). The remark service asks the target for the item's project,
the responsible person, and whether the caller may read or edit it. Nothing else crosses the boundary.

## Record

`client_remark` (v4.0/166): id (UUID), organization_id, project_id, entity_type, entity_id (text, since
tasks are numbered and inspections and bills are UUIDs), entity_label (the item's name when the remark
was left, so a list can show it without loading the item), author_id, body (up to 2000 characters), status
(`OPEN` or `RESOLVED`), routed_to, resolution_note (up to 2000), resolved_by, resolved_at, created_at.
People are employee ids. An index on (organization_id, entity_type, entity_id, status) serves the gate.

## Permissions

A new area, `client-remarks`, told apart by project, with actions `read`, `create` and the named action
`resolve`. Defaults (access-044):

| Role | Grants |
| --- | --- |
| Client / Owner | `client-remarks:create`, `tasks:read` (assigned projects) |
| Employee baseline | `client-remarks:read`, `client-remarks:resolve` (assigned projects) |
| System Admin, Management Director | `client-remarks:read`, `client-remarks:resolve` (all) |

- **Create** needs `client-remarks:create` on the item's project and a read of the item itself.
- **Read**: the author always reads their own remarks. Anyone else needs `client-remarks:read` on the
  remark's project.
- **Resolve** needs `client-remarks:resolve` on the project, and the caller must be the person the remark
  went to or someone who may edit the item. The permission lets an organization take resolving away from
  a role; the second condition keeps a reader who has nothing to do with the item from closing it. A note
  is required.

A second changeset records the new grants as already given to every customized role made from these
templates (the access-028 and access-041 way), so the reconciler carries them only to organizations that
have not changed those roles.

## The gate

`ClientRemarkGate.requireNoOpenRemark(type, id)` is the one check. When the organization's setting is
on and the item has an open remark, it refuses with 409 `CLIENT_REMARK_OPEN`, naming the remark, its
author and its text. Resolving is never gated. Guarded write paths:

- **Task**: partial update (fields, progress, status, attachments sent with it), batch update, delete,
  attachments filed through the attachment API (upload, presign, register, delete, and a file's
  document details and client sharing), an issue raised against the task or moved onto it, a change to
  one of its issues, a comment added to one of its issues or corrected, and material consumption
  recorded against it. A task has no subtasks in this model.
- **Inspection**: update (status, result and fields), recording a check point, photo presign, adding and
  removing check point and defect photos, replacing annotations, evidence upload, presign, register and
  delete (and the evidence's details and sharing through the attachment API), an NCR raised from the
  inspection and every later step of that NCR (assign, corrective action complete, verify, reject,
  reopen, close), a reinspection scheduled for one of its defects or its NCR and the outcome recorded
  on it, and an observation review whose outcome lands on it (a check-item result, a defect created on
  it or linked to it, the observation filed against it).
- **Bill**: update, submit, cancel, measurement, verify, return for correction, manual adjustments,
  certify, approve, notes, documents (presign, register, delete, and their details and sharing through
  the attachment API), and raising, authorizing and recording a
  payment. Rejecting a payment and the payout webhook are left open: the first only stops money, and the
  second records what the bank did.

The generic attachment delete refuses a file filed against a record keyed by a UUID (an inspection's
evidence, a bill's documents): those go through the record's own delete, which runs its own checks. It
also finds the file in the caller's organization only.

A write made with no tenant in context passes the gate: remarks are kept per organization, and the
writes that run that way are the system's own (schedulers, provider webhooks), never a staff member's.

A ratchet test (`ClientRemarkGateRatchetTest`) lists every write handler under the three items' paths as
guarded or exempt, and checks through the call graph that each guarded handler reaches the gate. A new
write handler fails the build until it is placed on one of the lists.

## Setting

`organization.client_remarks_block_changes`, boolean, default true. Read and set by the organization's
admin at `GET` and `PUT /api/v1/organization/web/{id}/client-remarks-setting`, guarded by `org-admin:read`
and `org-admin:edit` the way the dataset-consent flag is. When it is off, remarks are still recorded,
routed and resolved; they just do not hold the item.

## Endpoints

Under `/api/v1/client-remarks/web`:

- `POST` creates a remark: `{ itemType, itemId, body }`.
- `GET /items/{itemType}/{itemId}` lists an item's remarks, optionally by status.
- `GET /projects/{projectId}` lists a project's remarks, optionally by status and only those routed to
  the caller.
- `POST /{id}/resolve` resolves one: `{ note }`.

Lists are `PageResponse`, newest first with the id breaking ties.

## Notification

The routed person gets an in-app notification (`CLIENT_REMARK_RAISED`) through `NotificationService`,
and the author gets one (`CLIENT_REMARK_RESOLVED`) when it is resolved. When nobody can be named the
remark is still recorded, unrouted, and anyone who may edit the item can resolve it.
