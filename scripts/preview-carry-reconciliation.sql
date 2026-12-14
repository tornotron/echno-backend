-- Read-only. Run on a staging snapshot in the service time zone and review with Anand.
-- Set cutoff to the intended expiry-effective-from date. NULL::date previews no cutoff.
-- Existing rows only. Debits for adjustments reduce available days, not carried days.
WITH config AS (SELECT current_date AS cutoff),
balances AS (
    SELECT b.*, coalesce(b.carry_forward_from_previous, 0)::decimal AS gross,
           CASE WHEN b.year < extract(year FROM current_date) THEN b.carry_forward_expiry_date
                ELSE (make_date(b.year::int, 1, 1) + p.carry_forward_expiry_months * interval '1 month')::date
           END AS expiry, p.carry_forward_limit AS cap, e.joining_date
    FROM leave_balance b JOIN leave_policy p ON p.id = b.leave_policy_id
    JOIN employee e ON e.id = b.employee_id
    WHERE b.year >= extract(year FROM current_date) - 1
), usage_totals AS (
    SELECT b.id, coalesce(sum(r.total_days::decimal), 0) AS used_days,
           coalesce(sum(r.total_days::decimal) FILTER (WHERE r.start_date < b.expiry), 0) AS consumed
    FROM balances b LEFT JOIN leave_request r ON r.employee_id = b.employee_id
      AND r.leave_policy_id = b.leave_policy_id AND r.status = 'APPROVED'
      AND extract(year FROM r.start_date) = b.year GROUP BY b.id
), ledger AS (
    SELECT leave_balance_id, sum(CASE WHEN transaction_type = 'ADJUSTMENT' AND days < 0
        THEN -days::decimal ELSE 0 END) AS debits,
        sum(CASE WHEN transaction_type = 'EXPIRY' THEN days::decimal ELSE 0 END) AS expiry_sum
    FROM leave_transaction WHERE transaction_type IN ('ADJUSTMENT', 'EXPIRY') GROUP BY leave_balance_id
), amounts AS (
    SELECT b.*, u.used_days, u.consumed, coalesce(l.debits,0) AS debits,
           coalesce(l.expiry_sum,0) AS expiry_sum,
           b.expiry <= current_date AND extract(year FROM b.expiry) = b.year
             AND (c.cutoff IS NULL OR b.expiry >= c.cutoff) AS due
    FROM balances b JOIN usage_totals u ON u.id = b.id CROSS JOIN config c
    LEFT JOIN ledger l ON l.leave_balance_id = b.id
), projected AS (
    SELECT b.*, CASE WHEN prev.id IS NULL OR b.joining_date IS NULL
                          OR extract(year FROM b.joining_date) >= b.year THEN b.gross
        ELSE round(least(b.cap::decimal, greatest(0, prev.gross + prev.accrued::decimal
          - prev.used_days - prev.debits
          - CASE WHEN prev.due THEN greatest(0, prev.gross - prev.consumed) ELSE 0 END)),2)
        END AS new_carry
    FROM amounts b LEFT JOIN amounts prev ON prev.employee_id = b.employee_id
      AND prev.leave_policy_id = b.leave_policy_id AND prev.year = b.year - 1
    WHERE b.year >= extract(year FROM current_date)
), result AS (
    SELECT id, opening_balance::decimal AS old_opening, gross, expiry_sum, new_carry,
           CASE WHEN due THEN least(new_carry, consumed) ELSE new_carry END AS new_opening
    FROM projected
)
SELECT id AS balance_id, old_opening, new_opening, new_opening - old_opening AS delta_days,
       new_carry - gross AS carry_delta, new_opening - new_carry - expiry_sum AS expiry_delta,
       old_opening - gross - expiry_sum AS existing_drift, count(*) OVER () AS affected_balances
FROM result WHERE new_opening <> old_opening OR new_carry <> gross OR old_opening <> gross + expiry_sum
ORDER BY delta_days, id;
