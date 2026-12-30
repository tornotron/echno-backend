# One document numbering scheme

> The number format and the per-year counters described in the first part of this note were
> replaced on 30 Dec 2026. See "Format from 30 Dec 2026" at the end. The single allocator, the
> single upsert and the two transaction modes still stand.

Document numbers only (the printed `PREFIX-YEAR-NNNNNN` identifiers). Primary keys, and the move of
the remaining counted ids to UUIDs, are a separate piece of work and are not touched here.

## Problem

Two counters issued document numbers.

| | `DocumentNumberAllocator` | `EntryNumberGenerator` (removed) |
|---|---|---|
| Table | `document_number_sequence` | `document_sequence` |
| Allocation | one `INSERT ... ON CONFLICT DO UPDATE ... RETURNING` | JPA `SELECT ... FOR UPDATE`, then save |
| Transaction | the caller's | `REQUIRES_NEW` |
| First row for a scope | the upsert itself | find-or-insert, two concurrent first calls collide on the unique key and the loser fails (nothing retried it) |
| Year | calendar | Indian fiscal, labelled with the year it ends in |
| Families | TRF, PO, IND, GRN, LR | EXP, RCP, INV, PAY, JE, CINV, CPMT, INSP, NCR |

Both printed `PREFIX-YYYY-NNNNNN`, both were scoped per organization and per year, and each
document table already has a per-organization unique index on its number. The difference was in how
safely and where the next value was taken.

Out of scope: ordinals scoped to a parent record are not document numbers and stay as they are
(`RA-01`/`MB-01` per contract bill series, `R-007` per project risk, reinspection attempt per NCR or
defect). Payable numbers are entered by the user.

## Decision

`DocumentNumberAllocator` is the only allocator and `document_number_sequence` the only counter.
`EntryNumberGenerator`, `DocumentSequence` and `DocumentSequenceRepository` are deleted.

1. **Formats do not change.** Each `DocumentNumberType` carries its prefix and a `NumberingYear`
   (`CALENDAR` or `FISCAL`). The moved families keep `FISCAL`, labelled with the year the fiscal year
   ends in (`INV-2027-000012` for a December 2026 invoice), exactly as before; the procurement and
   leave families keep `CALENDAR`. A client sees no difference on any PDF or screen.
