# Changelog

## 0.6.0 (2026-12-25, build 12)
Schema v8, backup format v11; older backups restore.

**Added**
- **Reminders** for repeating entries: **Remind me** on the day, or 1, 3 or 7 days before the bill and due dates. They are set for 09:00 on this phone; Android decides the exact moment, so one can come late, and a missed one is skipped. The app asks for permission to show notifications. Reminders are set again after the phone restarts.
- **Snooze** in an entry's details: **Tomorrow**, **In 3 days** or **Next week**, not past the due date; an overdue one can be put off to tomorrow. Turning Remind me off or moving the date cancels a snooze that no longer fits.
- A reminder never adds the amount, and never shows the name of a private entry. For a shared entry without a payee it shows your note. What it shows for a shared entry on the lock screen follows the phone's own setting.
- **Payment methods:** record how an expense was paid, such as a UPI app or a debit card. Add methods on an account's page and link each to the accounts it pays from; an account can have a default method. The **Account** field of an expense and **Paid from** on a bill list the methods under their accounts. A method holds no money and changes no balance.
- **Purposes:** group expenses across categories, such as a trip. **Reports → Purposes** shows each purpose's net cost, spending by category and expenses, for all dates or chosen dates.
- **Spending by payment method** in Reports: net, spent and refunds for each method by month or year; tap a line to see its expenses.
- Help articles about payment methods and purposes.
- **Search in Help:** type a word to find a topic by its title or text. 11 new step-by-step articles cover the main tasks, such as setting up accounts, recording an expense, refund or transfer, and paying a credit card.
- Gift cards, reloadable cards, vouchers and reward points on Accounts, with reloads from an account or from outside and repeating reloads.

**Improved**
- **New bottom bar:** Dashboard (was Home), Transactions, Reports, Household and Settings. **Household** opens the shopping list and stock. **Accounts** is now in Settings, Financial setup, and still opens from Total balance on the Dashboard.
- **Backup** is now one compressed `.zip` file, so it is much less likely to reach the size limit. Backups made by earlier versions still restore. Version 0.5.0 and older can't open the new file. The file is not encrypted.
- **Shopping list:** plan what to buy with a priority and a Buy by date, tick items and open them as an expense. Bought items leave the list when you save. If you buy a listed item without the list, the app asks before taking it off.
- **Household stock** (off until you turn it on): purchases in the categories you track update what you have at home. With a daily use, the app estimates how long it lasts and suggests what to buy and when.
- **Expense members and tags:** **Rearrange** sets the member order, used for the For chips, tag cards, the Reports member filter and who gets the extra paisa on an equal split. A new order does not change saved shares.
- **Expense members and tags:** tag cards show the number of active members, for example "Fam (3)", and keep inactive members in view; History shows a member's new position.
- **Credit cards:** Accounts and Record payment show the last statement: its balance and what is left to pay, with the due date, or "Was due" once it has passed. "No balance due" when nothing is owed. **Edit** and **Set as default** are now in the card's ⋮ menu.
- **Record payment:** **Payment type** (**Statement due** or **Full outstanding**) suggests the amount, which you can change. It replaces the **Full outstanding** button.
- **Record payment:** **Cycle spending** shows the spending of the last statement's cycle, less refunds. It is not the amount left to pay.
- The app asks before saving a payment of the same amount from the same account to the same card within 24 hours.
- A repeating card payment with a **Variable** amount has a payment type, and the amount is worked out again each time it is due.
- A repeating card payment asks first. One already set to add automatically keeps doing so for the same card; if you point it at another card, or change an account into a credit card, it asks first.
- **Repeating calendar:** each date shows how many entries it has, coloured by the most urgent status, with a key of the six statuses. The list shows each status with an icon and a word.
- Tapping an account or card in **Accounts** opens its page, with the current balance, payment methods and **Transactions**.
- **History:** type chips, a filter for member and dates, and an icon and label on each change, grouped by day. It loads a page at a time, so it stays quick. In Private mode it shows your private changes.
- **Scan bill:** a bill lying sideways or upside down in the photo is turned upright and read again. **Rotate** on the bill review turns it by hand.
- **Approved bills:** reading or rotating the photo again keeps your lines, the date and the total. New lines are added as left out.
- With Household stock on, editing an approved bill asks before it adds an item to stock.

