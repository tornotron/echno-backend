-- Run read-only on a staging snapshot in the backend's time zone before enabling
-- echno.leave.repair-current-year-accruals. Review negative deltas with Anand.
-- Compares the same monthly rebuild with repair OFF and ON. No carry, requests
-- or adjustments change between the two runs. Amounts are days, after quota.
-- Repair recomputes every closed month using the current rate and surviving attendance.
-- Compare the rounded target and posted totals, retaining sub-cent ledger precision.
-- Rounding the signed difference would reverse an exact half-cent repair on the next run.
WITH months AS (
    SELECT b.id, b.employee_id, b.year, m,
           make_date(b.year::int, m::int, 1) AS first_day,
           p.annual_quota::decimal AS quota,
           CASE WHEN p.accrual_rate_per_month > 0 THEN p.accrual_rate_per_month::decimal
                ELSE greatest(0, p.annual_quota::decimal) / 12 END AS rate
    FROM leave_balance b
    JOIN leave_policy p ON p.id = b.leave_policy_id
    JOIN employee e ON e.id = b.employee_id
    CROSS JOIN generate_series(1, extract(month FROM current_date)::int) AS g(m)
    WHERE b.year = extract(year FROM current_date) AND p.accrual_method = 'MONTHLY'
      AND (e.joining_date IS NULL OR extract(year FROM e.joining_date) <> b.year
           OR m >= extract(month FROM e.joining_date))
), ledger AS (
    SELECT x.*, sum(t.days::decimal) AS posted
    FROM months x LEFT JOIN leave_transaction t ON t.leave_balance_id = x.id
        AND t.reference_month = x.m AND t.reference_year = x.year AND t.transaction_type = 'ACCRUAL'
    GROUP BY x.id, x.employee_id, x.year, x.m, x.first_day, x.quota, x.rate
), working_days AS (
    SELECT first_day, count(*) AS weekdays
    FROM (SELECT DISTINCT first_day FROM months) d CROSS JOIN generate_series(0,30) AS g(n)
    WHERE first_day + n::int < first_day + interval '1 month'
      AND extract(isodow FROM first_day + n::int) <= 5
    GROUP BY first_day
), credits AS (
    SELECT l.id, l.quota, l.posted,
           l.m < extract(month FROM current_date) AND l.posted IS NOT NULL AS repair,
           CASE WHEN count(*) FILTER (WHERE a.status <> 'ABSENT') = 0 THEN l.rate
               ELSE l.rate * sum(CASE WHEN a.status IN ('PRESENT','LATE') THEN 1
                             WHEN a.status = 'HALF_DAY' THEN 0.5 ELSE 0 END) / w.weekdays END AS expected
    FROM ledger l JOIN working_days w ON w.first_day = l.first_day
    LEFT JOIN attendance a ON a.employee_id = l.employee_id
        AND a.attendance_date >= l.first_day AND a.attendance_date < l.first_day + interval '1 month'
    GROUP BY l.id, l.quota, l.posted, l.m, l.first_day, l.rate, w.weekdays
), totals AS (
    SELECT id, round(least(quota, sum(coalesce(posted, expected))), 2) AS repair_off,
           round(least(quota, sum(CASE WHEN repair THEN posted + round(expected, 2) - round(posted, 2)
                                       ELSE coalesce(posted, expected) END)), 2) AS repair_on
    FROM credits GROUP BY id, quota
)
SELECT id AS balance_id, repair_off, repair_on, repair_on - repair_off AS delta_days,
       count(*) OVER () AS affected_balances
FROM totals WHERE repair_on <> repair_off ORDER BY delta_days, id;
