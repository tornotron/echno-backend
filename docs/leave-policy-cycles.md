# Leave cycles

Companies configure each policy independently. These examples reflect the discussion on #1120.
The calculation uses settings, never the spelling of a leave code.

| Policy | Accrual method | Carry limit | Carry expiry months | Start month |
| --- | --- | --- | --- | --- |
| Earned | MONTHLY | null (unlimited) | null | Company choice |
| Casual | MONTHLY | 0 | null | 12 |
| Unpaid | IN_FULL_ON_QUALIFYING, isPaid=false | 0 | null | 12 |

Every policy requires annualQuota. For monthly accrual, set accrualRatePerMonth or use the annual quota divided by twelve.
Set the unpaid annual quota explicitly. Thirty days is an example, not a default entitlement.
The earned quota caps each cycle’s new accrual only. The employee spends one available balance.
Encashment eligibility is a separate decision and does not limit carry.

Set leaveYearStartMonth on creation (1 to 12, January if omitted). The year parameter names
the ending year. December 2026 through November 2027 is 2027. Omit year for the active
cycle of each policy. A current summary uses the calendar year and each row gives its own ending year. Ledger month and year
still identify the actual calendar month. Submit separate requests across a cycle boundary.

Existing policies retain January and their configured limits. Newly seeded casual leave uses
December and zero carry. Do not change the start month of an active policy in place. Before
moving existing policies, review opening credits, pending requests, approvals and adjustments
with the company and plan a separate audited migration. Do not enable bulk repair on that basis.

## Deployment and recovery

Deploy cycle-aware readers and writers together before creating a non-January policy.
Pause policy creation and leave writes during recovery. Check for affected policies with
`SELECT id FROM leave_policy WHERE leave_year_start_month <> 1`. If any exist, keep
cycle-aware writers in service and roll forward. Disabling repair or reconciliation does
not change the year keys. The migration rollback refuses to drop the month while such
policies exist. Never deploy a calendar-only binary over those rows. Returning to calendar
years requires a separate reviewed conversion of requests, balances and linked transactions,
including a comparison of each employee's approved, held and available days against a backup.

## Before enabling carry reconciliation

Keep `echno.leave.carry-reconciliation.enabled=false` until the following checks are complete.

- Confirm each company’s limits and expiry settings with Anand. Check seeded SL, ML and PL
  in particular. With no limit or expiry, unused credit accumulates across cycles. A 182-day
  ML entitlement could therefore add another 182 days each year.
- For policies with expiry, confirm that carry is spent first, the expiry date is the first
  unavailable day, a spanning request counts in full by start date, and adjustment debits
  do not consume carry. Agree on the `expiry-effective-from` cutoff.
- Run `scripts/preview-carry-reconciliation.sql` on staging with that cutoff. Review flagged
  unfinished cycles and compare opening balances and ledger changes. Prior pending days
  reserve credit until rejection or withdrawal. Check backdated requests against days
  already spent or held in the following cycle.
