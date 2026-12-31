# Earned Leave accrual by days worked, and encashment

Date: 31 Dec 2026. Builds on the default leave types change (#1258, changeset 163).

## Product rules (Anand, confirmed)

- Earned Leave accrual is a per-organization setting. Default: 0.5 day per 20 days worked.
- Encashment is a per-organization setting. Once the Earned Leave balance reaches a threshold
  (36 days by default), the employee can submit days for payment.
- These are defaults. Each organization can change them, and one that already configured its own
  Earned Leave keeps it.

## Settings

One `earned_leave_settings` row per organization:

| Field | Default | Meaning |
|---|---|---|
| `leave_policy_id` | the one active policy coded EL | which policy is the Earned Leave |
| `accrual_enabled` | on for a new organization | accrue that policy by days worked |
| `accrual_days` / `accrual_per_days_worked` | 0.5 / 20 | the rate |
| `encashment_enabled` | on | employees may ask to encash |
| `encashment_threshold` | 36 | balance needed before asking |
| `encashment_max_days_per_request` | none | cap on one request; none means up to the drawable balance |

Read with `GET /api/v1/earned-leave/web/settings` (anyone who reads leave), saved whole with
`PUT` (whoever holds `leave-policies:maintain`). Only a policy that accrues monthly can accrue by
days worked; a policy credited in full on qualifying cannot.

New organizations get the row from `LeavePolicyDefaultsSeeder`. Existing organizations get it from
changeset 165: accrual is turned on only where the EL policy is still the seeded one, untouched
(every configurable column checked as changeset 163 checks the other seeded types), so an
organization that configured its Earned Leave keeps its own accrual. For those organizations
days-worked accrual starts on the first day of the month after the deploy, in India time: the
month the deploy lands in keeps its monthly accrual, so no month is credited under both rules. Encashment is on everywhere
with the default threshold, and has no effect where no Earned Leave policy is linked.

## Days worked

Read from the attendance module, one figure per calendar date (an employee can have a row on more
than one project for the same date; the best row of the date counts):

- 1 for PRESENT, and for LATE, EARLY_CHECKOUT and OVERTIME. `AttendanceCalculationService` derives
  these three for a day that met the shift's minimum hours, so they are present days with a
  qualifier.
- 0.5 for HALF_DAY.
- 0 for ABSENT, LEAVE, WEEKLY_OFF, HOLIDAY and PENDING_REGULARIZATION.
- A row an approver REJECTED counts 0, and so does a PENDING row held for a punch outside the
  site's geofence (`requiresGeofenceApproval`) until it is approved. Other PENDING rows and APPROVED
  rows count, because most rows are never explicitly approved.
- A row rejected after its month was posted is not clawed back. HR corrects it with a balance
  adjustment.

## Accrual

- The period is the calendar month. A month is credited once it has closed.
- Days worked accumulate over the leave year. A month credits the whole blocks the year's days
  worked have reached that earlier months did not credit. Days short of a block carry into the next
  month of the same leave year and are dropped at year end. A credit is never negative, so lowering
  the rate mid-year takes nothing back.
- The policy's annual quota caps a year's accrual (15 for the default Earned Leave, which days
  worked at 0.5 per 20 cannot reach). A month credits at most the quota less the ACCRUAL already on
  that leave year's ledger, so the ledger never holds more than the balance shows.
- If an ACCRUAL row from the monthly rule already sits on the month being posted (for example from
  an instance still on the old code during a deploy), the posting nets it out: the month ends up
  holding the days-worked credit only.
- When accrual is turned on in the settings, the policy is stamped with the current month
  (`leave_policy.days_worked_accrual_from`). From that month the policy's own monthly accrual stops:
  `LeaveAccrualService` counts the months the job posted and neither posts nor estimates them.
  Months before the stamp keep their monthly accrual. Turning accrual off clears the stamp and the
  policy accrues by its own rule again from the current month.

### The job and its ledger

`EarnedLeaveAccrualJob` runs daily at 02:30 site time (`echno.leave.earned-accrual.cron`, switch
`echno.leave.earned-accrual.enabled`, on by default). For each organization with accrual on, and
each employee who acts for it and is eligible for the policy, it posts every closed month not yet
posted, from the latest of the stamp month, the joining month and the start of the previous leave
year.

Each month writes one `earned_leave_accrual` entry (days worked, the rate in force, days credited),
even when it credits nothing, and one ACCRUAL row on the leave ledger. The month is posted under the
balance row's write lock after checking for an entry, and the entry is unique on employee, policy,
year and month, so a rerun, or two replicas running at once, credits no month twice. Attendance
changed after a month is posted does not move it; HR corrects that with a balance adjustment, as
for monthly accrual.

`POST /accruals/run` runs the same pass for the caller's organization on demand
(`leave:adjust-balances`). `GET /accruals?employeeId=` lists an employee's months for the employee
and HR. The balance itself is the existing leave balance, so the employee and HR see it where they
see every other balance.

## Encashment

- `POST /encashments` records a request for N days. Refused when encashment is off, no Earned Leave
  is linked, N is not in half-day steps or is above the per-request cap, the available balance is
  below the threshold, N is more than the drawable balance (available less days held by pending
  leave requests), or the employee already has a pending request (409). A partial unique index
  enforces one pending request per employee; a concurrent second request that loses to it gets the
  same 409 and message.
- `POST /encashments/{id}/approve` and `/reject` need `leave:adjust-balances`, the grant the system
  admin and HR admin hold for balance adjustments, since approval changes a balance. Nobody decides
  their own request. Approval takes the days off the current balance as one ENCASHMENT ledger row,
  under the balance lock. It is refused with 409 if the balance has fallen below the threshold since
  the request (HR rejects it, and the employee can ask again later), and refused if the balance can
  no longer cover the days. A balance rebuild, and the year-end carry with reconciliation on, count
  ENCASHMENT rows as days used, so encashed days never carry into the next year.
- **An approval is not reversed in Echno.** If one was approved in error, HR corrects the balance
  with a manual adjustment.
- `POST /encashments/{id}/cancel` withdraws a pending request, for the employee or anyone who may
  change their leave.
- Lists: an employee's own requests, and the organization's queue filtered by status.

**Payment happens outside Echno.** Echno records the request and the decision only. Nothing posts
to payroll or the journal; finance pays from the approved request.

## Permissions

No new permission keys. The endpoints use the existing leave keys: `leave:read` and `leave:create`
guarded on the employee through `LeaveAccess` for an employee's own records,
`leave:read` across the organization for the queue, `leave:edit` for cancelling,
`leave:adjust-balances` for deciding and running the accrual, and `leave-policies:maintain` for
saving the settings.

## Schema (changeset 165)

`earned_leave_settings`, `earned_leave_accrual`, `leave_encashment` (UUID keys, organization
scoped), `leave_policy.days_worked_accrual_from`, and the backfill described above. Forward-only.

## Tests

- `EarnedLeaveAccrualRuleTest`: the days-worked rule and the block credit.
- `EarnedLeaveAccrualAndEncashmentIT` (CockroachDB): a rerun posts nothing; the job stays inside
  its organization and another organization's employee is not reachable; encashment below the
  threshold is refused; approval debits the balance through the ledger and survives a rebuild; a
  second pending request is refused; approval below the threshold is refused; a monthly accrual
  already on the month is netted out; a year's accrual stops at the quota; encashed days do not
  carry into the next year with carry reconciliation on; nobody decides their own request or
  cancels another's.
- `EarnedLeaveEndpointGuardTest`: every endpoint's guard, including the refusal of the
  balance-adjusting actions to anyone without `leave:adjust-balances`.