**Fixed**
- Stock items are included in backups.
- A restore that was interrupted now also switches the currency.
- Typing on an expense with many item lines no longer saves the whole form on every key.
- **Reports → Item prices** no longer lists old "Tax / other charges" difference lines.
- **Scan bill:** a date the phone reads with spaces, such as "13/12/ 2026", is now recognised.
- **Stop keeping** on a bill stays off when the photo is being read at the same time.
- "Change past entries" and its Undo read only the entries they need.
- A repeating entry keeps being added, and can be raised, when its account was archived or its category retired after it was set up.
- Deleting an account that is still in use shows a message to archive it instead of failing.
- A private entry on a shared account can be edited again.
- A private bill paid from a shared account can be approved again.
- Undo of "change past entries" undoes everything or nothing: it never overwrites a later change.
- An entry's History shows that it is loading instead of "No history is available.".
- Making a member inactive no longer lowers a tag's past totals in Reports.
- Success messages on Expense members and tags are no longer red or about Reviewer approval, and making a tag inactive has its own explanation.
- Reports says "(inactive)" instead of "(removed)" for an inactive member.
- The Reports family filter reads less data when the filter, month or period changes.
- A deleted repeating entry keeps its paid and skipped dates in the calendar.
- A date kept when a repeating entry was deleted can be skipped.
- Income saved before 0.5.0 says "Received" instead of "Paid", and late income is counted as "late" instead of "overdue".
- Repeating entries due on a new day are handled when the date changes while the app is open.
- The "repeating entries are due" message is shown once a day for shared and private entries separately.

## 0.5.0 (2026-12-20, build 10)
Schema v7, backup format v10; older backups restore.

**New**
- **Credit cards:** a full setup screen (credit limit, opening debt with a balance date, billing cycle with statement day and payment due days, default payment account). Cards show the amount owed and the next payment due date. **Record payment** on a card opens a card payment (an ordinary transfer) with the amount owed, the due date, **Paid from** and **Full outstanding**.
- **Accounts** is now a page of sections, starting with Financial accounts; changing an account's type is checked against the repeating entries that use it.
- **Repeating entries** keep a history: edits apply from a boundary date and keep earlier cycles unchanged; bill date and due date; fixed or variable amount; each rule is Ask me first (default) or Automatically add (opt-in; existing rules become Ask me first with a one-time notice). Raise, Skip and Undo skip per cycle; pause and resume.
- **Repeating calendar** screen: a month calendar above groups (Overdue, Coming Soon, Within One Week, and so on) with History or Forecast views.
- **Move an entry between private and shared** (Make private / Move to shared), with History entries.
- **Core Help:** short explanations on fields that are easy to misread, switched on or off by category in Settings. Settings → Help is now organised like the main menu (Transactions, Accounts, Settings and its sections), with topics for credit cards, Record payment, Make private / Move to shared, repeating entries, the Repeating calendar, Backup and data and Show contextual help.
- **Settings regrouped:** Household and money first, then App; backup and restore have their own Backup and data page.
- Full-width **Add line** button on expense items.

**Improved**
- **Investment values** no longer hide later transfers: the balance is the saved value plus transfers dated after the day it was recorded.
- **Backup:** an estimate of the file size before export, a refusal when it would be too large to restore, and clearer messages; export, restore and Clear all data no longer freeze the screen.
- **Budgets:** saving a budget for a category that already has one asks "Open it / Replace / Cancel"; a budget can't be saved for an inactive category.
- **Version label** shows the version and the build number (for example "0.5.0 · build 10") in Settings and in bug and crash reports.
- Screens that show a month or "per day left" refresh after midnight.
- Savings rate and averages are worked out in one place with exact arithmetic.
- An Auto repeating entry on an archived account stops adding entries (intended).
- Smaller fixes to the Transactions type filter and search, Month close, the amount field in landscape, long category names, the For people on repeating entries, History, and backup validation of repeating rules.

