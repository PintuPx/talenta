# Accounting rules

Every financial number in the app comes from one Kotlin file,
[`FinanceRules.kt`](../core/domain/src/main/java/com/homebudget/app/domain/finance/FinanceRules.kt).
The dashboard, transaction list and accounts screen all call it, and future reports must too. No screen
does its own money arithmetic.

## Money representation

- Amounts are stored as `Long` **hundredths** of the selected currency (paise for INR). Floating point is
  never used for stored values or arithmetic. (`Float` appears only as a 0–1 fraction that sizes progress
  bars.)
- Input is parsed with `BigDecimal` (`AmountParser`). More than 2 decimal places is rejected (0 for JPY).
  The maximum single amount is 1,000,000,000,000.00, which keeps sums far below `Long` overflow.
- The scale is fixed at 100 for every supported currency, so changing the display currency never
  rescales stored data. Changing the currency does **not** convert amounts: it only changes how they're
  displayed.
- **One currency per app (owner, 2026-12-03).** Every amount in the app, in both spaces and in a family
  household, is in the one selected currency, so totals can never mix currencies. Entries and accounts
  carry no currency of their own, and there is no exchange-rate conversion. Supporting several currencies
  would need a currency on accounts and entries (a schema change and a backup format bump) and a rule for
  totals across currencies; it is not planned (see [DECISIONS.md](DECISIONS.md)).
- INR is formatted with Indian grouping (₹1,23,45,678.90). Other currencies use the device locale.

## Transaction types

A transaction's `amount` is always **> 0**. The direction comes from the type, never from a sign.

| Type | Effect on its account(s) | Counted as |
|---|---|---|
| `INCOME` | +amount to `accountId` | Income |
| `EXPENSE` | −amount from `accountId` | Expense (gross) |
| `EXPENSE` with `isRefund = true` | +amount to `accountId` | Reduces expense (refund) |
| `TRANSFER` | −amount from `accountId`, +amount to `toAccountId` | **Nothing**: never income or expense |

**Three top-level types (owner, 2026-12-06):** Income, Expense and Transfer are the only top-level
transaction types. A new money feature is a kind of one of them (as a refund is a kind of expense, and money
lent is a transfer to a Lent account), never a fourth type. Changing what a type means or how a kind is
counted needs this file updated first.

A transfer is **one row** that holds both sides (`accountId` → `toAccountId`), so its two sides can never
get out of step. The repository enforces these rules before every write:

- The account exists, and the category exists and matches the type (INCOME ↔ income category,
  EXPENSE ↔ expense category).
- A transfer has a different destination account and no category or refund flag.
- An income can't be a refund.

## Investment accounts

- Add or withdraw investment money with a `TRANSFER`. Transfers between investment accounts do not
  count as new contributions; transfers to investments from other account types are shown as
  invested for the selected report period. No transfer is income or expense.
