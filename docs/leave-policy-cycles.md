# Leave cycles

Companies configure each policy independently. These examples reflect the discussion on #1120.
The calculation uses settings, never the spelling of a leave code.

| Policy | Accrual method | Carry limit | Carry expiry months | Start month |
| --- | --- | --- | --- | --- |
| Earned | Company rate or annual quota | null (unlimited) | null | Company choice |
| Casual | MONTHLY | 0 | null | 12 |
| Unpaid | IN_FULL_ON_QUALIFYING, isPaid=false | 0 | null | 12 |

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
