# Talenta user guide

Applies to version 0.5.0.

Talenta works offline and keeps your records on your phone. It starts in Individual mode. Family sharing and syncing between phones are not part of this release. Money is entered in the currency chosen in Settings.

The bottom bar has five tabs: Home, Transactions, Reports, Accounts and Settings.

The screenshots use made-up sample data and were taken before 0.2.0, so some newer controls described here are not shown in them. Screens that changed in 0.5.0 (Accounts, Repeating transactions, Settings) may look different from the screenshots.

## Install

1. On your phone, open the project's [Releases page](https://github.com/PintuPx/talenta/releases) and download the latest APK.
2. Open the file. If Android asks, allow your browser or file manager to install unknown apps (only for this install).
3. Open **Talenta**. It starts with a **Cash** account and a ready-made list of categories.

To update, install the new APK over the old one; your data is kept when the new APK is signed with the same key. Don't uninstall first, because uninstalling deletes the app's data. Export a backup before updating (see Backup and data).

## Home

Home shows your total balance, this month's income and spending, spending by category, recent transactions and your budget status. An expense with item lines shows its groups and "N items". Use **Income**, **Expense** or **Transfer** to add an entry. Transfers move money between accounts and are not income or spending. **Scan bill** and **Bills** open the bill screens. At the start of a month, a card asking "Close ... now?" may appear (see Month close).

<p>
<img src="images/home.png" alt="Home screen with total balance, income and expense buttons, month summary and budget card" width="280">
</p>

## Add or edit a transaction

Choose **Expense**, **Income** or **Transfer**. The fields you must fill come first: amount, category, account (for a transfer, **From account** and **To account**), date and time. New entries start with your default account (see Accounts). Small (i) help icons next to fields that are easy to misread open a short explanation (see Help). Then tap **Save expense**, **Save income** or **Save transfer**; on a saved entry the button says **Save changes**, with **Delete** next to it. The Save bar stays at the bottom of the screen once you reach it.

Tap **Optional information**, below Save, for payee or payer (suggestions appear as you type), **Repeat** (see Repeating transactions), **For (optional)**, the note and, for an expense, the refund switch.

**Sums in amount fields.** Type a sum such as `150+50*2` in an amount and the app works it out (here = 250). While an amount field has focus, a row of keys above the keyboard gives + − × ÷, brackets and delete; the row goes away when you close the keyboard. The result shows inside the field, and replaces the sum when you leave the field, open the category panel or another picker, or save. Sums also work for account opening balances, budget limits and amounts on bill review. If the sum is unfinished or can't be worked out, a warning appears under the field and saving is blocked until you fix it.

**Category panel.** Tap **Category** to open a panel of category icons.
- The **Recent** tab lists the categories you used last; the **Default** tab uses the order set in Settings → Categories.
- On the **Default** tab the main groups show first. Tap one to see its groups, with "All <main group>" first. **Back** goes up to the main groups, and **Back** again closes the panel.
- Tap the keyboard button (**Type to search**) to type. The list finds a main group or group by part of its name. Tap the grid button (**Show category grid**) to go back to icons.
- If nothing matches, tap **Create "…"** to open the category editor with your text filled in. This is not offered when you pick the group of an item line.
- Item lines and bill review use the same panel.

**Refunds.** Turn on **This is a refund** (the last optional field) for money returned for a purchase. The line under the switch says what it will do, and Save says **Save refund**. You can turn it off again. While it is off, the info button next to it explains refunds.

**For (optional)** lets you assign an entry to expense members or a tag (see Expense members and tags). A tag shows how many active members it has, for example "Fam (3)".

**Edit, duplicate and delete.** Tap a saved transaction to edit it. After a delete, **Undo** is offered; it also brings back who the entry was for. **History** in the top bar lists the earlier versions of the entry. The **Duplicate transaction** button starts a copy. The **More actions** button (three dots) offers **Make private** or **Move to shared** (see Move an entry between private and shared). If you have unsaved changes, it first asks **Discard changes?**. If you save the copy without changing anything, the app asks first, for example "Duplicate this expense on …?".

**Leaving without saving.** If you changed a saved entry, or filled in all the required fields of a new one, going back asks **Discard changes?** (**Discard** or **Keep editing**). If a new entry is still missing something, the screen closes and shows **Entry discarded** with **Restore**, which brings back what you typed.

<p>
<img src="images/transaction-form.png" alt="New transaction form with payee suggestion chips under the payee field" width="280">
</p>