- A saved current-value record is a valuation, not a transaction. The latest record sets that
  investment account's balance in account and total-balance displays, as of the day it was recorded
  (that day in the app's time zone): balance = latest value + the effect of every transaction on the
  account dated **after** that day. Transfers dated on the record's day are already inside the value;
  transfers dated later are not hidden by it.
- Gain or loss is the balance above (value plus later transfers) minus the account's ledger balance
  (opening balance plus recorded transfers in, minus out). Valuations never change income, expenses,
  refunds, budgets or category spending.

## Gift cards, reloadable cards, vouchers and reward points

- **Gift cards and reloadable cards** are accounts that hold money (`GIFT_CARD`, `RELOADABLE_CARD`). Their
  balances count in totals like other accounts, by the formulas below. They are the only accounts with an expiry
  date.
- **Vouchers and reward points** are records only. They are never part of a balance, a total, income or expense.
- **Reloads.** A reload from one of your accounts is a transfer into the card: neither income nor expense. A reload
  from outside is income on the card, in the income category you choose.
- **Scheduled reloads.** A repeating reload is due from its bill date until it is recorded or skipped. It is recorded
  once for its cycle. Another reload in the meantime is an ordinary entry and doesn't settle the scheduled one. While
  a reload waits for approval it counts nowhere and stays due; after a rejection the same cycle can be sent again.
- **Expired cards** keep counting in totals until they are archived.
- **Group balance and Total balance.** The amount beside a group on Accounts adds up all its active accounts. Total
  balance adds up only active accounts with **Include in total balance** on, so the two can differ.
- **Default account.** A gift or reloadable card is never the default account and is never filled in by the app. You
  can choose one for an entry yourself.

## Formulas

| Quantity | Formula |
|---|---|
| Account balance | `openingBalance + Σ income − Σ expenses + Σ refunds − Σ transfers out + Σ transfers in` (all dates); for an investment account with a saved valuation, use its latest current value plus or minus the entries dated after it |
| Total balance | Σ balances of accounts that are **not archived** and have **Include in total** on |
| Income (period) | Σ `INCOME` amounts in the period |
| Gross expense (period) | Σ non-refund `EXPENSE` amounts in the period |
| Refunds (period) | Σ refund `EXPENSE` amounts in the period |
| Net expense (period) | Gross expense − refunds (shown as "Expenses") |
| Net savings (period) | Income − net expense (can be negative) |
| Category spending | Σ expenses − Σ refunds for that category; categories ≤ 0 are left out of the breakdown. On the dashboard, a group's spending is rolled up into its main group (Vegetables → Groceries). |
| Budget used | Net expense in the budget's month (for the category including its groups, or all categories for the overall budget), floored at 0 |
| Budget remaining | Limit − used (negative = overspent) |
| Suggested budget | Net expense of each of the last 6 complete months before the current one (months with 0 ignored). 1-2 months: average, rounded half up. 3+ months: median (even count: average of the two middle values, rounded half up). Then rounded **up** to a multiple of 100 currency units. Integer math only; none when there is no history. Shown as "estimated" and never saved until the user accepts it. |
| Wallet level | `remaining = limit − spent`. Over (spent > limit), Empty (remaining = 0), Full (> 75% left), Three quarters (> 50%), Half (> 25%), otherwise Low. |

## Missing income

Recording income is optional (owner, 2026-12-06). A period with no `INCOME` entry means income was **not
recorded**, not that it was zero:

- Totals keep the formulas above (income sums to 0, net savings = −net expense); stored data and CSV export
  are unchanged.
- Screens must not present that as certain: no "Overspent", negative savings or savings rate for such a
  period; they say "No income recorded" and show what was spent, and Home leaves its income section out. Forecasts don't show expected savings
  without recorded income.
- "Income recorded" is decided by the count of income entries in the period, space and filter shown, never
  by the sum. Partial income can't be detected; a period with any income shows its figures.
- Planned in 0.7.0 (FEATURES "say No income recorded instead of showing a loss"; owner, 2026-12-25). Until then, the Dashboard, Reports
  and Month close show "Overspent" for a period with expenses and no income.

Periods are half-open: `[start, endExclusive)`. A month runs from 00:00 on day 1 up to, but not
including, 00:00 on the first day of the next month.

## Specific cases

- **Opening balance** sets an account's starting point. It isn't income, so it never shows up in monthly
  totals. For credit cards the user enters the amount owed, and it's stored as a negative opening
  balance.
- **Credit cards**: a purchase made with the card is an `EXPENSE` on the card account, which makes its
  balance more negative (more owed). Paying the card bill from a bank account is a `TRANSFER`
  bank → card. The expense is counted **once**, on the purchase date, and the payment is never counted
  as an expense. The add-transaction screen says this explicitly when the destination is a credit card.
- **Credit card due date** (0.5.0; owner, 2026-12-17): a card with a billing cycle (statement day 1-31, payment
  due 0-60 days after the statement) shows the next payment due date: the **earliest** statement date plus the
  due days that is on or after today, looking at the statements of the four previous months, this month and the
  next month (`FinanceRules.nextDueDate`). A statement day beyond the month's length uses the month's last day
  (31 in February is 28 or 29). A due date equal to today is not yet passed. An earlier statement's due date is
  never skipped because a later statement exists. A card without a cycle has no date. No statements are stored: the statement figures below are derived from the ledger,
  so the date is a forecast from the cycle; a payment does not move it. "Owed" is the card's balance when it
  is negative (`cardOwed` = max(0, −balance)); a card in credit owes 0.
- **Card statement figures** (0.6.0; derived, never stored; `FinanceRules.cardStatementFigures`). **Statement balance** =
  what was owed at the end of the last statement day. **Paid so far** = transfers into the card dated after that day;
  refunds and cashback are not payments. **Left to pay** = max(0, Statement balance − Paid so far): a refund after the
  statement day lowers Owed now, not Left to pay. **Cycle spending** = the purchases of the closed cycle less their
  refunds. The figures are unavailable for a card without a billing cycle and for a statement before its balance date.
  The payment type **Statement due** suggests the smaller of Left to pay and Owed now, **Full outstanding** suggests
  Owed now. A repeating Variable payment is worked out again when it is raised; its estimate is used only when the
  statement figures are unavailable. A Fixed payment keeps its amount.
- **Refunds** use the original expense category with "This is a refund" on. They add to the account
  balance and reduce net spending, the category breakdown and budget usage. They're never counted as
  income.
- **Transfers** never change the total balance unless one side is excluded from the total or archived.
  Moving money into an excluded account (for example, an investment you don't want in the total) lowers
  the included total. That's intentional.
- **Adjustments**: Phase 1 has no balance-adjustment transaction. To correct a balance, edit the
  account's opening balance, or record an income/expense in a category such as "Miscellaneous". A
  dedicated adjustment type is planned. It must not count as income or expense.
- **Groups and main groups**: a category is either a main group (e.g. Groceries) or a group inside one
  (e.g. Vegetables). There are only two levels, and a group always has the same kind (income or expense)
  as its main group. A transaction can use either. Filtering the transaction list by a main group
  includes its groups.
- **Bills**: approving a bill creates one `EXPENSE` per distinct category on the bill, for the sum of its
  included lines, dated at the bill's date and time, paid from the chosen account. Example: Veggie 40 +
  Tomato 30 (Vegetables) and Milk 56 (Dairy & Eggs) gives two expenses, 70 and 56, both counted under
  Groceries. Excluded lines are kept on the bill but not posted. Approving again *replaces* the bill's
  expenses (never duplicates), and deleting a bill deletes them. Nothing is posted until the user
  approves; OCR results and suggested groups are only pre-filled values. The bill total printed on the
  receipt is shown for comparison only: the amounts posted are always the sum of the lines.
- **Expense lines** (0.4.0; owner, 2026-12-07): an expense entered with **Add items** is one `EXPENSE`
  with lines (item, group, amount, optional quantity), not a bill. It has either one group or lines,
  never both, and its lines always add up exactly to its amount (the repository and restore refuse
  anything else). Balances use the expense amount. Budgets, reports, Item prices and month close count
  each line under its own group through `FinanceRules`, and spending totals count the expense once:
  a ₹500 expense with ₹300 Vegetables and ₹200 Cleaning adds ₹300 to Vegetables, ₹200 to Cleaning and
  ₹500 to total spending, never ₹1,000. Refunds and repeating entries have no lines. "For" shares split
  the whole amount. A quantity never changes a total: the amount is what was paid. A group filter on the
  Transactions list counts only that group's lines in the day headers, totals and amount sorting (a main
  group includes its groups); the row still shows the whole expense.
- **Missed item lines** (0.4.0; owner, 2026-12-07): when an expense's or a bill's lines are short of
  its total, Save or Approve can add a "Missed item" line for the difference in the group used by the most lines
  (on a tie, the tied group whose first line comes first), named in the confirmation. It is
  marked by a system-added flag (not by its name), counts in every total like any line, and is left
  out of Item prices and stock. When the lines are more than the total, the amount can become the
  lines' total instead.
- **Stock** (0.6.0) holds no money and changes no total. Recorded stock is worked out from the last count and
  the purchases since; it is never stored. A bill line counts only while the bill is approved, the line is
  included and its group has an expense. An approved edit of a bill adds a new item to stock only after the
  person says so. The closed month rules of the expense or bill apply; stock has none of its own.
- **Budgets** are per month. *Spent* = net expense in that month (expenses minus refunds, never below
  zero). The overall budget counts all expenses; a main-group budget also counts its groups; a group
  budget counts only that group. Status: OK below 80% of the limit, *warning* from 80% (integer check
  `spent × 100 ≥ limit × 80`), *over* when spent > limit. "Per day left" = remaining ÷ days left in the
  month, including today, rounded down. There is at most one budget per category per month. Copying
  budgets never overwrites a category that already has one.
- **Repeating transactions**: occurrence *n* is at start + n × interval (days, weeks, months or years),
  always counted from the start date, so a rule on the 31st posts on 28/29 Feb and on 31 Mar again.
  Due occurrences are added as normal transactions when the app opens, in one database transaction per
  rule with its counter, so an occurrence is never added twice. Paused rules add nothing; resuming skips
  the dates missed while paused. Editing the date or frequency restarts counting from the new date.
  Deleting a rule keeps the transactions it already added. A rule that no longer validates (for
  example, a deleted category) is paused instead of failing.
- **Reports** use the same `FinanceRules` functions as the dashboard: income, net expense (refunds
  subtract), savings = income − net expense, savings rate = savings × 100 ÷ income (whole percent,
  rounded toward zero; none when income is 0). Transfers are excluded everywhere.
- **Item prices** come from the included lines of approved bills, and from 0.4.0 also from expense lines,
  matched by normalised name (case, digits and units ignored: "Sugar 1kg" = "SUGAR"); Missed item lines
  are left out. They show the amount paid for the line, not a unit price; from 0.4.0 a line with a
  quantity also shows its price per unit (amount ÷ quantity, rounded half-up to whole paise).
- **Closed months** (owner rule, 2026-12-01; the lock for everyone ships in 0.4.0; member approval and the Skip/Cancel dialog stay in 0.11.0): a closed
  month is locked for everyone, the Admin included, in both Individual and family mode. Only the Admin
  closes and reopens a month. Nothing dated in a closed month is added, changed or deleted directly; the
  Admin reopens the month to change it. A member's change in a closed month (or one arriving by sync after
  the close) waits for the Admin's approval and counts nowhere (balances, totals, budgets, reports) until
  approved. Approving it is a change to the month, so it needs the month reopened first; rejecting it
  is allowed at any time. A bulk change that touches closed months is never applied silently: it lists the closed months
  and asks to skip them or cancel. The Admin's Apply of a skipped bulk change is refused ("Reopen the closed months and try again") while a month it touches is closed.
  **Change past entries** Undo is all or nothing: it is refused, with nothing changed, when a bill or entry it
  would write to was changed later or one of its months was closed later. Moving all existing shared data to
  private (part of family setup, not reachable in the app yet) is refused before anything is written when an
  entry, bill or budget it would move, or a private entry or bill it would change, is in a closed month; the
  message names the months to reopen.
