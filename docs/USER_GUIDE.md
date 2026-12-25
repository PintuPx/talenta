# Talenta user guide

Applies to version 0.6.0.

Talenta works offline and keeps your records on your phone. It starts in Individual mode. Family sharing and syncing between phones are not part of this release. Money is entered in the currency chosen in Settings.

The bottom bar has five tabs: Dashboard, Transactions, Reports, Household and Settings. Accounts opens from **Settings → Financial setup → Accounts**, or when you tap **Total balance** on the Dashboard.

The screenshots use made-up sample data and were taken before 0.2.0, so some newer controls described here are not shown in them. Screens that changed since then, such as the Dashboard, Accounts, Repeating transactions and Settings, may look different from the screenshots.

## Install

1. On your phone, open the project's [Releases page](https://github.com/PintuPx/talenta/releases) and download the latest APK.
2. Open the file. If Android asks, allow your browser or file manager to install unknown apps (only for this install).
3. Open **Talenta**. It starts with a **Cash** account and a ready-made list of categories.

To update, install the new APK over the old one; your data is kept when the new APK is signed with the same key. Don't uninstall first, because uninstalling deletes the app's data. Export a backup before updating (see Backup and data).

## Dashboard

The Dashboard shows your total balance, this month's income and spending, spending by category, recent transactions and your budget status. An expense with item lines shows its groups and "N items". Use **Income**, **Expense** or **Transfer** to add an entry. Transfers move money between accounts and are not income or spending. **Scan bill** and **Bills** open the bill screens. At the start of a month, a card asking "Close ... now?" may appear (see Month close).

<p>
<img src="images/home.png" alt="Dashboard with total balance, income and expense buttons, month summary and budget card" width="280">
</p>

## Add or edit a transaction

Choose **Expense**, **Income** or **Transfer**. The fields you must fill come first: amount, category, account (for a transfer, **From account** and **To account**), date and time. New entries start with your default account (see Accounts). Small (i) help icons next to fields that are easy to misread open a short explanation (see Help). Then tap **Save expense**, **Save income** or **Save transfer**; on a saved entry the button says **Save changes**, with **Delete** next to it. The Save bar stays at the bottom of the screen.

**Optional information**, below the required fields, is open at first; tap its heading to close it. It has payee or payer (suggestions appear as you type), **Repeat** (see Repeating transactions), **For (optional)**, **Purpose (optional)** (expenses only, see Purposes), the note and, for an expense, the refund switch.

**Account on an expense.** The **Account** list also offers your payment methods, listed under their accounts (see Payment methods). One tap records the account and the method, and the field then shows the method with "From" and the account below it. An account with active methods is only a heading; a credit card, gift card or reloadable card, and an account without an active method, can be chosen itself. Income and transfers list accounts only.

- A new expense starts with your default account and its default method, or its only active method. A credit card without a default method starts as the card alone; gift cards and reloadable cards are never filled in for you. If the account has several methods and none is the default, **Account** is empty and you choose.
- On a refund every account can be chosen itself, so a method is optional.
- An expense you saved earlier keeps its account and method until you choose another. A method that is now inactive or no longer linked is marked **Inactive** or **Not linked**.

**Sums in amount fields.** Type a sum such as `150+50*2` in an amount and the app works it out (here = 250). While an amount field has focus, a row of keys above the keyboard gives + − × ÷, brackets and delete; the row goes away when you close the keyboard. The result shows inside the field, and replaces the sum when you leave the field, open the category panel or another picker, or save. Sums also work for account opening balances, budget limits and amounts on bill review. If the sum is unfinished or can't be worked out, a warning appears under the field and saving is blocked until you fix it.

**Category panel.** Tap **Category** to open a panel of category icons.
- The **Recent** tab lists the categories you used last; the **Default** tab uses the order set in Settings → Financial setup → Categories.
- On the **Default** tab the main groups show first. Tap one to see its groups, with "All <main group>" first. **Back** goes up to the main groups, and **Back** again closes the panel.
- Tap the keyboard button (**Type to search**) to type. The list finds a main group or group by part of its name. Tap the grid button (**Show category grid**) to go back to icons.
- If nothing matches, tap **Create "…"** to open the category editor with your text filled in. This is not offered when you pick the group of an item line.
- Item lines and bill review use the same panel.

**Refunds.** Turn on **This is a refund** (the last optional field) for money returned for a purchase. The line under the switch says what it will do, and Save says **Save refund**. You can turn it off again. While it is off, the info button next to it explains refunds.

**For (optional)** lets you assign an entry to expense members or a tag (see Expense members and tags). A tag shows how many active members it has, for example "Fam (3)". The amount is split equally; when it doesn't divide evenly, the extra paisa goes to the first selected members in member order.

**Edit, duplicate and delete.** Tap a saved transaction to edit it. After a delete, **Undo** is offered; it also brings back who the entry was for. **History** in the top bar lists the earlier versions of the entry. The **Duplicate transaction** button starts a copy. A copy keeps the payment method only if it is active and linked to the account, and the purpose only if it is active; otherwise a note says it wasn't copied. The **More actions** button (three dots) offers **Make private** or **Move to shared** (see Move an entry between private and shared). If you have unsaved changes, it first asks **Discard changes?**. If you save the copy without changing anything, the app asks first, for example "Duplicate this expense on …?".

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

