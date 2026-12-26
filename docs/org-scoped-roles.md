# Organization-Scoped Roles — Complete Guide

> **Where a person's role lives now.** This guide describes the Keycloak subgroup model as it was
> first built. A person's role in an organization is now recorded in Echno's role assignments (the
> Roles and Permissions screen, an accepted invitation, the first-organization bootstrap), and
> `JwtAuthConverter` mints the same `ORG_{id}_ROLE_{role}` authorities from those rows. Nothing in the
> application writes a person into a role subgroup any more; the `KeycloakGroupService` methods that
> did (`assignOrgRole`, `removeOrgRole`, `getUserOrgRoles`) are gone.
>
> The subgroups still exist and are still read, in three places:
>
> - **Machine logins.** A service account has no employee record, so its token groups are all it has.
>   An operator places it in `org-{id}` and `org-{id}/observation-producer`, and the observation intake
>   check reads that from the token (see `KeycloakTokenGroups`, `MachineLogins`).
> - **Group-only accounts.** An account the first role import found in an organization's group with
>   no employee there (a bootstrap administrator) still has its token groups honoured in that
>   organization, and the startup MFA reconcile enrols the members of its `/system-admin` subgroup.
> - **The one-time role import** (`KeycloakRoleImport`) reads every role subgroup's members.
>
> New organizations still get one subgroup per `OrgRole` value, and offboarding still clears them.
> Read the sections below with that in mind.

## The Problem This Solves

Before this feature, your app had **global** permissions. If you gave a user the `organization:admin` permission, they became an admin for **every single organization** in the system. There was no way to say:

> "User Ravi is an admin, but only for TechCorp (org #5). He should have no special powers in BuildInc (org #10)."

Now you can do exactly that.

---

## The Core Idea (Read This First)

The entire system is built on one simple concept from Keycloak: **groups can have child groups (subgroups)**.

Think of it like folders on your computer:

```text
org-5/                      ← This is a folder (Keycloak group) for the organization
    ├── system-admin        ← This is a subfolder (subgroup) for the role
    ├── org-manager
    ├── hr-admin
    ├── project-manager
    ├── qa-engineer
    ├── safety-officer
    ├── site-engineer
    ├── store-keeper
    └── observation-producer
```

- When a user **joins an organization**, they are placed inside the `org-5` folder.
- When a user is **assigned a role** (like system-admin), they are placed inside the `org-5/system-admin` subfolder.