- **Approval limit** (owner rule, 2026-12-02; target 0.11.0): the Admin sets **Approve automatically up to**,
  default 0. At 0 every Reviewer change waits for the Admin. Above 0, a Reviewer's new or changed income,
  expense or transfer whose amount (old and new) is at or below the limit is approved automatically by the
  Admin's phone when it reads the change, and then counts like any approved entry. Deletes, bulk changes,
  changes to accounts, categories, budgets or members, purchase requests and anything in a closed month
  always wait for the Admin. Automatic approvals are recorded in History.
- **Moving an entry between private and shared** (owner rule, 2026-12-14; built in 0.5.0, the approval path is used
  from 0.11.0): a Reviewer's move, in either direction, waits for the Admin and changes nothing (space,
  visibility, totals) until approved. An entry that paid a repeating cycle can't move away from its rule's space.
  Approving a move needs an open month, shared accounts for a move to shared, and an entry that hasn't changed
  since the request. A bill moves with all its entries or not at all. A private entry or private bill that was
  moved from shared keeps the shared account it already has; no other shared account can be chosen.
- **Historical transactions** (before the current month) affect balances but not the current month's
  totals.
- **"For" shares** split an entry's amount equally among its people in whole minor units, and the shares
  always add up to the amount. When it doesn't divide evenly, the extra minor units go one each to the
  first people, among those selected, in member order (Settings → Expense members and tags → Rearrange;
  from 0.6.0, owner 2026-12-02; before that, name order). An inactive person who stays on an entry counts
  at their own place. Saved shares never change when the order changes; only new saves and edits use the
  new order, an edit that changes only the note included. Entries added by a repeating rule are split the
  same way among the rule's active people.