**Quantity and rate.** Type `5*30` in a line's amount (5 at 30 each) and the line becomes 150 with quantity 5. You can also tap the item button on a line to open the item sheet: **Quantity**, **Rate**, **Unit** (pcs, pack, kg, g, L or ml) and **Amount (what you paid)**. Type a quantity and a rate to work out the amount, or a quantity and an amount to work out the rate. **Clear quantity** removes the quantity, rate and unit and keeps the amount. Tap **Done** to apply. With Household stock on, the same sheet shows the line's stock item (see [Household stock](#household-stock)). If you type `5*30` in the amount of an expense that has no lines, it becomes one line.

**Missed item.** If the lines add up to less than the total when you save, the app asks **Add a Missed item?** for the difference and names the group it will use. Choose **Add and Save**, **Add** (to check it first) or **Cancel**. If the lines add up to more than the total, you can **Use the lines' total** or **Cancel**.

Item lines can't be used on a refund or a repeating entry. Once an expense has item lines, the refund switch and **Repeat** are unavailable ("Remove the item lines first.").

## Expenses from a scanned bill

An expense made from a scanned bill shows a **Bill** card: shop, receipt number, date, account, bill total and the bill's lines, with the lines of this expense marked "this expense". The type, amount, category, account, payment method, purpose, date, time and payee come from the bill, so you can't change them here. Tap **Edit bill** to change them. **For** and the note can still be changed here.

You can't delete one of these expenses on its own. Remove its lines with **Edit bill**, or delete the whole bill from **Bills**.

## Transactions

Search by note, payee, category or item name. Filter by date, type, account or category, and sort by date or amount. The list shows one month; tap **All time** for all entries. Each day heading shows that day's spending and income. With a category filter, the day headings, the totals and sorting by amount count only the matching item lines of an expense; the row still shows the whole expense. Tap a transaction to edit it.

<p>
<img src="images/transactions.png" alt="Transactions list grouped by day with search box and filter chips" width="280">
</p>

## Accounts

**Settings → Financial setup → Accounts** opens a page of sections. Tapping **Total balance** on the Dashboard opens it too, and **Back** returns to where you came from. At the top, **Total balance** adds up your accounts ("Across included accounts"); what you owe on credit cards lowers it. Below it are three sections. The first two show how many accounts they hold and their balance:

- **Bank Accounts**: Cash, Savings, Current, Investment and Other accounts.
- **Credit Cards**: your credit cards.
- **Cards, Vouchers & Rewards**: gift cards, reloadable cards, vouchers and reward points. Tap it to open or close it.

Tap a section to open its list; **Back** returns to the page. In a list, tap an account to open its page, add one with **Add account**, or edit one with its pencil button. The page shows the **Current balance**, its payment methods and **Transactions**, which lists the account's transactions; **Edit account** is in the ⋮ menu. This works for credit cards too. In the edit form, **Archived (hidden from pickers)** hides an account you no longer use; its history is kept and it is listed under **Archived**. **Delete account** works only for accounts with no records. **Include in total balance** decides whether the account counts in Total balance. A payment to a credit card is a transfer, not a second expense.

The amount beside a section adds up all its accounts, also those left out of Total balance.

Tap **+** to add a bank or cash account, credit card, gift card, reloadable card, voucher or reward program.

If you change an account's type and repeating transactions use that account, the app asks **Move repeating entries?** and lists them. Choose the account to **Move to**, then **Move and change type**, or **Cancel**.

**Default account.** Tap **Set as default** on an account to make it the one new income, expenses and scanned bills start with; you can still change it on each entry. The default is marked "Default" in the list. Shared and private spaces each have their own default. If you archive the default account, the app asks **Choose a new default account**; pick one or tap **Skip**. A gift card or reloadable card can't be the default account, but you can choose one on an entry.

Investment accounts: money you add is recorded by transfer and is not spending. The account shows contributions, and **Update current value** lets you enter its current value (for a date, including that day's transfers), so the account shows a gain or loss. Transfers dated after the day you saved the value are added to it, so they are not hidden. A bill can't be paid from an investment account.

**Credit cards.** Choose **Add account** in **Credit Cards** (or pick the type **Credit card** when adding an account) to open the card setup screen, **Add credit card** (**Edit credit card** for an existing one).
- **Card details:** **Name**, **Credit limit (optional)** and **Type**.
- **Opening balance:** **Amount owed when you started** (enter 0 if nothing; it is not counted as an expense) and **Balance date**, the day that amount was correct. With a balance date, an entry dated earlier shows a warning.
- **Billing cycle** (optional): **Statement day** and **Payment due after** (days after the statement). Set both or leave both empty. With both set, the card shows its next due date.
- **Payment preferences** (optional): a **Default payment account**, chosen from your Cash, Savings, Current or Other accounts. You can pick a different one when you record a payment.
- **Include in total balance**, **Archived (hidden from pickers)** and **Delete account** work as for other accounts.
- Tap **Save Credit Card** to finish. If you change the type to another one, the typed values carry over to the account form.

In the list, a card with a billing cycle shows its statement: "Statement due" and the date (or "Was due" once the date has passed), the **Statement balance** and what is **Left to pay**. **Owed now** also counts newer purchases. A card without a statement day shows only the amount owed. **Edit** and **Set as default** are in the card's ⋮ menu.

Talenta works these figures out from your entries, so they can differ from the bank's when an entry, a fee or interest is missing. A refund after the statement day lowers Owed now, not Left to pay. Once nothing is owed on the card, it shows **No balance due** and Left to pay is 0.

**Record payment.** Tap **Record payment** on a card to pay it off. This opens a transfer titled **Record payment**. The card is shown with its statement figures. One of them, **Cycle spending**, is the net spending of the last closed statement's cycle (purchases less refunds). It is not the amount left to pay. Choose **Paid from** (the account the money leaves) and the **Payment type**: **Statement due** suggests what is left to pay on the last statement, **Full outstanding** everything owed today. You can change the amount. Then save. It is an ordinary transfer, so it is not counted as spending. Talenta records the payment; it does not send money.

If the same amount was paid from the same account to the same card in the 24 hours before, the app asks before it saves another.

**Repeat this payment** opens a new repeating transfer to the card. With a **Variable** amount you also choose the payment type, and the amount is worked out again each time it is due. A repeating card payment always asks first; it cannot be switched to **Automatically add**. One you had already set to add automatically keeps working for the same card; if you point it at another card, it asks first. If you change an account into a credit card, automatic transfers into it switch to **Ask me first**. If an earlier date of an entry still pays a card, add or skip that date before you choose **Automatically add**.

**Gift cards and reloadable cards** hold money, so they count in Total balance unless you turn off **Include in total balance**. A card's page shows its **Remaining value** instead of Current balance. Add a name, the remaining value and, if you know it, the expiry date. An expired card is marked **Expired** and counts until you archive it. Open a card and use its menu to **Edit**, **Archive** or **Restore** it. **Delete** is offered only for a card that was never used.

**Reload.** On a reloadable card, tap **Reload** and choose where the money comes from:

- **From an account**: a transfer from that account to the card.
- **From outside**: income on the card, in the income category you choose.

**Repeat this reload** sets up future reloads. When one is due, the card shows **Due** and **Reload** is filled in from the schedule. To top up in between, choose **Record a different reload**: the scheduled one stays due until you record or skip it. In a shared family, only the Family Admin can record a scheduled reload in the shared space.

**Vouchers** are a record of a benefit, not money: they never change a balance, budget or report. Add a name and, if you like, the shop, value and dates. Use **Mark as used** with the date you used it. Vouchers are listed as Active, Used, Expired and Archived. Don't enter voucher codes or PINs.

**Reward Points** lists your reward programs with their points. Points are not money and programs are not added together. Tap a program, then **Update points**, to enter a new balance with its date. **Make inactive** keeps a program you no longer use.

Deleting a voucher or reward program asks first; its History stays.

<p>
<img src="images/accounts.png" alt="Accounts list with cash, savings and credit card balances" width="280">
</p>

### Payment methods

A payment method is how you paid from an account, such as a UPI app or a debit card. It holds no money and changes no balance or total. Investment accounts have none.

- **Add.** Open an account's page and tap **Add** under **Payment methods** (not offered on an archived account). Enter a **Name**, choose a **Type** (**UPI**, **Card**, **Wallet app**, **Net banking**, **Cash** or **Other**; a label only), tick the accounts under **Available for accounts**, and tap **Save payment method**.
- **Default.** Tick **Make default for** the account to have this method filled in on new expenses and bills from it. An account has at most one default; a new one replaces the old.
- **Edit.** Tap the method on an account's page. A method must keep at least one account.
- **Inactive.** Turn **Active** off and save. It is no longer offered, expenses that have it keep it, and it stops being a default. Turning it on again doesn't bring the default back.
- **Delete.** **Delete payment method** works only if no expense or bill uses it, now or in History.
- A method left without any account is listed on the Accounts page under **Not linked to an account**.

Private and shared payment methods are kept apart, like accounts.

## Bills

Tap **Bills** on the Dashboard, then **Add bill**, or tap **Scan bill** on the Dashboard (new bills start with your default account). Choose **Take a photo**, **Choose a photo** or **Enter manually**. Text is read on the phone; the photo is not uploaded. On the review screen, check the shop, date, total and item lines. Correct descriptions and amounts, choose groups, and exclude or add lines. Tap **Approve & add** when ready. The bill becomes one expense per group. Use **Save draft** to finish later.

- **Sideways or upside-down bills:** Talenta tries to turn the photo upright when it reads it, and saves it that way. If the photo still lies the wrong way, tap **Rotate** to turn it a quarter turn and read it again; it asks first if you have filled in or changed the bill.
- **Receipt no. (optional)** records the number printed on the bill. It shows in the Bills list and on the bill card.
- **Payment method and purpose:** **Paid from** lists payment methods under their accounts, as on an expense, and **Purpose (optional)** is below. On **Approve & add** or **Update expenses** both go on every expense of the bill, replacing a value set on one of them.
- **Quantity:** as on an expense, you can type `5*30` in a line's amount, or tap the item button on the line to set quantity, rate and unit.
- **Missed item:** if the included lines add up to less than the bill total, approving asks **Add a Missed item?** (**Add and Approve**, **Add** or **Cancel**). If they add up to more, you can **Use the lines' total**.
- **Bill text** opens the recognised lines. Pick a line to fill the shop name, or the selected item's name or amount. These are suggestions for you to check.
- If the photo seems to show a card number, PIN, OTP, CVV or card expiry, a warning suggests retaking it without that. It is a best-effort check and may miss things.
- If you change the group of an item Talenta has learned, it asks **Only this time** or **Always**. After **Always**, **Change past entries too?** can update earlier entries for that item (**Change past entries too** / **Not now**). Changes to past entries offer **Undo**. A bill with an entry in a closed month is skipped as a whole. If one of the changed bills or entries was changed later, or its month was closed later, **Undo** changes nothing and says why.

**Changing an approved bill.** Open it from **Bills**, or with **Edit bill** on one of its expenses. Make your changes and tap **Update expenses**. The bill's expenses are updated rather than added again, and who they are for and any note you typed are kept. If a group no longer has any lines, its expense is removed.

Editing an approved bill never adds an item to stock by itself. If you include, add or rename an item that isn't counted in stock, you may be asked **Add items to stock?** Items counted after the bill date aren't offered. Tick the items to add and tap **Add to stock**. **Save without adding** also saves your changes but adds nothing to stock. Closing the question saves nothing and keeps your changes on the page. If you correct the name or quantity of an item that is already counted, stock follows. A line that is already counted is not offered again, so it counts only once. Another line for the same item counts as a separate purchase, so don't add a line that is already on the bill.

While Household stock is off, moving a bill to the other space, or renaming, regrouping or leaving out a counted item, can take it out of stock. Turning Household stock on again doesn't bring it back.

Reading or rotating the photo of an approved bill keeps your lines, the date and the total. New lines are added as left out; include the ones you want. A line whose name or amount you corrected may appear again as left out.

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

If you have added expense members or tags, a **Family shares** card lets you filter the report by **All transactions**, **Not assigned**, a member or a tag. An inactive member shows as "Riya (inactive)", and a tag's total still includes its inactive members.

The download button at the top exports transactions as CSV, for this period or **All transactions**. In the CSV file, an expense with item lines has one row per line. CSV files are not encrypted.

<p>
<img src="images/reports.png" alt="Reports summary with savings rate and six-month income and expense chart" width="280">
<img src="images/reports-categories-prices.png" alt="Spending by category list and item price history chart for sugar" width="280">
</p>

**Spending by payment method** shows one line for each method used in the month or year: the net amount, then spent, refunds and the number of transactions. Credit card, gift card, reloadable card and Cash expenses without a method are listed under the account's name, and other expenses without a method under **Not set**. Net is spent minus refunds, and the lines add up to the period's expenses. Income and transfers are not counted; the people filter applies. Tap a line to see its expenses.

### Purposes

A purpose says what an expense belongs to, such as a trip or a home project, across categories. It changes no category, amount or balance. An expense has at most one.

- **Set it.** On an expense, under **Optional information**, tap **Purpose (optional)**. Choose one, or type a new name and tap **Create "…"**. **Clear** removes it. A new purpose is saved at once, even if you discard the expense.
- **The list.** In Reports, tap **Purposes**. **Add** creates one. Each shows the dates of its first and last expense. The ⋮ menu has **Rename**, **Make inactive** or **Make active**, and **Delete**. A purpose used by an expense or bill, now or in History, can't be deleted; make it inactive.
- **The page.** Tap a purpose to see **Net cost**, **Spent**, **Refunds**, the net amount **By category** (main groups) and the **Expenses**, for **All dates** or **Choose dates**.

Private and shared purposes are kept apart, like accounts.

## Repeating transactions

Settings, Financial operations and data, **Repeating transactions**. Add rent, salary, subscriptions or EMIs once: tap **Add** on the Repeating transactions screen, or choose **Repeat** when adding a transaction.

- **Repeat** offers Every day, Every week, Every 2 weeks, Every month, Every 2 months (for bills such as electricity and water), Every 3 months and Every year.
- **Bill date** (not for income, optional): how many days before the due date the bill usually arrives. Before that day the entry shows as Forecast; from it, as Open until it is due.
- **Fixed / Variable:** Fixed is the same amount every time. Variable is an amount that changes, such as a power bill; you type it each time and the estimate only fills the box first.
- **When due:** **Ask me first** (the default) waits for you to add the entry on its due date. **Automatically add** adds it, dated its due date, when you open the app on or after that day, if only one date is due; if several are due, it asks you instead. It needs a fixed amount, and a private entry is added only in Private mode. A repeating credit card payment always asks first (see Accounts). Rules from older versions become **Ask me first**, and a notice says so once ("Repeating transactions now ask first").
- **Editing a rule** keeps its history. The app tells you the date the change applies from, for example "From Tue, 5 Jan 2027: ...", and earlier dates keep their old details, including any still open.
- **Pause** stops a rule; **Resume** starts it again. Nothing is due while it is paused.
- **Deleting a rule** keeps the transactions it already added. If entries are still waiting, you choose **Keep them** or **Skip them**.
- Entries that fall in a closed month wait until you reopen it.

- A repeating transaction has no payment method or purpose. While **Repeat** is on, the form says "You can set these on each added expense."

### Repeating calendar

The Repeating transactions screen shows a month calendar and a list below it. A date with items shows a number: how many there are, or **9+** above nine. Its colour is that of the most urgent status on that date, in this order: Overdue (Late), Open (Not received), Forecast, Paid (Received), Skipped, Paused. The key under the calendar shows the colours. Use the arrows to change month, tap a date to pick it, and tap **Today** to come back.

- **Today:** the list is titled "Upcoming Items" and has groups **Overdue**, **Coming Soon**, **Within One Week**, **Within One Month** and **Within One Year**. Tap a group heading to open or close it. Several overdue dates of one rule are shown as one row, for example "3 overdue", which you can open to see each date.
- **A date in the past:** "History view". **A date in the future:** "Forecast view". The groups are then **On This Date**, **Following 7 Days**, **Following 30 Days** and **Following Year**.
- Each row shows the name, the due date, the bill date if there is one, the amount (or "about" the estimate, or "Variable amount") and a status: Forecast, Open, Overdue, Paid, Skipped or Paused (Received, Not received and Late for income). The **(i)** icon in the top bar explains them while "Statuses and indicators" help is on (see Help). While a snoozed reminder waits, **Snoozed** shows beside the status.
- Tap a row to open its details. From there you can **Raise transaction** (or **Add to current month**), **Skip** a date, **Undo skip**, **Open transaction** once it is paid, or **Edit repeating transaction**.
- When the app starts with entries waiting, a message with **Review** opens the calendar.
- After you delete a repeating entry, its paid and skipped dates stay in the calendar.

### Reminders

- **Remind me** (on the repeat form) offers **Off**, **On the day**, **1 day before**, **3 days before** and **7 days before**. It covers the bill date and the due date; if both fall on the same day, you get one reminder. A change applies from the next cycle. Paid and skipped cycles don't change.
- **When they arrive.** Reminders are set for 09:00. The phone's alarm is inexact, so a reminder can come somewhat later than its time, or not at all. One that can't be shown on its day is skipped.
- **What a notification shows.** For a shared entry, the payee (or your note, or the category) and the date; the app doesn't add the amount. For a private entry, only "A repeating entry is coming up"; a locked phone that hides sensitive notification content shows the same. Tapping a notification never adds an entry.
- **Snooze.** Once a reminder has been shown, open the cycle's details and choose **Tomorrow**, **In 3 days** or **Next week**. Choices after the due date are hidden, and on the due date there are none. Once the entry is overdue (income: late), only **Tomorrow** is offered. A **Snoozed** label shows when you'll be reminded again. The status doesn't change. A waiting snooze is cancelled if you turn Remind me off for that date, pause the entry, or move the due date to before the snoozed day.
- **Notifications off.** Android 13 and later ask for your permission when you first turn on Remind me. While notifications are off, reminders are not shown; your choice is still saved, and the dates still show in the app. **Open settings** under Remind me takes you to the phone's settings.

<p>
<img src="images/repeating.png" alt="Repeating transactions list showing monthly rent" width="280">
</p>

## Household

The Household tab opens the **Shopping list** and, while **Household stock** is on, **Stock**.

Turning Household stock off hides the Stock row and keeps what you saved: turn it on again and your stock is back. The shopping list works either way. The switch is in **Settings → Financial setup → Household stock**.

## Shopping list

A list of things to buy. It works with Household stock on or off, and adding something to it never records an expense.

- **Add:** tap **Add item**. Only the name is needed. Quantity with its unit, category, priority and **Buy by date** are optional; a new item starts as **Needed**.
- **Edit:** tap the item.
- **Delete:** open the item and tap the bin. The app asks first, and **Undo** brings the item back as it was.
- **Priority:** **Must buy** for essentials, **Needed** for the usual things, **Nice to have** for what can wait. It has its own icon and colour, and changes nothing else.
- **Buy by date:** the list shows **Today** when the date is today or has passed, and **This week** when it is 1 to 7 days ahead. A later date shows only inside the item.
- **Icons:** each row has its category's icon; an item without a category has a basket.
- **Search and filters:** search by name, and tap a priority to see only those items. Both work together, and the count says how many of your items match. **Clear filters** shows everything again.
- **Buy several at once:** tick the items and tap **Create expense (2)**. The expense opens with one line per item and no prices, and nothing changes until you save it. An item someone removed from the list in the meantime is left out, and the app says so.
- **After you save it:** bought items leave the list. If you planned 5 kg and bought 3 kg, 2 kg stay on it. An item stays as it was if its line has no quantity or a unit that can't be compared. The message says how many items were bought and how many are still on the list. A line you remove before saving stays on the list.
- **Bought without the list:** when a new expense, or a bill you approve for the first time, has items that are on the list, the app asks **Take 2 bought items off the list?** The purchase is already saved, whatever you answer.

## Household stock

Keeps track of what you have at home. It is off until you turn on **Household stock** on the **Track stock** screen. Turning it off hides stock and suggestions; what you saved is kept, and the shopping list still works.

**Which purchases count:** on the same screen, switch on the categories to track. Groceries is on at first. A group follows its category unless you change it. Only purchases added after you switch a category on are counted. If you switch it off, its items and amounts stay, but new purchases no longer change them.

- **Add an item:** tap **+** and enter what you have now. No expense is recorded. If the name is already in your stock, that item opens instead. An archived item with that name comes back with its earlier records.
- **Items from purchases:** a new name in a tracked category becomes a new item, and the app asks whether it is one. Choose **Verify**, **Same as another item** (another name for something you already have) or **Not a stock item**.
- **Same as another item:** purchases of both then count for one item. If you had counted both, the app asks how much you have now, of both together. **Skip** uses the later count. Archived items are not offered.

### Amounts and statuses

- **Out of stock:** nothing left. **Low stock:** at or below the item's low stock level, or the estimate has reached 0, shown as "May have run out". **In stock:** above that level. **Not counted:** there is no count yet.
- **About** means an estimate. With a daily use, the app lowers the amount day by day after your last count. It can differ from what is on the shelf, so correct it with **Set stock**.
- **Unknown** means there is no usable amount yet. It is never shown as 0.
- **Check quantity:** a purchase has no quantity, or its unit can't be compared with the item's unit, so it was not added. Correct the purchase, or use **Set stock**.

### Find and sort

Search by name, or tap **Low stock** or **Out of stock**. Sort by stock, name or priority. Sorting by stock compares only amounts of the same kind: 1.5 kg comes above 900 g, but litres are never compared with kilograms. Unknown amounts always come last.

### Change the stock

Tap an item to open it. The three dots, or a long press, open a menu: **View details**, **Set stock**, **Edit daily use**, **Add to shopping list** and **Mark out of stock**.

- **Set stock:** enter what you have now, or 0 if nothing is left. It corrects the stock and records no expense.
- **Wasted** and **Returned** take an amount off. They change no expense, so record a refund separately.
- **Mark out of stock** sets the item to 0 and puts it on the shopping list. **Undo** reverses both.
- An item is on the shopping list only once. If you had typed the same name there yourself, that entry stays as it is.
- **Archive** hides an item from the list and suggestions and keeps its history.
- A small mark on expense and bill lines, in categories you track, shows which stock item a line belongs to, or **New item**. Tap it to open the item details, where **Choose another item** and **Not a stock item** change that. The line is linked when you save.
- **A bill line that is not in stock:** a line you left out when the app asked "Add items to stock?" shows no stock mark. Open its item details: **Not in stock** offers **Add to stock**, which links it to the item with that name or sets up a new one, and **Choose another item**. The purchase counts once, after you save the bill, and the app doesn't ask about that line again.
- **Marked "Not a stock item" by mistake?** Open the line's item details and tap **Add to stock**. An item you had before comes back with its records. If the category isn't tracked, the app says **Purchases don't update this item**. For a new one, enter what you have now; the app never fills in a quantity from the purchase. This is done at once, even if you don't save the expense, and your shopping list stays as it is. You can also add the name with **+** on the Stock list.

### Daily use and how long it lasts

Enter how much you use a day, or how many days the stock will last, and the app works out the other. For example, 5 kg at 500 g a day lasts 10 days. A changed use counts from the day you change it. The app never guesses your use from what you buy.

With a daily use, the item also shows when it will run out and when to buy more. If you also set **Keep enough for**, it suggests how much to buy.

### Suggestions

Lists items to buy within 7 days. An item without a daily use appears when it is at or below its low stock level. Items already on the shopping list, and items in categories you don't track, are left out.

Nothing is ticked at first. Tick the items you want, change a quantity with **-** and **+** or by tapping it, then tap **Add selected to shopping list**. This changes no stock and records no expense. **Set quantity** means the app can't work out how much to buy: add a daily use and **Keep enough for**, or type a quantity.

Suggestions assume steady use and don't consider expiry dates.

## Move an entry between private and shared

Open a saved transaction, tap **More actions** (three dots) and choose **Make private** (or **Move to shared** when the entry is already private). The app asks first:
- **Make this entry private?** It will show only in Private mode and leave shared balances, budgets and reports. Its people and item lines move with it.
- **Move this entry to shared?** It will show in shared balances, budgets and reports. Its people and item lines move with it.
- An entry that is part of a scanned bill moves together with the bill and its other entries, and the dialog lists them. The bill photo, lines and receipt number move with it.
- An entry or bill moved to private keeps its shared account. You can't choose a different shared account for it.

Confirm with **Make private** or **Move to shared**, or tap **Cancel**. The app shows "Moved to private" or "Moved to shared", and the entry's **History** records the move. An entry added by a repeating transaction, or one in a closed month, can't be moved; the app says why. An entry that uses a private payment method or purpose can't move to shared until you change it (a purpose can also be cleared).

## Expense members and tags

Settings, Financial setup, **Expense members and tags**. This is for tracking who an entry is for on this phone; it does not share data with anyone.

- **Members:** fill in **Member name** and tap **Add**. A new member goes last.
- **Tags:** fill in **Tag name** and tap **Add tag**. **All** is built in and includes every active member.
- **Tag cards:** the name shows the number of active members, for example "Fam (3)". Tap a member on the card to add them to the tag or take them out. An inactive member who is on the tag stays as "Riya (inactive)" and can't be switched. A card with no active members says **No members yet** or **No active members**.

**Member order.** With two or more members, tap **Rearrange** beside **Members**.

- Long-press a row and drag it, or drag its handle. With TalkBack, use **Move up** and **Move down**. Inactive members are listed too.
- **Done** saves the order. The close button (**Cancel rearranging**) or Back keeps the old one.
- The order is used for the For chips, tag cards, the Reports member filter and the extra paisa of an equal split. Saved shares don't change when you rearrange; an entry saved or edited afterwards uses the new order.

**Inactive members and tags.** Tap **Make inactive** on a member or tag; the app asks first.

- A member stays on past entries and in reports, but isn't offered for new entries, and is taken off any repeating transactions.
- A tag isn't listed in Reports or offered for new entries while inactive. Past entries don't change.
- Both are listed under **Inactive**, each with **Make active**.
- If you add the name of an inactive member or tag, the app says it already exists and offers, for example, **Make Riya active again** or **Cancel**.

## Month close

Settings, Financial operations and data, **Month close**, lets you close the previous month with **Close now** or **Remind me later**. Closing is optional and never automatic. Closing or reopening a month asks first; closing shows the month's entries, income, spending and net. Afterwards a message offers **Undo**. The reminder card on the Dashboard uses the same question.

A closed month is locked: its entries can't be added, changed or deleted (**Clear all data** and **Restore from backup** still replace everything.) Its entries open read-only with a notice. To make changes, use **Reopen month**. If you pick a date in a closed month for another entry, the app asks you to pick a date in an open month.

## History

Settings, Financial operations and data, **History** shows saved changes, newest first, under **Today**, **Yesterday** or the date. Each row shows the kind (with its icon), the name (with the amount for an expense, income or transfer), up to two changed fields and how many more there are, who made the change and the time. A row also says when the entry was **Deleted**, **Restored after deletion**, or is **Pending** or **Rejected**. Tap a row to see that entry's history. Each entry's own history is also under **History** on its edit screen, including its item lines. Older changes load as you scroll.

- **Kind.** Tap **All**, **Expense**, **Income**, **Transfer**, **Account**, **Category**, **Budget**, **Bill**, **Repeating**, **Month close**, **Members**, **Payment method**, **Purpose**, **Voucher**, **Reward program**, **Stock item** or **Shopping item** above the list. Investment values are under **Account**, remembered item categories under **Category**, and who an expense is for and tags under **Members**.
- **Filter icon** (top bar). Choose a **Member** (the person who made the change; offered only when there is more than one) and a **Date range**: **Any date**, **Last 7 days**, **Last 30 days** or **Custom range**, picked on a calendar. Nothing changes until you tap **Apply filters**. **Clear** resets both and also waits for **Apply filters**; closing the sheet drops your choices. The number on the icon counts these two filters.
- **Private mode.** In Private mode, History shows private changes only; otherwise it shows shared changes only. Categories, month close, members, tags and remembered item categories have no private version, so a change to them made in Private mode shows in History only outside Private mode.

## Private mode

Settings, Preferences and security, **Private mode** switch.

- When on, only private data is shown, a banner appears at the top (tap **Turn off** to end it), and screenshots and screen recording are blocked.
- It turns off by itself when the app goes to the background, and it is always off when the app starts.
- **Ask for device lock** (on by default) asks for your fingerprint or phone PIN when you turn Private mode on, when you turn **Ask for device lock** off, and before **Export backup**, **Restore from backup** and **Clear all data**. If the confirmation is old or you left the app, it may be asked again at **Replace and restore** or **Delete everything**. If your phone has no screen lock, you can continue without confirmation.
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
| Financial setup | **Accounts**, **Currency**, **Categories**, **Expense members and tags**, **Household stock** |
| Financial operations and data | **Budgets**, **Repeating transactions**, **Month close**, **History**, **Backup and data** |
| Preferences and security | **Theme**, **Private mode**, **Ask for device lock** |
| Help and information | **Show contextual help**, **Help**, **Report a bug**, **Privacy**, **Version** |

A section with nothing in it is hidden. The "Household management" section (family members, mode, review changes) is part of family sharing, which is not available in this release, so it does not appear.

**Version** shows the version and the build number, for example "0.6.0 · build 12". The same label is used in bug and crash reports.

**Backup and data.** Settings → Financial operations and data → **Backup and data** opens a page with three rows:
- **Export backup** ("Save all data to a file you choose"). The backup is one compressed `.zip` file. The app first shows an estimate of its size. If the backup would be too large to restore, it refuses and saves nothing. Tap **Choose location** to save the file.
- **Restore from backup** ("Replace current data with a backup file"). You can pick a `.zip` backup or an older `.json` backup. After you pick a file, the app checks it and shows how many transactions, accounts and categories it holds. **Replace and restore** replaces all current data on the phone. Restoring the same file again does not create duplicates. Repeating transactions from an older backup come back as **Ask me first**.
- **Clear all data** ("Delete all your records on this phone"). Tick **I understand this cannot be undone**, then **Delete everything**. Default categories and a Cash account are created again.

If **Ask for device lock** is on, your phone's lock is asked before **Export backup**, **Restore from backup** and **Clear all data**. If the confirmation is old or you left the app, it may be asked again at the dialog's final button (**Replace and restore** or **Delete everything**). For **Export backup**, the app instead shows "Backup not saved: confirm with your fingerprint or phone PIN first" after you choose the location; start the export again.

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

**Backups are compressed, not encrypted.** A backup is one `.zip` file, and anyone who can open it can read your records. Store it privately. Bill photos and saved bug reports are not included. **Restore from backup** replaces all current data on the phone. **Clear all data** cannot be undone.

**Backups and app versions.** A backup restores in the same version of Talenta or any newer one, including backups from older versions (older `.json` backups too). Talenta 0.5.0 and older cannot open a `.zip` backup, so update the app before you restore one. A backup made by a newer version cannot be restored in an older one: the app shows "This backup was created by a newer version of the app. Please update the app first." and leaves your current data unchanged. Update Talenta, then restore again. CSV exports open in any spreadsheet, whatever the version.

<p>
<img src="images/settings.png" alt="Settings screen with currency, theme, categories, budgets, repeating and backup options" width="280">
</p>

## Help inside the app

**Settings → Help and information → Help** opens the in-app help. It follows the same layout as the main menu: **Dashboard**, **Transactions**, **Reports**, **Household** and **Settings** (Settings with its own sections, such as Financial operations and data; the Accounts topics are under Financial setup). Tap a group to open it and see its topics, and tap a topic to read it. **Back** goes up one level. A group that has no topics is hidden. This list always shows every topic, whatever the switches below say.

**Search help.** Type a word in the field above the list. The results change as you type and cover all topics, whatever group is open: topics with your words in the title come first, then those that have them in the text. Each result shows where it is in the menu. Tap one to read it; **Back** returns to the results. If nothing matches, you see **No results**. Clear the field to see the list again. The search works offline, and what you type is not kept after you close Help.

Step-by-step articles cover the main tasks, such as setting up accounts, recording an expense, refund or transfer, and paying a credit card.

**Contextual help (i) icons.** Short (i) icons sit next to fields and screens that are easy to misread, for example Balance date on a credit card, Fixed / Variable on a repeating transaction, or the status labels on the Repeating transactions screen. Tap one to read a short explanation; it changes nothing on the screen. **Settings → Help and information → Show contextual help** switches them on or off. Tap the arrow to see five categories and tick the ones you want: **Financial concepts**, **Statuses and indicators**, **Processes and workflows**, **Fields and options** and **Privacy and permissions**. The box at the top switches all of them on or off, and the count (for example 5/5) shows how many are on. Only the (i) icons change; the Help list itself is not affected.

## Privacy and security

Your money records are personal. Talenta is built so they stay on your phone and under your control.

**Your data stays on your phone unless you share it**
- **No internet access at all.** Talenta has no network permission. Android itself stops it from connecting to the internet, so it cannot send your records anywhere, even by mistake.
- **No account, no sign-up, no cloud.** There is no Talenta server. Nobody, including the developer, can see your data.
- **No ads, analytics or tracking.** There are no third-party trackers and no ad SDKs in the app.
- **Two permissions for reminders.** Showing notifications, asked for when you first turn on Remind me, and starting after a phone restart, to set the reminders again. Reminders are made on your phone.
- **No automatic copies.** Android cloud backup and phone-to-phone transfer are turned off for Talenta. Your data is only copied off the phone when you export or share it yourself.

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
- **Backup files are not encrypted.** A backup is a compressed `.zip` file (older ones are plain `.json`), and anyone who opens it can read your records. Keep backups somewhere private, and never post them online. Encrypted backups are planned but not built.
- **Private mode is a view filter, not encryption.** Anyone who has your unlocked phone can reach your data.
- **Changing phones?** Your data does not move automatically. Export a backup on the old phone and restore it on the new one.

More detail: [privacy policy](privacy-policy.md).

## Help

- **Something wrong?** Use **Settings → Help and information → Report a bug**, or open an issue on the [GitHub issues page](https://github.com/PintuPx/talenta/issues). Please never post your financial data.
- **Every feature and where to find it:** [FEATURES.md](FEATURES.md).
- **How totals are calculated** (transfers, refunds, budgets): [ACCOUNTING_RULES.md](ACCOUNTING_RULES.md).
