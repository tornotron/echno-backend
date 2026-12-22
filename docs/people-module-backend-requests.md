
## Fixes in existing code

- **Security:** in `assignOrgRole`, an HR admin can grant `system-admin`, even to themselves. It
  should check which roles the caller may grant, block self-grants, and always keep one
  system-admin.
- **Two sources for "on leave":** `EmployeeStatus.onLeave` is never set; approved leave is only
  written to `leave_calendar`. Pick one.
- **Absent days are never recorded:** `autoMarkAbsentAfterHours` has no job behind it, and
  `markLeave` is never called.
- **Bad status filter:** an invalid `status` on `/employee/web/paginated` throws an error; it should
  return a 400.
- **Please check:** leave policy attachment rules (`requiresAttachment` /
  `attachmentRequiredAfterDays`) are stored but don't seem to be enforced.

## New dashboard endpoint

`GET /api/v1/people/dashboard?date=` (plus a `/web` twin)

- **Access:** any org member can call it. A section the caller's role can't see returns
  `{"access":"DENIED"}`.
- **Sections:**
  - Headcount and on leave
  - On site
  - Attendance: %, present/expected, vs last week, 5-day trend
  - Workforce mix
  - Groups
  - Pending leave approvals
- **Present** means "has a `MORNING_CLOCK_IN` today", not `status == PRESENT`, because records stay
  `PENDING_REGULARIZATION` during the day. Count each person once across projects.
- **Indexes:** `attendance (organization_id, attendance_date)` and
  `employee (organization_id, status)`. A short Redis cache.

## New features

- **Employee groups:** `employee_group` and `employee_group_member` tables, plus CRUD and member
  endpoints. No permissions on groups.
- **Workforce category** (Site / Office / Contractors / Others): a column on `employee`, or derived
  from groups.
- **Optional:** an `attendance_daily_snapshot` nightly job and `employee.exit_date`. Without them,
  past figures can't be rebuilt.

## Small additions

- Leave requests org list: `status` and `from`/`to` filters.
- Employee paginated list: `groupId`, `category` and `managerId` filters.
- Leave on-leave count: open it to project-managers, if we agree.
- Optional: `GET /employee/me`.

## Later

- Contracts, Training and Workforce Reports need a backend design from scratch.
- Add Employee works through invite codes for now. Direct creation needs
  `feat/bulk-employee-creation` merged (it's still unmerged) and a single-employee endpoint.

## Decisions needed

- **Groups:** what is a group, and can one employee be in more than one?
- **Category:** its own field, or derived from groups?
- **Labour:** does it count in the headcount?
- **Headcount:** which employee statuses count?
- **On Site vs Present:** how are they defined?
- **Attendance %:** do pending or half days count, and what's the denominator?
- **"vs last week":** the same weekday or a 7-day average? Is a snapshot table OK?
- **Project managers:** do they see the dashboard figures, org-wide or only for their projects?