## Items on an expense

Use items when one payment covers several things, for example one shop visit with rice, soap and vegetables.

1. On an expense, tap **Add items** ("split into item lines").
2. The amount becomes the **Total**. Each line has **Item**, **Amount** and **Group**. Tap **+ Add line** for more, or the remove button on a line to take it out. Removing the last line goes back to one amount and one category.
3. Under the lines you can see their sum and whether they match the total.

The expense stays one entry. Totals, budgets, reports and item prices count each line under its own group. The Transactions list shows the groups and "N items".

**Quantity and rate.** Type `5*30` in a line's amount (5 at 30 each) and the line becomes 150 with quantity 5. You can also tap the item button on a line to open the item sheet: **Quantity**, **Rate**, **Unit** (pcs, pack, kg, g, L or ml) and **Amount (what you paid)**. Type a quantity and a rate to work out the amount, or a quantity and an amount to work out the rate. **Clear quantity** removes the quantity, rate and unit and keeps the amount. Tap **Done** to apply. If you type `5*30` in the amount of an expense that has no lines, it becomes one line.

**Missed item.** If the lines add up to less than the total when you save, the app asks **Add a Missed item?** for the difference and names the group it will use. Choose **Add and Save**, **Add** (to check it first) or **Cancel**. If the lines add up to more than the total, you can **Use the lines' total** or **Cancel**.

Item lines can't be used on a refund or a repeating entry. Once an expense has item lines, the refund switch and **Repeat** are unavailable ("Remove the item lines first.").

## Expenses from a scanned bill

An expense made from a scanned bill shows a **Bill** card: shop, receipt number, date, account, bill total and the bill's lines, with the lines of this expense marked "this expense". The type, amount, category, account, date, time and payee come from the bill, so you can't change them here. Tap **Edit bill** to change them. **For** and the note can still be changed here.

You can't delete one of these expenses on its own. Remove its lines with **Edit bill**, or delete the whole bill from **Bills**.

## Transactions

Search by note, payee, category or item name. Filter by date, type, account or category, and sort by date or amount. Each day heading shows that day's spending and income. With a category filter, the day headings, the totals and sorting by amount count only the matching item lines of an expense; the row still shows the whole expense. Tap a transaction to edit it.

<p>
<img src="images/transactions.png" alt="Transactions list grouped by day with search box and filter chips" width="280">
</p>

## Accounts

The Accounts tab is a page of sections. At the top, **Total balance** adds up your accounts ("Credit-card balances owed reduce the total."). Below it are two sections, each showing the names of its accounts and how many there are:

- **Bank Accounts**: Cash, Savings, Current, Investment and Other accounts.
- **Credit Cards**: your credit cards.

Tap a section to open its list; **Back** returns to the page. In a list, tap an account to see its transactions, add one with **Add account**, or edit one with its pencil button. In the edit form, **Archived (hidden from pickers)** hides an account you no longer use; its history is kept and it is listed under **Archived**. **Delete account** works only for accounts with no records. **Include in total balance** decides whether the account counts in Total balance. A payment to a credit card is a transfer, not a second expense.

If you change an account's type and repeating transactions use that account, the app asks **Move repeating entries?** and lists them. Choose the account to **Move to**, then **Move and change type**, or **Cancel**.

**Default account.** Tap **Set as default** on an account to make it the one new income, expenses and scanned bills start with; you can still change it on each entry. The default is marked "Default" in the list. Shared and private spaces each have their own default. If you archive the default account, the app asks **Choose a new default account**; pick one or tap **Skip**.