**Removed**
- The unused update-check prototype code. The app still makes no network connection.

**Known issues**
- An interrupted restore can finish without switching the currency.
- Some family-sharing paths are not final; family sharing is not reachable in this release.

## 0.4.0 (2026-12-13, build 8)
**New**
- **Add items** on New expense: one expense with item lines (item, group, amount, optional quantity). Totals, budgets, reports and Item prices count each line under its group; the Transactions list shows "N items"; History shows the lines; CSV export has one row per line.
- **Quantity and rate:** type `5*30` in a line's amount to save ₹150 and quantity 5. The item icon on a line opens a sheet for quantity, unit and rate. Typing `5*30` in the Amount box of an expense without lines makes it one line.
- **Missed item check:** when the lines don't add up to the total, Save (and Approve in bill review) offers to add the difference as a Missed item line, or to use the lines' total. It replaces "Add ₹X as a line".
- **Duplicate confirmation:** saving a copy that matches its original asks "Duplicate this expense on ...?" first. Duplicate with unsaved changes asks "Discard changes?" first.
- **Bill card:** an expense made from a scanned bill shows its bill (merchant, date, account, total, lines) with **Edit bill**. Its amount, group, account, date and payee are read-only there; For and note stay editable.
- **Receipt number** on bills: optional field in bill review, shown on the bill card and the Bills list.
- **Keep for warranty:** a kept bill can't be deleted until **Stop keeping**; Bills has a **Kept for warranty** filter.

**Improved**
- **New expense screen layout:** required fields first, then **Optional information**, with a bottom bar showing Save (and Delete when editing).
- **Refund switch:** stays visible and can be turned off, sits last among the optional fields, Save says "Save refund", and an info icon explains refunds. Refund and Repeat are disabled while the expense has item lines ("Remove the item lines first.").
- **Amount field + − × ÷ row:** a typed sum is worked out when you open Category or another picker, the row hides with the keyboard, and the "= ₹…" result sits inside the field so the form no longer jumps.
- **Tag chips** show the member count, e.g. "Fam (3)"; the split preview is gone.
- **Discard changes?** asks before leaving add/edit transaction with unsaved changes; a new entry left unfinished shows "Entry discarded" with **Restore**.
- Typed values are kept on rotation and when Android closes the app, on add/edit transaction, the account, category and budget editors, the Budgets, Reports and Transactions filters, the Reports export choice, the budget category sheet and the Make inactive dialog.
- **Reports → Item prices** shows the price per unit (kg, L, pcs) and opens the bill or expense a purchase came from.
- **Closed months** are locked; reopen the month to make changes.
- **Re-approving a bill** updates its expenses in place and keeps For people and typed notes.
- **Bills can't be paid from an investment account.**
- **Change past entries** no longer crashes on Undo, refuses inactive groups, and skips the whole bill when one of its entries is in a closed month.
- **Deleting an entry** also removes its For people shares; Undo brings them back.
- **Transactions with a group filter:** day and total figures, and amount sorting, count only that group's lines of an expense; the row still shows the whole expense.
- **Transactions search** also finds item names on expense lines.
- A closed date picked for a saved entry keeps the form editable and asks for a date in an open month.
- Bill review keeps each line's id on save and keeps its typed values on rotation and when Android closes the app.
- Internal: process checks improved; build modules step 1 (nothing changes for users).

