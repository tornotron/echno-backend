-- Read-only. Run on a staging snapshot in the service time zone and review with Anand.
-- Set cutoff to the intended expiry-effective-from date. NULL::date previews no cutoff.
-- Existing rows only. Debits for adjustments reduce available days, not carried days.
WITH config AS (SELECT current_date AS cutoff),
cycles AS (
    SELECT b.*, round(coalesce(b.carry_forward_from_previous, 0)::decimal, 2) AS gross,
           make_date(b.year::int - CASE WHEN p.leave_year_start_month > 1 THEN 1 ELSE 0 END,
                     p.leave_year_start_month::int, 1) AS starts,
           p.accrual_method, p.carry_forward_expiry_months AS months, p.carry_forward_limit AS cap, e.joining_date
    FROM leave_balance b JOIN leave_policy p ON p.id = b.leave_policy_id
    JOIN employee e ON e.id = b.employee_id
), balances AS (
    SELECT cycles.*, lag(year) OVER (PARTITION BY employee_id, leave_policy_id ORDER BY year) AS prior_year,
           CASE WHEN months BETWEEN 0 AND 11
           THEN (starts + months * interval '1 month')::date END AS expiry
    FROM cycles
), usage_totals AS (
    SELECT b.id, coalesce(sum(r.total_days::decimal), 0) AS used_days,
           coalesce(sum(r.total_days::decimal) FILTER (WHERE r.status = 'APPROVED' AND r.start_date < b.expiry), 0) AS consumed,
           coalesce(sum(r.total_days::decimal) FILTER (WHERE r.start_date < b.expiry), 0) AS committed
    FROM balances b LEFT JOIN leave_request r ON r.employee_id = b.employee_id
      AND r.leave_policy_id = b.leave_policy_id AND r.status IN ('APPROVED', 'PENDING_APPROVAL')
      AND r.start_date >= b.starts AND r.start_date < b.starts + interval '1 year' GROUP BY b.id
), ledger AS (
    SELECT leave_balance_id, sum(CASE WHEN transaction_type = 'ADJUSTMENT' AND days < 0
        THEN -days::decimal ELSE 0 END) AS debits,
        sum(CASE WHEN transaction_type = 'EXPIRY' THEN days::decimal ELSE 0 END) AS expiry_sum
    FROM leave_transaction WHERE transaction_type IN ('ADJUSTMENT', 'EXPIRY') GROUP BY leave_balance_id
), amounts AS (
    SELECT b.*, u.used_days, u.consumed, u.committed, coalesce(l.debits,0) AS debits,
           coalesce(l.expiry_sum,0) AS expiry_sum,
           b.expiry <= current_date
             AND (c.cutoff IS NULL OR b.expiry >= c.cutoff) AS due
    FROM balances b JOIN usage_totals u ON u.id = b.id CROSS JOIN config c
    LEFT JOIN ledger l ON l.leave_balance_id = b.id
), projected AS (
    SELECT b.*, prev.id AS predecessor_id,
           prev.id IS NOT NULL AND (prev.last_calculated_at IS NULL
              OR prev.last_calculated_at < prev.starts + interval '1 year')
              AS requires_close,
           CASE WHEN b.cap <= 0 THEN 0 WHEN prev.id IS NULL OR b.joining_date IS NULL
                          OR b.joining_date >= b.starts THEN b.gross
        ELSE round(least(floor(round(b.cap::decimal, 2) * 2) / 2, greatest(0, prev.gross + prev.accrued::decimal
          - prev.used_days - prev.debits
          - CASE WHEN prev.due THEN greatest(0, prev.gross - prev.committed) ELSE 0 END)),2)
        END AS new_carry
    FROM amounts b LEFT JOIN amounts prev ON prev.employee_id = b.employee_id
      AND prev.leave_policy_id = b.leave_policy_id AND prev.year = b.prior_year
      AND (prev.year = b.year - 1 OR (b.cap IS NULL AND b.months IS NULL
           AND b.joining_date < prev.starts + interval '1 year'))
    WHERE b.starts + interval '1 year' > current_date
), result AS (
    SELECT id, predecessor_id, requires_close, opening_balance::decimal AS old_opening, gross, expiry_sum, new_carry,
           CASE WHEN due THEN least(new_carry, consumed) ELSE new_carry END AS new_opening
    FROM projected
)
-- Flagged deltas are provisional. Close these predecessors on the staging copy and rerun.
SELECT id AS balance_id, predecessor_id, requires_close, old_opening, new_opening, new_opening - old_opening AS delta_days,
       new_carry - gross AS carry_delta, new_opening - new_carry - expiry_sum AS expiry_delta,
       old_opening - gross - expiry_sum AS existing_drift, count(*) OVER () AS affected_balances
FROM result WHERE requires_close OR new_opening <> old_opening OR new_carry <> gross OR old_opening <> gross + expiry_sum
ORDER BY delta_days, id;