Investment accounts: money you add is recorded by transfer and is not spending. The account shows contributions, and **Update current value** lets you enter its current value (for a date, including that day's transfers), so the account shows a gain or loss. Transfers dated after the day you saved the value are added to it, so they are not hidden. A bill can't be paid from an investment account.

**Credit cards.** Choose **Add account** in **Credit Cards** (or pick the type **Credit card** when adding an account) to open the card setup screen, **Add credit card** (**Edit credit card** for an existing one).
- **Card details:** **Name**, **Credit limit (optional)** and **Type**.
- **Opening balance:** **Amount owed when you started** (enter 0 if nothing; it is not counted as an expense) and **Balance date**, the day that amount was correct. With a balance date, an entry dated earlier shows a warning.
- **Billing cycle** (optional): **Statement day** and **Payment due after** (days after the statement). Set both or leave both empty. With both set, the card shows its next due date.
- **Payment preferences** (optional): a **Default payment account**, chosen from your Cash, Savings, Current or Other accounts. You can pick a different one when you record a payment.
- **Include in total balance**, **Archived (hidden from pickers)** and **Delete account** work as for other accounts.
- Tap **Save Credit Card** to finish. If you change the type to another one, the typed values carry over to the account form.

In the list, a card shows the amount it owes and, if you set a billing cycle, "Due" and the date.

**Record payment.** Tap **Record payment** on a card to pay it off. This opens a transfer titled **Record payment**. The card is shown with "Owed" and its due date. Choose **Paid from** (the account the money leaves), then the amount. **Full outstanding** fills in everything owed today; you can still change it. Then save. It is an ordinary transfer, so it is not counted as spending.

<p>
<img src="images/accounts.png" alt="Accounts list with cash, savings and credit card balances" width="280">
</p>

## Bills

Tap **Bills** on Home, then **Add bill**, or tap **Scan bill** on Home (new bills start with your default account). Choose **Take a photo**, **Choose a photo** or **Enter manually**. Text is read on the phone; the photo is not uploaded. On the review screen, check the shop, date, total and item lines. Correct descriptions and amounts, choose groups, and exclude or add lines. Tap **Approve & add** when ready. The bill becomes one expense per group. Use **Save draft** to finish later.

- **Receipt no. (optional)** records the number printed on the bill. It shows in the Bills list and on the bill card.
- **Quantity:** as on an expense, you can type `5*30` in a line's amount, or tap the item button on the line to set quantity, rate and unit.
- **Missed item:** if the included lines add up to less than the bill total, approving asks **Add a Missed item?** (**Add and Approve**, **Add** or **Cancel**). If they add up to more, you can **Use the lines' total**.
- **Bill text** opens the recognised lines. Pick a line to fill the shop name, or the selected item's name or amount. These are suggestions for you to check.
- If the photo seems to show a card number, PIN, OTP, CVV or card expiry, a warning suggests retaking it without that. It is a best-effort check and may miss things.
- If you change the group of an item Talenta has learned, it asks **Only this time** or **Always**. After **Always**, **Change past entries too?** can update earlier entries for that item (**Change past entries too** / **Not now**). Changes to past entries offer **Undo**. A bill with an entry in a closed month is skipped as a whole.

**Changing an approved bill.** Open it from **Bills**, or with **Edit bill** on one of its expenses. Make your changes and tap **Update expenses**. The bill's expenses are updated rather than added again, and who they are for and any note you typed are kept. If a group no longer has any lines, its expense is removed.

**Keep for warranty.** Turn on **Keep for warranty** in a bill and set the **Keep until** date (5 years after the bill date unless you change it), then save the bill. A kept bill can't be deleted. To delete it, first turn the switch off and tap **Stop keeping**. The date passing does not unlock it; the label then says **Warranty ended**. **Clear all data** and **Restore from backup** still replace everything.

<p>
<img src="images/bill-review.png" alt="Bill review page with shop, date, total and line items with groups" width="280">
<img src="images/bill-text.png" alt="Bill text sheet listing the recognised lines of the bill" width="280">
</p>

The **Bills** list shows all your bills. Use the **Kept for warranty** filter to see only the kept ones.

<p>
<img src="images/bills.png" alt="List of bills with shop, date and total" width="280">
</p>

## Budgets

Open Budgets from Settings (under Financial operations and data) or from the button on Reports. Add a budget for **All spending** or a **Category**, with a **Monthly limit**. If you save a budget for a category (or All spending) that already has one, the app says **Budget already exists** and offers **Open it** (edit the existing budget), **Replace** (the existing budget takes this limit) or **Cancel**. A budget can't be saved for an inactive category. You can copy the previous month's limits, see **Spending without a budget**, get a warning when you near a limit, and see about how much you can spend per day for the rest of the month. When there is enough history and no overall budget, an estimate may be shown.

<p>
<img src="images/budgets.png" alt="Budgets screen with overall budget, category budgets and spending without a budget" width="280">
</p>

## Reports

Switch between **Month** and **Year** and move between periods. The Summary shows income, expenses and saved or overspent amounts. If you have an investment account, it also shows **Invested this month** or **Invested this year**. Charts and category breakdowns open for details; **Item prices** comes from approved bill lines and the item lines of expenses, including names written in any script (for example Malayalam). Search for an item and open it. Where lines have a quantity and unit, prices are compared per kg, L, pcs or pack (g counts towards kg, ml towards L). Tap a purchase to open its bill or expense.

If you have added expense members or tags, a **Family shares** card lets you filter the report by **All transactions**, **Not assigned**, a member or a tag.

The download button at the top exports transactions as CSV, for this period or **All transactions**. In the CSV file, an expense with item lines has one row per line. CSV files are not encrypted.

<p>
<img src="images/reports.png" alt="Reports summary with savings rate and six-month income and expense chart" width="280">
<img src="images/reports-categories-prices.png" alt="Spending by category list and item price history chart for sugar" width="280">
</p>

## Repeating transactions

Settings, Financial operations and data, **Repeating transactions**. Add rent, salary, subscriptions or EMIs once: tap **Add** on the Repeating transactions screen, or choose **Repeat** when adding a transaction.

- **Repeat** offers Every day, Every week, Every 2 weeks, Every month, Every 2 months (for bills such as electricity and water), Every 3 months and Every year.
- **Bill date** (not for income, optional): how many days before the due date the bill usually arrives. Before that day the entry shows as Forecast; from it, as Open until it is due.
- **Fixed / Variable:** Fixed is the same amount every time. Variable is an amount that changes, such as a power bill; you type it each time and the estimate only fills the box first.
- **When due:** **Ask me first** (the default) waits for you to add the entry on its due date. **Automatically add** adds it on its due date, once, if only one date is due; if several are due, it asks you instead. Automatically add needs a fixed amount. Rules from older versions become **Ask me first**, and a notice says so once ("Repeating transactions now ask first").
- **Editing a rule** keeps its history. The app tells you the date the change applies from, for example "From Tue, 5 Jan 2027: ...", and earlier dates keep their old details, including any still open.
- **Pause** stops a rule; **Resume** starts it again. Nothing is due while it is paused.
- **Deleting a rule** keeps the transactions it already added. If entries are still waiting, you choose **Keep them** or **Skip them**.
- Entries that fall in a closed month wait until you reopen it.

### Repeating calendar

The Repeating transactions screen shows a month calendar with a dot on dates that have items, and a list below it. Use the arrows to change month, tap a date to pick it, and tap **Today** to come back.

- **Today:** the list is titled "Upcoming Items" and has groups **Overdue**, **Coming Soon**, **Within One Week**, **Within One Month** and **Within One Year**. Tap a group heading to open or close it. Several overdue dates of one rule are shown as one row, for example "3 overdue", which you can open to see each date.
- **A date in the past:** "History view". **A date in the future:** "Forecast view". The groups are then **On This Date**, **Following 7 Days**, **Following 30 Days** and **Following Year**.
- Each row shows the name, the due date, the bill date if there is one, the amount (or "about" the estimate, or "Variable amount") and a status: Forecast, Open, Overdue, Paid, Skipped or Paused (Received, Not received and Late for income). The **(i)** icon in the top bar explains them while "Statuses and indicators" help is on (see Help).
- Tap a row to open its details. From there you can **Raise transaction** (or **Add to current month**), **Skip** a date, **Undo skip**, **Open transaction** once it is paid, or **Edit repeating transaction**.
- When the app starts with entries waiting, a message with **Review** opens the calendar.

<p>
<img src="images/repeating.png" alt="Repeating transactions list showing monthly rent" width="280">
</p>

## Move an entry between private and shared

Open a saved transaction, tap **More actions** (three dots) and choose **Make private** (or **Move to shared** when the entry is already private). The app asks first:
- **Make this entry private?** It will show only in Private mode and leave shared balances, budgets and reports. Its people and item lines move with it.
- **Move this entry to shared?** It will show in shared balances, budgets and reports. Its people and item lines move with it.
- An entry that is part of a scanned bill moves together with the bill and its other entries, and the dialog lists them. The bill photo, lines and receipt number move with it.

Confirm with **Make private** or **Move to shared**, or tap **Cancel**. The app shows "Moved to private" or "Moved to shared", and the entry's **History** records the move. An entry added by a repeating transaction, or one in a closed month, can't be moved; the app says why.

## Expense members and tags

Settings, Financial setup, **Expense members and tags**. Add members by name and create tags. **All** is built in and includes every active member. Tap **Make inactive** on a member or tag (the app asks first): the name stays on past entries and in reports, but is not offered for new entries. Inactive ones are listed under **Inactive**, each with **Make active**. If you add the name of an inactive member, the app offers to make it active again. This is for tracking who an entry is for on this phone; it does not share data with anyone.

## Month close

Settings, Financial operations and data, **Month close**, lets you close the previous month with **Close now** or **Remind me later**. Closing is optional and never automatic. Closing or reopening a month asks first; closing shows the month's entries, income, spending and net. Afterwards a message offers **Undo**. The reminder card on Home uses the same question.

A closed month is locked: its entries can't be added, changed or deleted (**Clear all data** and **Restore from backup** still replace everything.) Its entries open read-only with a notice. To make changes, use **Reopen month**. If you pick a date in a closed month for another entry, the app asks you to pick a date in an open month.

## History

Settings, Financial operations and data, **History** shows saved changes to entries. It is titled "Household history" on screen and has **Filter by member**, **Filter by entry** and **Filter by date**. Each entry's own history is under **History** on its edit screen, including its item lines.

## Private mode

Settings, Preferences and security, **Private mode** switch.

- When on, only private data is shown, a banner appears at the top (tap **Turn off** to end it), and screenshots and screen recording are blocked.
- It turns off by itself when the app goes to the background, and it is always off when the app starts.
- **Ask for device lock** (on by default) asks for your fingerprint or phone PIN when you turn Private mode on, when you turn **Ask for device lock** off, and before **Export backup** (a backup includes private entries). If your phone has no screen lock, you can continue without confirmation.
- On Android 9 and 10 the confirmation accepts any fingerprint or face unlock the phone offers, or your phone PIN, pattern or password.
- This is a view filter plus a confirmation step. It does not encrypt your data.

## What you typed is kept

If you turn the phone, or Android closes the app in the background, what you typed is still there on the add or edit transaction screen, bill review, the account, category and budget editors, and the filters on Budgets, Reports and Transactions.

## Wallet icon and widget

The launcher icon and the home-screen widget show a wallet that reflects how much of this month's budget is left. They refresh when you leave the app.

## Settings

Settings has two main parts, **Household and money** and **App**, each split into sections:

| Section | What is there |
|---|---|
| Financial setup | **Currency**, **Categories**, **Expense members and tags** |
| Financial operations and data | **Budgets**, **Repeating transactions**, **Month close**, **History**, **Backup and data** |
| Preferences and security | **Theme**, **Private mode**, **Ask for device lock** |
| Help and information | **Show contextual help**, **Help**, **Report a bug**, **Privacy**, **Version** |

A section with nothing in it is hidden. The "Household management" section (family members, mode, review changes) is part of family sharing, which is not available in this release, so it does not appear.

**Version** shows the version and the build number, for example "0.5.0 · build 10". The same label is used in bug and crash reports.

**Backup and data.** Settings → Financial operations and data → **Backup and data** opens a page with three rows:
- **Export backup** ("Save all data to a file you choose"). The app first shows an estimate of the file size. If the backup would be too large to restore, it refuses and saves nothing. Tap **Choose location** to save the file. If **Ask for device lock** is on, your phone's lock check comes first.
- **Restore from backup** ("Replace current data with a backup file"). After you pick a file, the app checks it and shows how many transactions, accounts and categories it holds. **Replace and restore** replaces all current data on the phone. Restoring the same file again does not create duplicates. Repeating transactions from an older backup come back as **Ask me first**.
- **Clear all data** ("Delete every transaction, account, category and bill"). Tick **I understand this cannot be undone**, then **Delete everything**. Default categories and a Cash account are created again.
Export, restore and clear run without freezing the screen. If a backup job is still running, the app asks you to try again when it finishes.

**Rearrange categories.** Settings → Financial setup → **Categories** → **Rearrange**. Drag a main group, or a group inside a main group, into the order you want, then tap **Done**. With TalkBack, use **Move up** and **Move down**. The order is used wherever categories are listed, including the **Default** tab of the category panel.

**Report a bug.** Settings → Help and information → **Report a bug**.
1. The list shows your saved reports. Tap **New report** (the + button), or tap a saved report to edit it. **Open GitHub issues** opens the project's issues page in your browser.
2. Fill in **What happened**, **Steps to reproduce** and **What you expected**. Don't include amounts, account numbers or personal details.
3. Tap **Save** to keep it on the phone and finish later. You can keep up to 50 reports; saving one more asks before removing the oldest.
4. If a crash report exists, tick **Attach the last crash report** to include it.
5. Tap **Preview what will be shared** to see exactly the text that **Share** sends.
6. Tap **Share** and pick any app. It is sent as plain text: your words, the app version, the Android version and the phone model, plus the crash report if ticked. The app itself sends nothing.
7. **Delete** removes a saved report. **Clear all data** also deletes all saved bug reports.

**Backups are plain JSON and are not encrypted.** Anyone who can open the file can read your records. Store it privately. Bill photos are not included. **Restore from backup** replaces all current data on the phone. **Clear all data** cannot be undone.

**Backups and app versions.** A backup restores in the same version of Talenta or any newer one, including backups from older versions. A backup made by a newer version cannot be restored in an older one: the app shows "This backup was created by a newer version of the app. Please update the app first." and leaves your current data unchanged. Update Talenta, then restore again. CSV exports open in any spreadsheet, whatever the version.

<p>
<img src="images/settings.png" alt="Settings screen with currency, theme, categories, budgets, repeating and backup options" width="280">
</p>

## Help inside the app

**Settings → Help and information → Help** opens the in-app help. It follows the same layout as the main menu: **Home**, **Transactions**, **Reports**, **Accounts** and **Settings** (Settings with its own sections, such as Financial setup and Financial operations and data). Tap a group to open it and see its topics, and tap a topic to read it. **Back** goes up one level. A group that has no topics is hidden. This list always shows every topic, whatever the switches below say.

**Contextual help (i) icons.** Short (i) icons sit next to fields and screens that are easy to misread, for example Balance date on a credit card, Fixed / Variable on a repeating transaction, or the status labels on the Repeating transactions screen. Tap one to read a short explanation; it changes nothing on the screen. **Settings → Help and information → Show contextual help** switches them on or off. Tap the arrow to see five categories and tick the ones you want: **Financial concepts**, **Statuses and indicators**, **Processes and workflows**, **Fields and options** and **Privacy and permissions**. The box at the top switches all of them on or off, and the count (for example 5/5) shows how many are on. Only the (i) icons change; the Help list itself is not affected.

## Privacy and security

Your money records are personal. Talenta is built so they stay on your phone and under your control.

**Your data never leaves your phone**
- **No internet access at all.** Talenta has no network permission. Android itself stops it from connecting to the internet, so it cannot send your records anywhere, even by mistake.
- **No account, no sign-up, no cloud.** There is no Talenta server. Nobody, including the developer, can see your data.
- **No ads, analytics or tracking.** There are no third-party trackers and no ad SDKs in the app.
- **No automatic copies.** Android cloud backup and phone-to-phone transfer are turned off for Talenta. Your records are copied off the phone only when you export a backup or CSV file yourself.

**Bills and photos stay private**
- Bill text is read **on the phone**. The photo is never uploaded.
- Talenta needs **no camera, storage or location permission**. You take the photo with your camera app or pick it with the system photo picker.
- Saved bill photos are stored inside the app and **do not keep location data**.
- If a bill seems to show a card number, PIN, OTP or CVV, Talenta warns you, and card numbers are masked in the stored text.

**Your numbers are exact**
- Amounts are stored as whole paise (or cents), never as rounded decimals, so totals don't drift.
- The dashboard, budgets and reports all use the same calculation rules.

**Private mode**
- It hides private entries from everyday view, blocks screenshots and screen recording while on, and turns off when you leave the app.

**Open and checkable**
- Talenta is open source (Apache 2.0). Anyone can read the code on [GitHub](https://github.com/PintuPx/talenta) and check these claims.
- If the app crashes, it saves a crash report **on the phone only**. The report has no amounts, notes or other data you entered, and you decide whether to share it.

**What Talenta does not protect against (please read)**
- **Data in the app is not encrypted by Talenta.** Protect your phone with a screen lock: on modern Android phones, the screen lock is what keeps the phone's storage encrypted.
- **Backup files are plain JSON and are not encrypted.** Anyone who opens the file can read your records. Keep backups somewhere private, and never post them online. Encrypted backups are planned but not built.
- **Private mode is a view filter, not encryption.** Anyone who has your unlocked phone can reach your data.
- **Changing phones?** Your data does not move automatically. Export a backup on the old phone and restore it on the new one.

More detail: [privacy policy](privacy-policy.md).

## Help

- **Something wrong?** Use **Settings → Help and information → Report a bug**, or open an issue on the [GitHub issues page](https://github.com/PintuPx/talenta/issues). Please never post your financial data.
- **Every feature and where to find it:** [FEATURES.md](FEATURES.md).
- **How totals are calculated** (transfers, refunds, budgets): [ACCOUNTING_RULES.md](ACCOUNTING_RULES.md).