## 0.3.1 (2026-12-06, build 7)
**Fixed**
- **Category** panel: the Default tab shows main groups first again; tap one to see its groups, with "All ‹main group›" first. Back goes up to the main groups, then closes the panel. (Changed in 0.3.0.)
- **New/edit transaction**: Save sits right under the required fields (amount, category, account, date), so you no longer scroll past the optional fields to reach it. On a small screen or with a large font the whole form scrolls as one list.
- **Expense members and tags**: a new member always shows up: Members come first, the list makes room for the keyboard and scrolls to the new name, and tag cards show every member. Adding the name of an inactive member offers to make it active again.
- **Expense members and tags**: "Remove" is now **Make inactive** and asks first (the name stays on past entries and in reports). A new **Inactive** section lists inactive members and tags with **Make active**.
- **Month close**: closing or reopening a month asks first, showing the month's entries, income, spending and net, and what closing means. A message offers **Undo**, a failure is explained instead of ignored, and the screen has a back arrow. The Home reminder uses the same dialog.
- **Reports → Item prices** includes bill lines written in Malayalam or other scripts, and finds them when you search in that script.
- **Reports → Item prices** search keeps every letter you type; the list updates once you pause.

The two Reports → Item prices fixes are covered by tests but were not checked on a device for this release.
- **Transactions**: each day heading shows that day's spending and income, adding up exactly the entries shown (filters, search and Private mode included).
- **Transactions** search keeps every letter you type and the cursor stays at the end; the list updates once you pause.

**For contributors**
- CI builds each commit once: on pushes to `main` and on every pull request (release branches through their pull request).
- CI uses current GitHub Actions versions (checkout v7, setup-java v6, upload-artifact v7, setup-gradle v6 with the open-source basic cache).
- `scripts/ui-dump.sh` lists the texts on an emulator screen with tap points, for smoke and upgrade tests.
- Commits, pushes and CI are checked for personal or machine data (`scripts/pii-check.sh`), with no way to switch the check off.

## 0.3.0 (2026-11-30, build 6)
**Fixed**
- **Scan bill** can no longer add expenses to an archived account or a group that is no longer used. A bill that was already added keeps its account and groups, so it can still be edited.
- Improved Private mode handling.

**Improved**
- **Sums in amount fields:** type `150+50*2` in an amount and the app works it out (= ₹250), with + − × ÷ and brackets. A key row above the keyboard has the signs your keyboard may not show. Works for income, expense and transfer amounts, account opening balances, budget limits and bill review amounts.
- **Repeat** now offers **Every 2 months**, for bills such as electricity and water.
- **Category panel:** tapping Category opens a grid of category icons with **Recent** and **Default** tabs. A keyboard button switches to typing, which finds a main group or group by part of its name. When nothing matches, **Create "…"** opens the category editor with the name filled in. Also used for groups on bill review.
- **Default account:** Accounts → **Set as default** picks the account that new income, expenses and scanned bills start with. Shared and private spaces each have their own default. If you archive the default, the app asks you to choose a new one.
- **Rearrange categories:** Settings → Categories → **Rearrange**. Drag main groups, or the groups inside a main group, into the order you want; TalkBack users get **Move up** and **Move down**. The order is used everywhere categories are listed, including the category panel's Default tab.

**New**
- **Report a bug:** Settings → Privacy & about → **Report a bug**. Write what happened, the steps and what you expected, and save the report to edit later. **Preview** shows exactly what will be sent, and **Share** sends it as plain text through any app you pick. It includes only your text, the app version, the Android version and the phone model, plus the last crash report if you tick it. Reports stay in the app's private storage, and Clear all data deletes them.

## 0.2.1 (2026-11-30, build 5) · Must have
**Fixed**
- Editing a repeating transaction whose schedule isn't in the Repeat list (for example every 2 months, from a backup) keeps that schedule instead of changing it to every month.
- Private mode with **Ask for device lock** can be turned on on Android 9 and 10. There it accepts the phone's fingerprint or face unlock, or the phone PIN, pattern or password.
- **Scan bill** recognises two bill layouts and reads each its own way: bills with the name and price on one line (as before), and supermarket GST bills that print each item on two lines (name, then GST %, HSN code, MRP, rate, quantity and total). "Item total" lines are no longer read as items.
- New and edited income or expense entries always show **For (optional)**. Without family members it links to the screen where you add them.
- Private repeating transactions catch up as soon as Private mode is turned on.
- History no longer shows January 1970 for some entries after upgrading from 0.1.x.
- Deleting every entry of a posted bill returns the bill to draft, so it can be reviewed again.
- New entries and repeating transactions can't use an archived account or a category that is no longer used. Older entries stay editable.
- Improved Private mode handling.
- **Restore from backup** checks backup files more thoroughly before restoring.