2. **Today is a site date.** The year label is computed from `LocalDate.now(@SiteClock)` (#1180), so
   the fiscal year turns over at 00:00 IST on 1 April and the calendar year at 00:00 IST on 1 January,
   whatever the JVM zone. The separate `echno.document-number.zone` property is removed; the site
   zone is `echno.site.zone` for everything.
3. **One allocation statement.** Every number comes from the same upsert on the row
   `(organization_id, document_type, sequence_year)`. The row is the point of conflict: a second
   writer waits on the first's write intent and increments what the first committed, and if
   CockroachDB has to push its timestamp past something it read it aborts with 40001 rather than
   commit a stale value. Two committed transactions cannot hold the same number. The per-org unique
   index on each number column stays as the backstop.
4. **Two transaction modes, one scheme.**
   - `allocate` / `allocateAbove` run in the caller's transaction: no gap on rollback, counter locked
     until the caller commits, and the caller restarts on 40001 through `TransactionRetryTemplate`
     (unchanged for TRF, PO, IND, GRN, LR).
   - `allocateInOwnTransaction` runs the same upsert in a `REQUIRES_NEW` transaction, commits it
     before returning and restarts it itself on 40001 (up to 8 attempts, jittered pause). The moved
     families use this. Their create flows were written against the old `REQUIRES_NEW` counter: none
     is wrapped in a retry, and some hold their transaction for a long time (journal posting inside
     an invoice approval, the compliance batch), so moving them into the caller's transaction would
     add new 40001s and long counter locks. A rolled-back create leaves a gap, as it did before.

## Migration (changeset 151)

Existing document numbers are never touched; only counters are written, and only upward.

- For each moved family, one statement seeds `document_number_sequence` from the highest
  `PREFIX-YYYY-NNNNNN` number per organization and year found in its table (year and sequence read
  from the number; sequence capped at 18 digits so a malformed row cannot fail the upgrade, and read
  through DECIMAL because CockroachDB parses a leading-zero text value as octal when cast straight to
  an integer).
- One statement folds in the old `document_sequence` counters as `next_value - 1`, so a number drawn
  and rolled back under the old counter is not issued again.
- `ON CONFLICT ... DO UPDATE SET last_allocated = greatest(...)`: re-runnable, and a counter the
  running application already advanced is left alone. On production Schreiner (few or no finance
  rows) it inserts a handful of rows or none; on the seeded stagings it seeds from the QA data.
- `document_sequence` is no longer written but is kept for one release so the rollback has somewhere
  to go. Drop it in a later changeset.

**Reseed.** The first version of 151 cast straight to INT8 and so failed on `000008` and read `000010`
as 8. It ran on the k8s staging, where the numbers happened to parse. 151 now carries that version's
checksum as a valid one, and `151-reseed-document-number-counters` re-runs the corrected table
statements, which only raise counters, to lift any counter left too low.

**Rollback.** `liquibase rollback` for 151 copies the moved families' counters back into
`document_sequence` as `last_allocated + 1`, keeping any higher value already there, then deletes
those families from `document_number_sequence`. Run it before deploying the previous image, so the
old code resumes above every number the new code issued.

**Deploy window.** On the k8s staging a rolling update can briefly run an old pod beside a new one.
An old pod still draws from `document_sequence`, so a number it issues in that window can repeat one
the new pod issued. The per-org unique index rejects the second insert, so the cost is one failed
request, never a duplicate document. The compose deployments (`.116` staging and production) stop the
old container before the new one starts, so they have no window.

## Tests

- `DocumentNumberAllocatorTest`: formats, fiscal rollover at 00:00 IST on 1 April and calendar
  rollover at 00:00 IST on 1 January with fixed clocks, own-transaction mode uses `REQUIRES_NEW`,
  restarts on 40001, gives up after its attempts, and does not retry other failures.
- `DocumentNumberAllocatorConcurrencyIT` (CockroachDB): concurrent allocation in the caller's
  transaction, and twelve concurrent callers each holding an outer transaction and drawing in their
  own, all receive exactly 1..N; a number drawn in its own transaction survives the caller's rollback.
- `SingleDocumentNumberingMigrationIT` (CockroachDB, statements read from the changelog): seeding from
  the table maximum and the old counter, an advanced counter kept, malformed and unowned rows ignored,
  no document number altered, rerun idempotent, first number after the upgrade, and the rollback.

## Open questions (answered 30 Dec 2026, see below)

- Should finance documents (invoices in particular) be gap-free within a fiscal year? Indian GST
  invoices need consecutive serial numbers per fiscal year. Today, as before this change, a rolled
  back invoice create leaves a gap. Moving `INV`/`CINV` to the caller's transaction closes that, at the
  cost of wrapping those flows in a retry.
- Should procurement and leave numbers move to the fiscal year too, so every document follows one
  year? It would change the year printed on new TRF/PO/IND/GRN/LR numbers from January to March.
- Should the prefix be configurable per organization (for example a client code in front)?

## Format from 30 Dec 2026

Product decisions (Anand, 30 Dec 2026), which answer the open questions above.

**Shape.** `<org prefix>-<code>-<sequence>/<year>`, or `<org prefix>-<code>-<sequence>/<MM>/<year>`
when the organization includes the month: `SCH-PO-0042/2027`, `SCH-PO-0042/03/2027`. The sequence
is padded to four digits and grows past them. The year and month are those of the document date
(invoice date, payment date, entry date, expense or receipt date, construction invoice issue date,
site transfer issue date, GRN received date, the last two read on the site clock); families with no
date of their own on create (purchase orders, indents, leave, inspections, NCRs) use today's site
date.

**Date edits.** A number is never reissued, so an edit may not move a numbered document's date out of
the period its number carries: out of the year, or out of the month when the number prints one. The
edit is refused with a message naming the number, and the way out is to cancel and raise a new
document. This applies to the dated families that can be edited (construction invoices, construction
payments, receipts, expenses, and GRNs, whose received date is judged on the site clock). Numbers in the earlier shape are not checked.

**Running counters.** One counter per organization and document type in `document_counter`, with no
year in its key, so nothing restarts on 1 January or 1 April and the calendar versus fiscal split is
gone. The year in the number is a label. `document_number_sequence` is no longer written and is kept
for one release so a rollback has somewhere to resume from.

**Organization prefix.** 2 to 5 uppercase letters or digits, on the organization row with the
include-month flag. Default: three letters from the first meaningful word of the name (`Schreiner
Interiors` gives `SCH`), avoiding a prefix another organization already uses where the name allows,
and skipping a short list of unfortunate triples; collisions across organizations are allowed, since a
number only has to be unique within its organization. Set by the org admin through
`GET/PUT /api/v1/organization/web/{id}/document-numbering` (`org-admin:read`/`edit`). Organizations
from before this change, or created by a path that sets none, get their default stored by whichever
comes first: their first document number (in the same transaction) or a startup backfill. Both call
`DocumentNumberAllocator.storeDefaultPrefix`, which fills only a null, so they cannot disagree. A change
applies to the next number only.

**GST tax documents.** GST caps an invoice number at 16 characters. Invoices use
`<prefix>/<series><sequence>/<year>`: `SCH/0123/2027` for AR invoices, `SCH/C0123/2027` for
outward construction invoices, sales and service (their counter is separate, so the `C` keeps the
two series from printing the same number). The month is never included. Past a sequence of 9999 under a five-character prefix the
year is written with two digits; a number that still cannot fit (a sequence of a million under a
long prefix) is refused rather than issued. `DocumentNumberFormatTest` holds every GST type to 16
characters.

**Bills we record.** Purchase and expense construction invoices are other parties' invoices entered in
our books, not our outward GST series. They take the standard shape under their own series and
counters: `SCH-PB-0001/2027` (purchase bills) and `SCH-EB-0001/2027` (expense bills). Since a type
change would move a number between series, a construction invoice in the current shape may change
type only within its series (sales and service, or neither).

**Receivable records of construction invoices.** Approving a sales or service construction invoice
raises an AR invoice that carries its receivable. The construction invoice is the tax invoice the
customer receives; the AR invoice is only its receivable record. It is numbered in a series of its own,
`LINKED_RECEIVABLE`, standard shape `SCH-AR-0001/2027`, gap-free in the approval's transaction, so the
`INVOICE` series holds genuine customer invoices only and stays gap-free. The invoice floor reads the
GST and earlier shapes only, which still includes the records raised before this series existed: they
keep the `INVOICE` numbers they were given (some may already be printed), and none of those numbers is
issued again. The family was added after changeset 160 and needs no seed, since its first number was
drawn after the counter table existed; the start-up reconcile raises its counter like the others.

**Migration (changeset 160).** Adds the two organization columns and `document_counter`, then seeds
each counter from the highest number already issued for that organization and type in any year: the
per-year counters, the old-shape numbers in each table, read as in 151, and numbers already in the
current shapes (present after a rollback and a second deploy). The outward construction invoice
series starts above every earlier CINV number; the bill series above the earlier CINV numbers of their
own type. Existing documents keep their numbers.

**Rollback.** `liquibase rollback` for 160 hands every running counter back to
`document_number_sequence` for the label year the previous image is about to use (calendar or
fiscal, on the site clock) and the year after it, in case the previous image starts once the year has
turned, raised to at least what the new scheme issued, with the two bill series
folded into the construction invoice counter. The previous image then resumes above everything
issued. Run it before deploying the previous image.

**Start-up reconcile.** The seed's per-table statements run again on every start
(`DocumentCounterReconcile`), upward only, after Liquibase and before the web server opens its port,
so no request draws a number before it finishes. Each statement has its own transaction and its own
error handling, so one failing statement leaves the other counters reconciled. The statement reading
`document_number_sequence` can be dropped from the reconcile when that table goes. This covers numbers the previous image issued after the
migration ran: during a rolling update, or after an image-only rollback and a redeploy. It cannot
close the window in which the previous image is still drawing after the reconcile has run; that
window ends with the rollout, and in it the two images print different shapes, so no two printed
numbers are equal.

**Gap-free invoices.** Decided 30 Dec 2026 (Anand; accounting confirmed GST needs the numbers plus a
count of cancelled ones). The two GST invoice series, `INVOICE` and `CONSTRUCTION_INVOICE` (sales and
service), draw in the creating transaction (`CALLERS_TRANSACTION`). The counter upsert's write lock is
held until that transaction commits, and a create that fails rolls the increment back, so the series
has no holes. A concurrent create can abort with a serialization failure, so each path that draws an
invoice number runs whole inside `TransactionRetryTemplate`: `InvoiceService.createDraft`,
`ConstructionInvoiceService.create`, and `submit` and `approve`, which raise the AR invoice for a sales
or service invoice. A retry starts the business transaction over; one that keeps colliding ends as a
409 the user can retry, never a 500. The number is drawn after every check that can refuse the
invoice, just before the row is saved, so the lock is short. On approval the lock also covers the AR
invoice's journal posting, which is database work only (no outbound call). Different organizations
never contend.

While it holds the invoice counter, an approval must not ask the connection pool for a second
connection. A journal entry number is drawn in a transaction of its own, which needs one, so with as
many concurrent approvals as the pool has connections, the waiters would hold them all and the one
holding the counter could never get its second. So `approve`, and a `submit` that approves at once,
first read the invoice in a short transaction (refusing an approval that cannot go ahead), then draw
the journal entry number with no transaction open, and only then start the approval transaction,
which posts the entry under that number (`JournalPostingService.postInternal` and
`InvoiceService.issue` take a number drawn beforehand). Each approval uses one connection at a time.
A number drawn for a date the invoice no longer has (re-dated in between) is left unused, a gap the
journal series allows, and the entry is numbered inside, still before the invoice counter is taken.

The two invoice series also draw with a floor (`allocateAbove`): never at or below the highest
sequence the organization already holds in that series, in either shape. A counter left behind the
issued numbers (a partial restore, a start-up reconcile statement that failed and was only logged)
would otherwise collide with a taken number on every create, and with the increment rolled back each
time it could never move past it. With the floor it moves past on the next create. While the counter
is level with the numbers, as it always is in normal running, the floor changes nothing.

One ordering to keep in mind: a draw in the caller's transaction that has to store the organization's
default prefix leaves the organization row locked until commit, and a number drawn later in that same
transaction in a transaction of its own (a journal entry) reads that row and would wait on its own
caller. No flow reaches it today, because every organization gets its prefix from the start-up
backfill or from its first numbered document, which commits in a request of its own. Giving new
organizations their prefix when they are created would close it for good.

An issued invoice is never deleted: it is cancelled and keeps its number, so the series stays
continuous and the cancelled ones can be counted. Every other document type (purchase and expense
bills, payments, journal entries, inspections and so on) is drawn as before and may have gaps.

**Documents-issued summary.** `GET /api/v1/finance/reports/web/documents-issued?fromDate&toDate`
(`finance:read`) gives what GSTR-1 Table 13 asks for: for each outward series (customer invoices,
and construction sales and service invoices), the first and last number dated in the range, the
count, the cancelled count and the net issued. Each number shape is its own row, so first and last
never span two shapes: the current shape per organization prefix, and the earlier `INV-2026-000012`
and `CINV-2026-000004` numbers per year label, since those counters restarted each year. Drafts already
hold their number in the series and are counted, with their own count beside it. Purchase and expense bills
are other parties' invoices and are left out; there are no credit or debit notes. The sales or service
construction invoice is the tax invoice the customer receives; the AR invoice its approval raises
(`construction_invoices.ar_invoice_id`) is only its receivable record, so it is left out of the
customer invoice counts and reported as `excludedLinkedCount` (decided 31 Dec 2026). Records numbered
`SCH-AR-…` get a row of their own with nothing counted. Records raised before that series existed
took numbers in the invoice series, so a range from then can show gaps in it where they sit, and
the excluded count explains them.
