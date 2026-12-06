# Talenta user guide

Applies to version 0.3.1.

Talenta works offline and keeps your records on your phone. It starts in Individual mode. Family sharing and syncing between phones are not part of this release. Money is entered in the currency chosen in Settings.

The bottom bar has five tabs: Home, Transactions, Reports, Accounts and Settings.

The screenshots use made-up sample data and were taken before 0.2.0, so some newer controls described here are not shown in them.

## Install

1. On your phone, open the project's [Releases page](https://github.com/PintuPx/talenta/releases) and download the latest APK.
2. Open the file. If Android asks, allow your browser or file manager to install unknown apps (only for this install).
3. Open **Talenta**. It starts with a **Cash** account and a ready-made list of categories.

To update, install the new APK over the old one; your data is kept when the new APK is signed with the same key. Don't uninstall first, because uninstalling deletes the app's data. Export a backup before updating (see Settings).

## Home

Home shows your total balance, this month's income and spending, spending by category, recent transactions and your budget status. Use **Income**, **Expense** or **Transfer** to add an entry. Transfers move money between accounts and are not income or spending. **Scan bill** and **Bills** open the bill screens. At the start of a month, a card asking "Close ... now?" may appear (see Month close).

<p>
<img src="images/home.png" alt="Home screen with total balance, income and expense buttons, month summary and budget card" width="280">
</p>

## Add or edit a transaction

Choose a type, enter the amount, account and category, then save. **Save** sits right under the required fields (amount, category, account and date); the optional fields come after it. New entries start with your default account (see Accounts). Turn on **This is a refund** for money returned for a purchase. Payee suggestions appear as you type. You can add a note, pick a date and time, and set it to repeat (see Repeating transactions).

**Sums in amount fields.** Type a sum such as `150+50*2` in an amount and the app works it out (here = 250). Use + − × ÷ and brackets. While an amount field has focus, a row of keys above the keyboard gives the signs your keyboard may not show. The result replaces the sum when you leave the field or save. Sums also work for account opening balances, budget limits and amounts on bill review. If the sum is unfinished or can't be worked out, a warning appears under the field and saving is blocked until you fix it.

**Category panel.** Tap **Category** to open a panel of category icons.
- The **Recent** tab lists the categories you used last; the **Default** tab uses the order set in Settings → Categories.
- On the **Default** tab the main groups show first. Tap one to see its groups, with "All <main group>" first. **Back** goes up to the main groups, and **Back** again closes the panel.
- Tap the keyboard button (**Type to search**) to type. The list finds a main group or group by part of its name. Tap the grid button (**Show category grid**) to go back to icons.
- If nothing matches, tap **Create "…"** to open the category editor with your text filled in.
- Bill review uses the same panel for each line's group. Open a saved transaction to edit, duplicate or delete it. After a delete, **Undo** is offered.

**For (optional)** lets you assign an entry to expense members or a tag (see Expense members and tags). **History** in the top bar of an edit screen lists the earlier versions of that entry.

<p>
<img src="images/transaction-form.png" alt="New transaction form with payee suggestion chips under the payee field" width="280">
</p>

## Transactions

Search by note, payee or category. Filter by date, type, account or category, and sort by date or amount. Each day heading shows that day's spending and income. Tap a transaction to edit it.

<p>
<img src="images/transactions.png" alt="Transactions list grouped by day with search box and filter chips" width="280">
</p>

## Accounts

See each account's balance, add an account with **Add account**, or edit one with its pencil button. In the edit form, **Archived (hidden from pickers)** hides an account you no longer use; its history is kept and it is listed under **Archived**. **Delete account** works only for accounts with no records. A payment to a credit card is a transfer, not a second expense.

**Default account.** Tap **Set as default** on an account to make it the one new income, expenses and scanned bills start with; you can still change it on each entry. The default is marked "Default" in the list. Shared and private spaces each have their own default. If you archive the default account, the app asks **Choose a new default account**; pick one or tap **Skip**.

Investment accounts: money you add is recorded by transfer and is not spending. The account shows contributions, and **Update current value** lets you enter its current value, so the account shows a gain or loss.

<p>
<img src="images/accounts.png" alt="Accounts list with cash, savings and credit card balances" width="280">
</p>

## Bills

Tap **Scan bill** on Home (new bills start with your default account), then choose **Take a photo**, **Choose a photo** or **Enter manually**. Text is read on the phone; the photo is not uploaded. On the review screen, check the shop, date, total and item lines. Correct descriptions and amounts, choose groups, and exclude or add lines. Tap **Approve & add** when ready. The bill becomes expenses by group.

- **Bill text** opens the recognised lines. Pick a line to fill the shop name, or the selected item's name or amount. These are suggestions for you to check.
- If the photo seems to show a card number, PIN, OTP, CVV or card expiry, a warning suggests retaking it without that. It is a best-effort check and may miss things.
- If you change the group of an item Talenta has learned, it asks **Only this time** or **Always**. After **Always**, **Change past entries too?** can update earlier entries for that item (**Change past entries too** / **Not now**). Changes to past entries offer **Undo**.