## Payment methods and purposes

- A payment method and a purpose are labels on an `EXPENSE` (refunds included), at most one of each. Income and
  transfers, card payments included, have neither. Neither changes an amount, account, balance, category, date,
  "For" share or total.
- A method holds no money and has no balance. The expense stores the account that paid, and only that account's
  balance changes, also when the method is linked to several accounts.
- **Spending by payment method** (Reports, month or year): gross, refunds and net (gross − refunds) of the
  expenses in the period. Each entry is in exactly one line: its method's; else, on a credit card, gift card,
  reloadable card or Cash account, that account's; else **Not set**. A refund counts under its own method or
  account; it has no link to the original expense. Lines with no spending or refund are left out, except Not
  set. The net of the lines adds up to net expense for the same period and people filter.
- **Purpose totals** (all dates or chosen dates): Spent, Refunds and Net cost of the expenses that have the
  purpose, from `FinanceRules`, never stored. The category lines are signed net per main group, lines on item
  lines included; categories at zero or below are kept, so the lines add up to Net cost.
- Approving a bill writes the bill's method and purpose, none included, to each of its expenses.
- Entries added by a repeating transaction have neither.
- Closed months: neither can be set, changed or cleared on an entry or bill until the month is reopened.

## Splitting an amount
- **Equal shares among people** (`domain/family/EqualSplit.kt`): integer division in minor units; the
  remainder goes one minor unit each to the first people in order, so the shares always add up exactly
  to the amount and differ by at most one. Example: ₹100.00 among 3 gives ₹33.34, ₹33.33, ₹33.33. The
  order is the member order (from 0.6.0; before that, name order).
  A restore refuses a backup whose shares don't add up to their entry (`BackupValidator`).