**For contributors**
- The push guardrail tests the exact commit being pushed, not the working folder.
- CI also runs on `release/**` branches.
- One done rule for everyone (see CONTRIBUTING.md).
- Versioning, compatibility and deprecation rules: [docs/VERSIONING.md](docs/VERSIONING.md).
- Removed seven feature flags that nothing used.

**Upgrade notes**
- No database or backup format change (schema v5, backup format v8). Backups made by 0.2.0 restore in 0.2.1 and the other way round.

## 0.2.0
**New**
- **Payee suggestions:** when you type a payee, your past payees appear as chips, most used first. Tap one to fill it in.
- **Pick text from the bill:** on the bill Review page, **Bill text** lists the recognised lines. Tap a line to use it as the shop name or the selected item's name or amount.
- **Card and PIN warning:** if a bill photo seems to show a card number, PIN, OTP or CVV, Review warns you. Card numbers are masked before the bill text is saved.
- **Learned groups:** changing a bill item's group asks **Only this time** or **Always**. With Always, **Change past entries too?** can update matching past entries, and you can Undo.
- **Expense members and tags:** Settings → Expense members and tags. Pick who an income or expense is **For**, with an equal split. Reports has a **Family shares** card.
- **Investment accounts:** add an Investment account and use **Update current value**. Reports shows **Invested this month / this year**.
- **Private mode:** Settings → Private mode shows only private data and blocks screenshots. By default it asks for your fingerprint or phone PIN to turn on (setting: Ask for device lock). It turns off when the app goes to the background.
- **History:** a History button on each transaction, and Settings → History for all changes.
- **Month close:** Settings → Month close closes or reopens the previous month. Home reminds you only when last month has entries.
- User guide with screenshots in `docs/USER_GUIDE.md`.
- For contributors: Code of Conduct, pull request template, and a push guardrail (`scripts/git-hooks/pre-push`) that blocks secrets, private files and personal data.

**Fixed**
- A repeating transaction whose next date fell in a closed month used to stop silently. It now appears under **Bills due**, where you can reopen the month or record it in the current month.
- After changing past bill groups, family shares now follow the new amount, so backups restore.
- Restore now checks the backup format version itself.
- Upgrading from 0.1.2 no longer fails to open the app when you have repeating transactions (database migration fix).
- An entry's History no longer shows changes made while it was private when you are in the shared view.
- Saving family shares for an entry whose transaction was not stored yet no longer crashes.
- History field names now read naturally ("Occurred at" instead of "Occurred At").

**Upgrade notes**
- Database schema v3 to v5; backup format v4 to v8. Older backups still restore.
- A backup made by 0.2.0 cannot be restored by 0.1.x.
- Installing over 0.1.2 keeps your data if the APK is signed with the same key.

**Known limitations**
- On Android 9 and 10, Private mode cannot be turned on while **Ask for device lock** is on.
- Family sharing between phones and sync are not in this release.
- Backups and CSV files are not encrypted.

## 0.1.2
- Smart budget: when a month has no overall budget, the app suggests one from your past spending (median of up to the last 6 full months), or asks you to enter one.
- Wallet picture on the Home budget card; a home-screen wallet widget and a launcher icon that empties as the budget is used (device testing pending).
- Private crash report after a crash, with Share and "Report on GitHub" (no amounts or notes included).
- Settings → Report a bug.

## 0.1.1
- **Fixed:** Scan bill crashed right after choosing or taking a photo, in the installable (release) APK only. Code shrinking removed parts of the on-device text-recognition library, which are now kept. Reported by the first phone test; fix verified on the emulator and confirmed on a real phone (0.1.2).

## 0.1.0
- First installable build: transactions, accounts, categories, bill scanning, budgets, reports, CSV export, repeating transactions, backup and restore.