<p>
<img src="images/bill-review.png" alt="Bill review page with shop, date, total and line items with groups" width="280">
<img src="images/bill-text.png" alt="Bill text sheet listing the recognised lines of the bill" width="280">
</p>

**Bills** on Home lists all your bills.

<p>
<img src="images/bills.png" alt="List of bills with shop, date and total" width="280">
</p>

## Budgets

Open Budgets from Settings or from the button on Reports. Add a budget for **All spending** or a **Category**, with a **Monthly limit**. You can copy the previous month's limits, see **Spending without a budget**, get a warning when you near a limit, and see about how much you can spend per day for the rest of the month. When there is enough history and no overall budget, an estimate may be shown.

<p>
<img src="images/budgets.png" alt="Budgets screen with overall budget, category budgets and spending without a budget" width="280">
</p>

## Reports

Switch between **Month** and **Year** and move between periods. The Summary shows income, expenses and saved or overspent amounts. If you have an investment account, it also shows **Invested this month** or **Invested this year**. Charts and category breakdowns open for details; **Item prices** comes from approved bill lines, including lines written in any script (for example Malayalam).

If you have added expense members or tags, a **Family shares** card lets you filter the report by **All transactions**, **Not assigned**, a member or a tag.

The download button at the top exports transactions as CSV, for this period or **All transactions**. CSV files are not encrypted.

<p>
<img src="images/reports.png" alt="Reports summary with savings rate and six-month income and expense chart" width="280">
<img src="images/reports-categories-prices.png" alt="Spending by category list and item price history chart for sugar" width="280">
</p>

## Repeating transactions

Settings, Planning, **Repeating transactions**. Add rent, salary, subscriptions or EMIs once. In **Repeat**, choose how often, including **Every 2 months** for bills such as electricity and water. Due ones are added when you open the app, and **Bills due** lists items that need you to record a payment. Amounts are fixed. Paused items are not added, and missed dates are skipped when resumed. Deleting a rule keeps transactions it already added.

<p>
<img src="images/repeating.png" alt="Repeating transactions list showing monthly rent" width="280">
</p>

## Expense members and tags

Settings, **Expense members and tags**. Add members by name and create tags. **All** is built in and includes every active member. Tap **Make inactive** on a member or tag (the app asks first): the name stays on past entries and in reports, but is not offered for new entries. Inactive ones are listed under **Inactive**, each with **Make active**. If you add the name of an inactive member, the app offers to make it active again. This is for tracking who an entry is for on this phone; it does not share data with anyone.

## Month close

Settings, **Month close**, lets you close the previous month with **Close now** or **Remind me later**. Closing is optional and never automatic. Closing or reopening a month asks first and shows the month's entries, income, spending and net; afterwards a message offers **Undo**. The reminder card on Home uses the same question. A closed month shows a notice that it is closed, and can be reopened with **Reopen month**. There is a single user in this release, and that user can still edit or delete entries in a closed month: closing marks the month as finished, it does not lock it.

## History

Settings, **History** shows saved changes to entries. It is titled "Household history" on screen and has **Filter by member**, **Filter by entry** and **Filter by date**. Each entry's own history is under **History** on its edit screen.

## Private mode

Settings, **Private mode** switch.

- When on, only private data is shown, a banner appears at the top (tap **Turn off** to end it), and screenshots and screen recording are blocked.
- It turns off by itself when the app goes to the background, and it is always off when the app starts.
- **Ask for device lock** (on by default) asks for your fingerprint or phone PIN when you turn Private mode on, when you turn **Ask for device lock** off, and before **Export backup** (a backup includes private entries). If your phone has no screen lock, you can continue without confirmation.
- On Android 9 and 10 the confirmation accepts any fingerprint or face unlock the phone offers, or your phone PIN, pattern or password.
- This is a view filter plus a confirmation step. It does not encrypt your data.

## Wallet icon and widget

The launcher icon and the home-screen widget show a wallet that reflects how much of this month's budget is left. They refresh when you leave the app.

## Settings

| Area | What is there |
|---|---|
| General | **Currency**, **Theme**, **Categories**, **Private mode**, **Ask for device lock**, **Expense members and tags** |
| Planning | **Budgets**, **Repeating transactions**, **Month close** |
| Backup & restore | **Export backup**, **Restore from backup** |
| Privacy & about | **Privacy**, **History**, **Version**, **Report a bug** |
| Danger zone | **Clear all data** |

**Rearrange categories.** Settings → **Categories** → **Rearrange**. Drag a main group, or a group inside a main group, into the order you want, then tap **Done**. With TalkBack, use **Move up** and **Move down**. The order is used wherever categories are listed, including the **Default** tab of the category panel.

**Report a bug.** Settings → Privacy & about → **Report a bug**.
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

- **Something wrong?** Use **Settings → Privacy & about → Report a bug**, or open an issue on the [GitHub issues page](https://github.com/PintuPx/talenta/issues). Please never post your financial data.
- **Every feature and where to find it:** [FEATURES.md](FEATURES.md).
- **How totals are calculated** (transfers, refunds, budgets): [ACCOUNTING_RULES.md](ACCOUNTING_RULES.md).