- **Bill lines and expense lines** are never divided: each expense from a bill is the exact sum of its lines
  (`BillSplit`), adjusted only by its share of the bill's discount and extra charges (next point).
- **Bill discount and extra charges** (0.8.0; owner, 2026-12-07): a discount or charge printed for the
  whole bill is stored on the bill, never as a line and never as an expense of its own. On approval,
  each group's share is proportional to its line subtotal, worked out in whole paise with integer
  arithmetic in `FinanceRules`: first `floor(amount × group subtotal ÷ lines total)` for every group,
  then the leftover paise one each to the groups in the bill's group order (the order their first line
  appears). Each group's expense = its lines − its discount share + its charges share, so the expenses
  always add up exactly to the bill total (lines − discount + charges). A discount larger than the lines
  total is refused, and no group's expense may go below zero. Tax already included in item prices is
  never added again. Example: ₹900 Groceries and ₹300 Stationery with a ₹50 discount and ₹10 charges
  give ₹870 and ₹290, total ₹1,160.
- No other money is divided. Percentages and fractions (budget bars, savings rate) are shown only and
  never stored.

## Dates and time zones

`occurredAt` is a **floating local date-time**: the wall-clock date and time the user picked, stored as
`LocalDateTime.toEpochSecond(UTC)` purely as a fixed reference. It's never converted between time zones.
A purchase at 23:30 on 31 March stays in March even if the user later travels or the device time zone
changes. `createdAt` and `updatedAt` are real instants (epoch milliseconds), used only for auditing.

## Test coverage

These rules are covered by `FinanceRulesTest` and `BillSplitTest` (pure JVM), and `RepositoryTest` and
`BillRepositoryTest` (Room, Robolectric). The
tests cover transfers, credit-card payments, refunds (including refunds larger than spending), opening
balances, month, year and leap-year boundaries, excluded and archived accounts, and large amounts.