Keycloak puts these folder paths into the user's login token (JWT). Your Spring Boot app reads the token and knows:
- "This user is a member of org 5" (because they're in `org-5`)
- "This user is a system-admin in org 5" (because they're in `org-5/system-admin`)

That's the entire concept. Everything below is just the implementation details.

---

## How It Works Step By Step

### Step 1: Organization Is Created

When someone creates an organization (let's say org with ID 5), your `OrganizationService.addOrganization()` calls `KeycloakGroupService.createOrganizationGroup("5", "TechCorp")`.

This method does two things:
1. Creates the parent group `org-5` in Keycloak (this already existed before)
2. Creates one role subgroup inside it for every value of `OrgRole`

After this, Keycloak's group tree looks like:
```text
org-5/
    ├── system-admin
    ├── org-manager
    ├── hr-admin
    ├── project-manager
    ├── qa-engineer
    ├── safety-officer
    ├── site-engineer
    ├── store-keeper
    └── observation-producer
```

**File:** `KeycloakGroupService.java` → `createOrganizationGroup()` and `createDefaultRoleSubgroups()`

---

### Step 2: User Joins the Organization

When a user joins org 5 (via the employee join flow), `KeycloakGroupService.addUserToOrganization(keycloakId, "5")` is called. This adds the user to the `org-5` group.

This part is **unchanged** from before. It gives the user **membership** in the org.

**File:** `KeycloakGroupService.java` → `addUserToOrganization()`

---

### Step 3: User Is Assigned a Role

A person is given a role through Echno's role assignments (`AccessRoleAssignments`, behind the Roles
and Permissions screen), not through Keycloak. Only a machine login is placed in a role subgroup, by
an operator, together with the organization's own group: a role held without membership resolves no
tenant.

---

### Step 4: User Logs In and Gets a Token

When Ravi logs in, Keycloak creates a JWT (login token). Inside this token, there's a field called `groups` that lists all the Keycloak groups Ravi belongs to:

```json
{
  "sub": "ravi-keycloak-uuid",
  "preferred_username": "ravi",
  "groups": [
    "/org-5",
    "/org-5/system-admin"
  ]
}
```

The first entry (`/org-5`) means Ravi is a member of org 5.
The second entry (`/org-5/system-admin`) means Ravi has the system-admin role in org 5.

If Ravi was also a member of org 10 with no special role, his groups would look like:
```json
"groups": ["/org-5", "/org-5/system-admin", "/org-10"]
```

---

### Step 5: Spring Boot Reads the Token

Every time Ravi makes an API request, the JWT token is sent in the `Authorization` header. Your `JwtAuthConverter.java` reads this token and converts the `groups` into Spring Security **authorities** (think of authorities as permission labels that Spring can check).

Here's exactly how the conversion works:

```
JWT group value          →  What JwtAuthConverter does     →  Spring Authority
─────────────────────────────────────────────────────────────────────────────
"/org-5"                 →  Strip "/", no slash after ID   →  "ORG_MEMBER_5"
"/org-5/system-admin"    →  Strip "/", split at slash      →  "ORG_5_ROLE_system-admin"
"/org-10"                →  Strip "/", no slash after ID   →  "ORG_MEMBER_10"
```

The logic is simple:
- If the group path is just `org-{id}` (no slash after the ID) → it's a **membership** → becomes `ORG_MEMBER_{id}`
- If the group path is `org-{id}/{something}` (has a slash after the ID) → it's a **role** → becomes `ORG_{id}_ROLE_{something}`

**File:** `JwtAuthConverter.java` → `extractGroupAuthorities()`

---

### Step 6: Controller Checks the Authority

Now when Ravi tries to delete org 5, the controller checks:

```java
@DeleteMapping("{id}")
@PreAuthorize(
    "@orgSecurity.hasOrgRole(#id, 'system-admin') " +               // Is Ravi a system-admin of THIS org?
    "or (hasAuthority('organization:delete') and @orgSecurity.isMember(#id)) " +  // OR has global delete + is member?
    "or hasAuthority('organization:admin')"                          // OR is a global admin?
)
public ResponseEntity<ApiResponse> deleteOrganization(@PathVariable Long id) { ... }
```

When `id = 5`:
- `@orgSecurity.hasOrgRole(5, 'system-admin')` checks: does Ravi have the authority `ORG_5_ROLE_system-admin`? **YES** → Access granted.

When `id = 10`:
- `@orgSecurity.hasOrgRole(10, 'system-admin')` checks: does Ravi have `ORG_10_ROLE_system-admin`? **NO** (he's not a system-admin in org 10)
- Falls through to next check... and so on.

**File:** `OrganizationSecurityService.java` → `hasOrgRole()` and `hasAnyOrgRole()`

---

## The Files and What Each One Does

### 1. `OrgRole.java` — The List of Available Roles

**Path:** `src/main/java/org/tornotron/echno_backend/common/enums/OrgRole.java`

This is just an enum that lists what roles exist. Each role has a `groupName` which is the exact name of the Keycloak subgroup.

```java
SYSTEM_ADMIN("system-admin")       // Full control over the organization
ORG_MANAGER("org-manager")         // Manager standing only; no endpoint checks it
HR_ADMIN("hr-admin")               // Can manage HR features (leave, attendance)
PROJECT_MANAGER("project-manager") // Can manage projects within the org
QA_ENGINEER("qa-engineer")         // Quality inspections, checklists, quality NCRs
SAFETY_OFFICER("safety-officer")   // Safety inspections and safety NCRs
SITE_ENGINEER("site-engineer")     // Reads inspections, reports corrective action
STORE_KEEPER("store-keeper")       // Runs the store: receipts, issues, transfers, counts
OBSERVATION_PRODUCER("observation-producer") // A fleet or integration service account posting observations
```

The three inspection roles sit here rather than among the realm occupation roles because this is the
layer `@PreAuthorize` actually reads. The realm has a `site-engineer` and a `safety-officer`
occupation role as well, but occupation roles gate nothing in application code: they are a catalogue
for assignment, not an authority.

The enum also carries a second, smaller idea. `getManagerRoles()` names the four that count as
manager standing (`SYSTEM_ADMIN`, `ORG_MANAGER`, `HR_ADMIN`, `PROJECT_MANAGER`), and that set decides
who may be named the manager on a project invite code and who appears in the manager listings. The
inspection roles and `STORE_KEEPER` are deliberately outside it: a QA engineer signs off quality,
not headcount, and running a store is not managing people either.

That set is also the whole of what `ORG_MANAGER` does. No `@PreAuthorize` anywhere names
`'org-manager'`, and the web role picker does not offer it, so it can only be granted through the
API. It is not inert, though, and removing it would silently narrow `MANAGER_ROLES`.

#### What `store-keeper` grants

The Resources domain used to have nothing between plain organization membership and `system-admin`,
so letting somebody book a delivery meant making them an administrator of the whole organization.
`store-keeper` is the tier in between, and it is scoped to the work rather than to the domain: it
grants the storekeeper's own documents and the reads those forms need, and nothing else.

Writes it grants, ten endpoints in all:

| Document | Endpoints |
| --- | --- |
| Goods received note | `POST /grns/web`, `PATCH /grns/web` |
| Material issue | `POST /material-consumptions/web` |
| Site transfer | `POST /site-transfers/web`, `POST /site-transfers/web/{id}/receive`, `POST /site-transfers/web/{id}/cancel`, `PATCH /site-transfers/web/{id}/status` |
| Stock adjustment | `POST /stock-adjustments/web`, `PUT /stock-adjustments/web/{id}` |
| Reorder thresholds | `PUT /materials/web/{id}/location-thresholds/{storageLocationId}` |

The threshold write is the one catalogue-adjacent grant, decided on #650 and built for #746. It is
open to `store-keeper` and `project-manager` alongside `system-admin`: a threshold at a storage
location tunes one project's reorder point, and the low-stock sweep that reads it notifies the same
people who set it. Removing an override, which puts the material's global threshold back, stays with
`system-admin`.

The site-transfer status route is on that list as a signpost rather than as an authority: it refuses
every payload it is handed and answers by naming the receive and cancel routes, which is a more
useful reply than a 403 to somebody who holds both of those.

Reads it grants: the material catalogue and its stock figures, storage locations, the inventory
ledger, goods received notes, site transfers, material issues, indents and indent items, purchase
orders and their lines, and vendor identity and contacts. The reads are there because the forms
cannot be filled in without them, which is the failure mode this role exists to close: an endpoint
opened for a write while the lookup behind its form stays shut is the same 403 one screen earlier.

What it does not grant, and why:

- **No approval or rejection of a stock adjustment.** Approving is what posts the balance, and it is
  meant to be the second pair of eyes on a count somebody else took. `SelfApprovalPolicy` already
  refuses a caller approving the document they raised, but a role holding both halves would let two
  storekeepers wave each other's counts through, which is the same control gone. Approval stays with
  `system-admin` and `project-manager`.
- **No deletions anywhere**, including of a stock adjustment or a goods received note.
- **No catalogue, storage-location, vendor, purchase-order or indent writes**, the per-location
  threshold above excepted. Deciding what materials exist, who supplies them and what has been
  ordered is not the same job as recording what arrived.
- **No vendor financial reads.** The vendor summary, bank accounts, tax identifiers and payment terms
  are outside it; the storekeeper gets the vendor's name and contacts, which is what a delivery
  needs.

Two of these endpoints resolve the caller to an employee record: confirming and cancelling a site
transfer both read who did it from the session rather than the payload. A `store-keeper` account with
no employee row in the organization is refused there, with the role held.

**When would you change this file?**
- When you want to add a new role (e.g., `FINANCE_ADMIN("finance-admin")`)
- When you want to rename a role

---

#### What `observation-producer` grants

One write: `POST /api/v1/observations/intake`, the door through which a drone, a ground robot, a fixed
camera or a model posts a finding for a person to review. It is meant for a Keycloak service account
rather than a person. The identity path is the same as for anyone else: the fleet's or integration's
confidential client has service accounts enabled, its service-account user is placed in the
organization's `org-{id}` group and the `org-{id}/observation-producer` subgroup, and a
client-credentials token then carries both in `groups`, which `JwtAuthConverter` turns into
`ORG_MEMBER_{id}` and `ORG_{id}_ROLE_observation-producer` exactly as it does for a user's token. The
device itself is named in the payload (`sourceDeviceId`), so one service account per fleet is enough.
It grants no read of the inspections module and nothing else in the API: a device proposes, a person
reviews, and the review roles are the same four jobs that record an inspection by hand.


### 2. `JwtAuthConverter.java` — Reads the Token

**Path:** `src/main/java/org/tornotron/echno_backend/common/configuration/JwtAuthConverter.java`

This file runs automatically every time an API request comes in. It reads the JWT token and extracts all the user's authorities. The key method is `extractGroupAuthorities()`.

**When would you change this file?**
- Almost never. It's infrastructure. You'd only touch it if you change the naming format of authorities.

---

### 3. `KeycloakGroupService.java` — Talks to Keycloak

**Path:** `src/main/java/org/tornotron/echno_backend/common/identity/keycloak/KeycloakGroupService.java`

This is the service that makes API calls to Keycloak to manage groups and subgroups. It has these methods:

**Existing (unchanged purpose):**
| Method | What it does |
|--------|-------------|
| `createOrganizationGroup(orgId, name)` | Creates the org group AND its role subgroups |
| `addUserToOrganization(userId, orgId)` | Makes user a member of the org |
| `removeUserFromOrganization(userId, orgId)` | Removes user from the org |
| `deleteOrganizationGroup(orgId)` | Deletes the org group and all subgroups |
| `getUserOrganizations(userId)` | Lists all orgs a user belongs to |

**Role subgroup reads:**
| Method | What it does |
|--------|-------------|
| `roleSubgroupMembers(orgId)` | Who is in each role subgroup, for the one-time role import |
| `organizationGroupMembers(orgId)` | Who is in the organization's own group |

There is no method that writes a role subgroup. A person's roles are in Echno's role assignments.

**When would you change this file?**
- When the organization group or membership handling changes

---

### 4. `OrganizationSecurityService.java` — The Guard

**Path:** `src/main/java/org/tornotron/echno_backend/common/service/OrganizationSecurityService.java`

This is what you use in `@PreAuthorize` annotations. It checks if the currently logged-in user has the right authorities.

| Method | What it checks | Example usage |
|--------|---------------|---------------|
| `isMember(orgId)` | Is user a member of this org? | `@orgSecurity.isMember(#id)` |
| `isMemberOrAdmin(orgId)` | Is user a member OR global admin? | `@orgSecurity.isMemberOrAdmin(#id)` |
| `hasOrgRole(orgId, role)` | Does user have this specific role in this org? | `@orgSecurity.hasOrgRole(#id, 'system-admin')` |
| `hasAnyOrgRole(orgId, roles...)` | Does user have ANY of these roles in this org? | `@orgSecurity.hasAnyOrgRole(#id, 'system-admin', 'hr-admin')` |

**When would you change this file?**
- When you need a new kind of check (e.g., "is member AND has role")

---

## Common Scenarios (Copy-Paste Reference)

### Scenarios 1 to 4: Give, remove or list a person's roles

All of these go through Echno's role assignments (`AccessRoleAssignments`, `AccessRoleHolders`), never
through Keycloak. The first-organization bootstrap calls `EmployeeService.assignOrgRoleAsSystem` to
make the creator its System Admin.

### Scenario 5: Protect an endpoint — only system-admin of THIS org

```java
@GetMapping("/sensitive-data/{orgId}")
@PreAuthorize("@orgSecurity.hasOrgRole(#orgId, 'system-admin')")
public ResponseEntity<?> getSensitiveData(@PathVariable Long orgId) { ... }
```

### Scenario 6: Protect an endpoint — system-admin OR hr-admin of THIS org

```java
@PostMapping("/approve-leave/{orgId}")
@PreAuthorize("@orgSecurity.hasAnyOrgRole(#orgId, 'system-admin', 'hr-admin')")
public ResponseEntity<?> approveLeave(@PathVariable Long orgId) { ... }
```

### Scenario 7: Combine org-scoped role with existing global permissions

```java
// Org system-admin can do it, OR someone with global permission who is a member, OR global admin
@PreAuthorize(
    "@orgSecurity.hasOrgRole(#id, 'system-admin') " +
    "or (hasAuthority('organization:update') and @orgSecurity.isMember(#id)) " +
    "or hasAuthority('organization:admin')"
)
```

### Scenario 8: Add a new role type

1. Add to `OrgRole.java`:
   ```java
   FINANCE_ADMIN("finance-admin"),
   ```

2. For **new** organizations, the subgroup will be created automatically when the org is created.

3. For **existing** organizations, nothing to do for people: their roles live in Echno's role
   assignments. Only a machine login placed in the new role needs its subgroup, which an operator adds
   under that organization's group when placing the account.

4. Use it in controllers:
   ```java
   @PreAuthorize("@orgSecurity.hasOrgRole(#orgId, 'finance-admin')")
   ```

---

## How the Three Authorization Layers Work Together

Your app now has three layers of authorization that can be combined:

```
Layer 1: GLOBAL PERMISSIONS (from Keycloak resource/scope permissions via RPT token)
├── These apply everywhere, not scoped to any specific org
├── Examples: "organization:read", "employee:admin", "leave:approve"
├── Checked with: hasAuthority('organization:read')
└── Use for: platform-wide actions (like "can this user create organizations at all?")

Layer 2: ORG MEMBERSHIP (from Keycloak parent groups)
├── Tells you which org a user belongs to
├── Examples: ORG_MEMBER_5, ORG_MEMBER_10
├── Checked with: @orgSecurity.isMember(#orgId)
└── Use for: "is this user even part of this organization?"

Layer 3: ORG-SCOPED ROLES (from Keycloak subgroups) ← THIS IS THE NEW ONE
├── Tells you what a user can do WITHIN a specific org
├── Examples: ORG_5_ROLE_system-admin, ORG_10_ROLE_hr-admin
├── Checked with: @orgSecurity.hasOrgRole(#orgId, 'system-admin')
└── Use for: "is this user an admin of THIS specific organization?"
```

You can combine them in `@PreAuthorize` using `or` and `and`:

```java
// All three layers in one check:
@PreAuthorize(
    "@orgSecurity.hasOrgRole(#orgId, 'system-admin') " +           // Layer 3: org-scoped role
    "or (hasAuthority('employee:read') and @orgSecurity.isMember(#orgId)) " +  // Layer 1 + Layer 2
    "or hasAuthority('employee:admin')"                             // Layer 1: global permission
)
```

This reads as: "Allow if the user is a system-admin of THIS org, OR has global employee:read permission AND is a member of this org, OR is a global employee admin."

> **Layer 1 does not work in this realm, and new guards should not use it.** A bare
> `resource:scope` authority such as `employee:read` is minted in exactly one place,
> `JwtAuthConverter.extractPermissions`, which reads the `authorization` claim of an RPT.
> The realm defines no authorization scopes: `ensureDefaultResource` registers a Default
> Resource and never calls `setScopes`, and a permission carrying no scopes yields no
> authority. So `hasAuthority('thing:action')` is satisfied by nobody. ORed with nothing
> else it refuses every caller; ANDed onto a working check it refuses every caller too.
> Guard on layer 2 or layer 3 instead. Issues #641, #684, #710, #716 and #734 were the
> first repairs, and the mobile controllers carried the last of them until they were
> aligned with their `/web` twins. `PhantomAuthorityCensusTest` now fails the build on any
> new one.

---

## Mobile and Web Endpoints Use the Same Model

Most resources have two controllers over one service: the tenant API at
`/api/v1/<resource>` (the mobile apps, which send `X-Organization-Id`) and its twin at
`/api/v1/<resource>/web` (the web app). Both are authorized the same way, with layer 2 and
layer 3 checks through `@orgSecurity`. A mobile endpoint needs no Keycloak Authorization
Services permission, and no RPT scope, because it is a mobile endpoint.

The rules for a guard on either side:

- **Same operation, same expression.** A mobile endpoint carries the `@PreAuthorize` text
  of its `/web` twin, character for character. `MobileWebGuardParityTest` checks every pair
  that shares a handler name, verb and relative path, so a guard changed on one side and not
  the other fails the build.
- **No twin, closest operation.** A mobile endpoint with no exact twin (for example
  `PATCH /api/v1/project/batch`) takes the guard of the nearest equivalent operation on the
  same service, with a one-line comment saying which.
- **Shut is written as `denyAll()`.** An endpoint that must not be opened says so with
  `denyAll()` and a comment giving the reason, never with an authority nobody holds. The
  current ones are `POST /api/v1/employee` (picks its tenant from the body, removal tracked
  in #675), `PATCH /api/v1/organization/batch` (organization ids in the body, and
  `Organization` is the tenant root) and `GET /api/v1/organization/creator/{creatorId}` (a
  platform-admin listing no role grants).
- **Intentional differences are listed and tested.** A pair whose guards are meant to
  differ goes on the exception list in `MobileWebGuardParityTest` with its reason, which is
  the only place such a difference may live.
- **New mobile endpoints follow the same conventions.** The tenant comes from
  `X-Organization-Id` through `TenantFilter`, and the guard is an `@orgSecurity` check, so
  the access matrix can later replace both sides in one move.

---

## What Happens in the JWT Token

For a user who is a member of org 5 (as system-admin) and org 10 (no special role), the JWT looks like:

```json
{
  "sub": "abc-123-keycloak-uuid",
  "preferred_username": "ravi",
  "email": "ravi@example.com",

  "groups": [
    "/org-5",
    "/org-5/system-admin",
    "/org-10"
  ],

  "resource_access": {
    "echno-backend": {
      "roles": ["user"]
    }
  },

  "authorization": {
    "permissions": [
      { "rsname": "organization", "scopes": ["read", "create"] },
      { "rsname": "employee", "scopes": ["read"] }
    ]
  }
}
```

`JwtAuthConverter` processes this and produces these authorities:

```
From groups:
  ORG_MEMBER_5              (from /org-5)
  ORG_5_ROLE_system-admin   (from /org-5/system-admin)
  ORG_MEMBER_10             (from /org-10)

From resource_access:
  ROLE_user

From authorization.permissions:
  organization:read
  organization:create
  employee:read

From standard scopes:
  SCOPE_openid
  SCOPE_profile
```

All of these are available in `@PreAuthorize` for checking.

---

## Important Notes

1. **Role changes require re-login.** When you assign or remove a role, it takes effect on the user's **next login** (next JWT token). The current token won't change. This is standard JWT behavior.

2. **Deleting an org deletes all role subgroups.** When `deleteOrganizationGroup()` is called, Keycloak automatically removes all child subgroups. You don't need to clean them up manually.

3. **Removing membership clears the role subgroups.** `removeUserFromOrganization` takes the account out of the organization's group and every role subgroup beneath it, so a machine login or legacy account is never left holding a role without membership.

4. **The `OrgRole` enum is for type safety only.** It doesn't enforce anything in Keycloak. You could technically create a subgroup with any name in the Keycloak admin console and it would work. The enum just prevents typos in your Java code.

5. **An older organization may lack a newer role's subgroup.** Nothing creates it after the organization exists, and nothing needs to for a person. Recreating the organization is never the answer; an operator placing a machine login adds the one subgroup it needs.
