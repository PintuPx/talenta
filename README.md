# Talenta

**A free, private household budget app for Android.** Track income, expenses and account balances, scan shop bills into grouped expenses, set budgets and see clear reports. It works **fully offline**: no ads, no account, no internet access. Your records stay on your phone.

**[⬇ Download the latest APK](https://github.com/PintuPx/talenta/releases/latest)** · **[📖 User guide](docs/USER_GUIDE.md)** · Android 8.0 or newer · Current version 0.6.0 (pre-release, not on Google Play yet)

<p>
<img src="docs/images/home.png" alt="Dashboard with balance and budget" width="200">
<img src="docs/images/transaction-form.png" alt="Adding an expense" width="200">
<img src="docs/images/bill-review.png" alt="Reviewing a scanned bill" width="200">
<img src="docs/images/reports.png" alt="Monthly report" width="200">
</p>

## What you can do

### Everyday money
- **Income, expenses and transfers** with exact amounts. Edit, duplicate, or delete with Undo.
- **Items on one expense:** split a payment into item lines, each with its own group, amount and optional quantity, for example 5 × ₹30. A missed item check helps the lines match the total.
- **Refunds** that reduce your spending instead of counting as income.
- **Accounts:** cash, savings, current, credit card and **investment** accounts. A card payment is a transfer, not a second expense.
- **Categories with groups** (for example Groceries › Vegetables). Payee suggestions as you type.
- **Search, filter and sort** your transactions by text (including item names), type, account, category or date.
- **Family members and tags:** mark who an expense was for and split it equally. This is local to your phone.
- **Payment methods and purposes:** record how an expense was paid, such as a UPI app or a debit card, and group expenses across categories, such as a trip. Reports show both.
- **Gift cards, reloadable cards, vouchers and reward points**, with reloads and expiry dates.
- **Sums in amount fields** (`150+50*2`), a **category panel** with Recent and Default tabs and search, a **default account**, and **rearranging categories**.
- **Report a bug** in the app: write, save, preview and share it as plain text.

### Shop and stock
- **Shopping list** with priority and a Buy by date; tick items and open them as an expense.
- **Household stock** (off until you turn it on): purchases update what you have at home, with days left and what to buy next.

### Scan shop bills
- Take a photo or pick one, and Talenta **reads the bill on your phone**: shop, date, total and item lines.
- **Review page:** check each line, then approve. Talenta creates **one expense per group**, and learns your groups over time.
- **Bill card:** each of those expenses shows its bill, with **Edit bill** to change it.
- **Receipt numbers**, and **Keep for warranty** so a bill isn't deleted by mistake.
- Warns you if a bill shows a card number, PIN, OTP or CVV.

<p>
<img src="docs/images/bills.png" alt="Bills list" width="200">
<img src="docs/images/bill-text.png" alt="Picking text from a bill" width="200">
<img src="docs/images/transactions.png" alt="Transactions list" width="200">
<img src="docs/images/accounts.png" alt="Accounts" width="200">
</p>

### Plan and understand
- **Monthly budgets**, overall or per category. You get a warning at 80%, an "over" mark at 100%, and the amount you can spend per day.
- **Smart budget suggestion** based on your recent spending.
- **Reports** by month or year: income, expenses, savings rate, trend chart and category drill-down.
- **Item price history** from your bills and item lines, per kg, L or piece where a quantity is given, for example how the price of sugar changed.
- **Repeating transactions:** daily, weekly, monthly, every 2 months, yearly and more.
- **Reminders** on the day or 1, 3 or 7 days before a repeating entry is due, with snooze.
- **Credit card statements:** the last statement's balance, what is left to pay and the due date.
- **Month close:** lock a finished month; reopen it to make changes.
- **History:** see every earlier version of an entry.
- **Wallet widget and app icon** that empty as you use your monthly budget.
- **CSV export** for spreadsheets, and **backup and restore** of all your data.

<p>
<img src="docs/images/budgets.png" alt="Budgets" width="200">
<img src="docs/images/reports-categories-prices.png" alt="Category breakdown and item prices" width="200">
<img src="docs/images/repeating.png" alt="Repeating transactions" width="200">
<img src="docs/images/settings.png" alt="Settings" width="200">
</p>

*Screenshots use made-up sample data and were taken before 0.2.0, so some newer controls are not shown.*

## Your data is private

- **No internet permission.** Android itself blocks Talenta from going online, so it cannot send your data anywhere.
- **No account, no server, no ads, no analytics, no tracking.**
- **No automatic copies.** Cloud backup and phone-to-phone transfer are off. Data leaves the phone only when you export it.
- **Bills are read on the phone.** No camera, storage or location permission is needed, and saved photos keep no location data.
- **Reminders are made on the phone.** They use two Android permissions: showing notifications, asked for when you first turn on Remind me, and starting after a phone restart, to set the reminders again. The app never adds the amount to a notification; for a shared entry without a payee it shows your note.
- **Private mode** hides private entries and blocks screenshots.
- **Open source**, so anyone can check these claims.

**Please know the limits:** Talenta does not encrypt its data or its backup files, so use a phone screen lock and keep backups private. Full details are in the [user guide](docs/USER_GUIDE.md#privacy-and-security).

## Install

1. On your phone, open the [latest release](https://github.com/PintuPx/talenta/releases/latest) and download the `.apk` file.
2. Open it. If Android asks, allow your browser or file manager to install apps (only for this install).
3. Open **Talenta**. It starts with a Cash account and ready-made categories.

To update, install the new APK over the old one; don't uninstall first, because that deletes your data. Export a backup before updating.

The 0.3.0 features were checked by the owner on a real phone (2026-11-30).

## Release plan

A plan, not a promise; details and priorities are in [docs/FEATURES.md → Release plan](docs/FEATURES.md#release-plan).

| Release | Focus |
|---|---|
| **0.2.0** | Investments, family members and tags, Private mode, change history, month close |
| **0.2.1** | Fixes: Scan bill reads two-line GST bills, "For" people field, Android 9-10 Private mode, History dates, posted bills after deleting entries |
| **0.3.0** | Faster entry: sums in amount fields, a category panel with icons and typing (Recent and Default order), rearrange categories, default account, repeat every 2 months, in-app bug report you can share by email or WhatsApp |
| **0.3.1** | Fixes: category panel steps, Save under the required fields, search boxes keep every letter, day totals in Transactions, family members made active or inactive, month close asks first; no database change |
| **0.4.0** | Add items to a new expense: one expense with many item lines (a blocking item), quantities like 5 × ₹30 with price per unit and the bill behind each price, a check for missed items, a clearer expense screen with Save always at hand, receipt numbers on bills, keep a bill for warranty so it can't be deleted, expenses from a scanned bill changed only through the bill, bill updates that keep each expense, a question before saving an unchanged copy of an entry; one database update; module step 1 |
| **0.5.0** | Repeating entries that keep their history and ask before adding, a repeating calendar screen, move an entry between private and shared, a redesigned Accounts screen, a credit card setup screen and a card payment screen, a full-width Add line, short help on easy-to-misread fields, a regrouped Settings screen, and most open fixes; one database change |
| **0.6.0** (current) | A shopping list that turns into an expense; household stock with days left, when to buy again and how much; reminders before repeating entries are due, with snooze; payment methods (how a purchase was paid) linked to your accounts; purposes that group expenses across categories, such as a trip; gift cards, reloadable cards, vouchers and reward points on Accounts; credit card statement amount, amount left to pay and cycle spending, a warning before a repeated card payment, and a suggested amount for repeating card payments; the fixes planned for 0.5.1 (member order, members and tags screen, sideways bill photos, History filters) and module steps; smaller, compressed backup files; one database change |
| **0.7.0** | A new Dashboard, the Financial Overview: spending compared with the same days of last month, money held, investments and card debt shown separately, budget, upcoming payments and your top five categories; "No income recorded" instead of a loss; no database change planned for it |
| **0.8.0** | Everyday entry and editing bills: quick drafts and planned entries you confirm, Review later, bill discounts and extra charges, photos of warranty bills kept in the backup |
| **0.9.0** | Settings and app actions in History, a fixed Add button on the Dashboard, transactions grouped by shop, a better month close, link an expense to a tag, quantities read from bill photos and item prices per 100 g or per litre |
| **0.10.0** | Money planning: planned card reloads you confirm, expected spending, income and savings for the month, a mode badge with the app version, a page per shop, a What's new note after each update, password-protected backup, Dashboard cards you choose; accessibility and code style checks in tests |
| **0.11.0** | Family sharing between phones over local Wi-Fi, roles and approvals (swipe to approve or reject, an optional amount below which members' entries count straight away) |
| **0.12.0** | Optional encrypted Google Drive sync, household requests on the shopping list, deleting bill photos after approval, an optional app lock |
| **0.13.0** | Money tools: fuel mileage per vehicle, money lent and borrowed, more account types including your own, fixed deposits and loans, a calculator in amount fields, balance corrections with a reason, tax paid on bills with a totals check before saving |
| **0.14.0** | Payments and item names: share a payment into the app, pay a bill in parts, item names in English and Malayalam |
| **0.15.0** | Organise and tidy: archive old years, price checks, number and date format, export and import the category list |
| **0.16.0** | People on entries: "For" starts with All, people on transfers, split by amount or percent, @name in notes, who paid and settling up, people on bill and expense lines, an emoji or your own picture as a category icon |
| **0.17.0** | Performance: faster totals, lists and start-up, measured on large made-up data |
| **0.18.0** | Fast search; bills with several pages, photos on any entry |
| **0.19.0** | Budgets and goals: weekly and custom budgets, warning levels, carry forward, month comparison, savings goals |
| **Before 1.0** | App name decision, Google Play beta |

Work order: **blocking (P0) items first, then features**; bugs ship in patches or with the feature that changes their code, and security issues in the earliest release. Want to help? See [CONTRIBUTING.md](CONTRIBUTING.md).

## More information

- **Feature reference (what the app does, where to find it):** [docs/FEATURES.md](docs/FEATURES.md)
- **Status, pending work and limitations:** [docs/STATUS.md](docs/STATUS.md) · **Changes:** [CHANGELOG.md](CHANGELOG.md)
- **License:** [Apache-2.0](LICENSE)
- **Third-party licenses:** [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)
- **Architecture and database schema:** [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)
- **Accounting rules and formulas:** [docs/ACCOUNTING_RULES.md](docs/ACCOUNTING_RULES.md)
- **Applying your branding:** [docs/BRANDING.md](docs/BRANDING.md)

## For developers

### Tech stack

Kotlin 2.4.21 · AGP 9.5.3 (built-in Kotlin) · Gradle 9.8.2 · Jetpack Compose (BOM 2026.12.00, Material 3) ·
Hilt 2.61 · Room 2.8.5 · KSP 2.3.15 · Navigation Compose 2.10.2 (type-safe routes) · DataStore 1.3.0 ·
kotlinx.serialization 1.13.0 · ML Kit Text Recognition 16.0.1 (bundled, on-device) · ExifInterface 1.4.2 ·
JUnit 4, Robolectric 4.18.1, Compose UI Test.

SDK levels:
- **minSdk 26** (Android 8.0)
- **targetSdk 36**, which Google Play has required for new apps and updates since 31 Aug 2026
- **compileSdk 37.1**, which the Compose libraries require

All versions are listed in [gradle/libs.versions.toml](gradle/libs.versions.toml).

### Requirements

- JDK 17 or newer (AGP 9.5 needs at least 17)
- Android SDK with `platforms;android-37.1`, `build-tools;36.1.0` and `platform-tools`
- Android Studio (a 2026.2.x release that supports AGP 9.5), or the command line

`local.properties` (git-ignored) must point to your SDK:

```properties
sdk.dir=C\:/path/to/Android/Sdk
```

### Build and test from the command line

```bash
./gradlew :app:assembleDebug          # debug APK  -> app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:testDebugUnitTest      # JVM unit + Robolectric (Room, Compose UI) tests
./gradlew :app:lintDebug              # Android lint
./gradlew :app:connectedDebugAndroidTest   # instrumented tests (needs a device or emulator)
./gradlew :app:bundleRelease          # release AAB -> app/build/outputs/bundle/release/app-release.aab
```

On Windows, use `gradlew.bat` or run `./gradlew` from Git Bash.

The debug build uses the application ID suffix `.debug`, so it can be installed alongside a release
build.

### Release signing

Release builds are signed only when `keystore.properties` exists in the project root. That file is
git-ignored. Never commit it or the keystore.

```properties
storeFile=/absolute/path/to/upload-keystore.jks
storePassword=...
keyAlias=upload
keyPassword=...
```

To create an upload key (once, then keep it backed up safely):

```bash
keytool -genkeypair -v -keystore upload-keystore.jks -alias upload -keyalg RSA -keysize 2048 -validity 10000
```

Use **Play App Signing**: Google holds the app signing key, and this keystore is only the upload key.
Without `keystore.properties`, `bundleRelease` produces an **unsigned** AAB that Play won't accept.

### Before the first Play upload

1. ~~Set `APP_ID` and `APP_NAME`~~ Done: `com.talenta.finance` / Talenta. Bump `APP_VERSION_CODE` and
   `APP_VERSION_NAME` in `gradle.properties` for each release. The application ID can never change after
   the first upload.
2. Apply the final branding (see `docs/BRANDING.md`).
3. Create the upload key and `keystore.properties`.
4. Run the instrumented tests on an emulator or device.

### Building the APK yourself

Create `keystore.properties` (see "Release signing"), then run `gradlew assembleRelease`. The file is `app/build/outputs/apk/release/app-release.apk`. Updates keep data only when signed with the same key.

## License

Talenta is licensed under the [Apache License 2.0](LICENSE). Third-party libraries keep their own licenses; see [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md). Google ML Kit text recognition is free to use but not open source.
