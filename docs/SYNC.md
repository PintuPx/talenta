# Shared household sync (design)

Optional. Personal mode has no sync, no sign-in and no network use.

## Roles
| Role | Can do |
|---|---|
| Admin (exactly one) | Everything. Adds members, approves or rejects requests. Owns the household data. |
| Reviewer | Proposes new, changed or deleted transactions and purchase requests. Nothing counts until the Admin approves, except money entries at or below the Admin's approval limit (default 0, so none), which the Admin's phone approves automatically (planned for 0.11.0, owner 2026-12-02). |
| Read-only | Views data and reports. |

## Where data lives
- Every phone keeps its data in its own local database.
- Phones exchange **encrypted** files through a Google Drive folder that the Admin creates and shares with members.
- The **Admin's phone is the source of truth**. Other phones rebuild their data from the Admin's events.

## Folder layout (a log in the style of Kafka)
| File | Written by | Contents |
|---|---|---|
| `household.json` | Admin, once | Household name, Admin id, key salt, KDF parameters, an encrypted passphrase check. No financial data. |
| `member-<id>.enc` | That member only | Name, role, head offset of their partition, month segments, offsets they have consumed from other partitions, last sync time. The Admin's file also holds the roster. |
| `log-<id>-<yyyy-MM>.enc` | That member only | Their partition: numbered events for one month. |
| `snapshot.enc` | Admin only | The full household state at an offset, so a new phone can start without replaying everything. |

**Why every file has exactly one writer:** Drive has no locking, so two phones writing one file can silently lose an update.

## Events
| Kind | Partition | Meaning |
|---|---|---|
| `upsert` / `delete` | Admin | A row of household data changed (accounts, categories, transactions, budgets, repeating rules, stock items, purchase requests, learned item groups). |
| `setting` | Admin | A household setting changed (currency). |
| `proposal` | Reviewer | "Please add, change or delete this transaction" or "Please buy this". |
| `decision` | Admin | A proposal was approved or rejected, with an optional reason. |

The Admin's phone builds its events by comparing the current data with what it last published. This catches every change: edits, restores and repeating transactions.

## Sync steps
1. **App start:** upload this phone's new events and its member file, then download **only the member files**. That is enough to show every member's lag.
2. **Sync now:** download the new events from the partitions this phone reads.
   - The Admin reads every Reviewer partition: new proposals go to the Review page.
   - Other phones read the Admin partition: data changes and decisions.
3. **Applying changes on a non-Admin phone:**
   - Admin events are applied to the shared state.
   - The result is restored in one database transaction, with the same validation as a backup restore.
   - The phone's own bills and requests are kept.

**Lag:** `behind` = the Admin's head offset minus the member's consumed Admin offset. Everyone can see the member list and each member's lag. The Admin follows up personally if someone is far behind.

## Reliability (design for 0.11.0; owner, 2026-12-03)
Applies to every transport (local Wi-Fi and Google Drive). Not built yet: the sync code is present but disabled and has no tests.

**Repeats are harmless.**
- An event is identified by its partition and offset. A phone applies only events above the offset it has consumed, as whole-row upserts and deletes by the row's stable id, so the same event applied twice changes nothing.
- A proposal has a uuid. The Admin's phone keeps proposals with a unique uuid and ignores one it already has, so a proposal sent again never shows twice. A decision applied twice (same uuid) changes nothing.

**All or nothing.**
- The downloaded changes, the decisions and the new consumed offset are saved in one database transaction (the offset in the `sync_state` table), with the same validation as a backup restore. A crash, a killed app or a lost connection leaves the phone as it was, and the next run applies the same events again.
- Two sync runs never overlap on one phone.

**Upload order.**
- A phone writes its event files first and its member file (with the new head offset) last. Readers ignore events above a member's head, so a half-finished upload is invisible. The next run uploads again from the last head the transport confirmed; event files are rewritten whole, replacing a partial one.
- An upload counts only after the transport confirms it: Drive returns the saved file, or the other phone confirms the offset it saved. **Last synced** changes only after a run that fully succeeded; the app never says "synced" otherwise.

**Retries.**
- A failed step ends the run without saving half of it. Automatic retries, only while family sync is on and through the network guard: after 30 seconds, 2 minutes and 10 minutes (WorkManager, from 0.10.0), then at the next app start or **Sync now**. When Drive says it is busy and gives a wait time, the app waits that long.
- No automatic retry when the user must act: sign-in expired, folder no longer shared, wrong passphrase, damaged key. The message says what to do.

**Damaged or unreachable files.**
- One member's file that can't be reached, read, decrypted or parsed, or isn't owned by that member, is skipped with a warning; the other members still sync (see the 0.11.0 bug "one offline phone stops the whole sync"). Events after a missing one wait until the gap is filled; a phone that can't fill it starts again from the snapshot.

**Conflicts.**
- Each file has one writer and only the Admin changes household data, so two phones never write the same row.
- A Reviewer's proposal names the version it was based on. When the row changed since, Admin review shows "based on version X; current is Y" and applies only the fields the proposal changed, onto the live row (see the 0.11.0 bug "Admin Review merges onto the last history version"). When the Admin changed the same field in the meantime (owner, 2026-12-03), Admin review shows both values side by side, the current one and the proposed one, and the Admin picks one per field before approving; nothing is chosen automatically, and Approve stays off until every such field is picked. A proposal for a row the Admin deleted can only be rejected. A proposal into a closed month waits as the closed-month rule says ([ACCOUNTING_RULES.md](ACCOUNTING_RULES.md)).

**Status and recovery.**
- Settings → Family shows the last successful sync, each member's lag and the last problem in plain words, with **Retry**.
- A phone whose sync data is lost or damaged rebuilds from the snapshot and the Admin's events; its own unsent proposals are kept.

**Tests (with the 0.11.0 build):** an in-memory transport for unit tests; the same event twice; a crash between applying and saving the offset; an upload stopped before the member file; the same proposal twice; one damaged member file while others sync; no retry after an expired sign-in.

## Encryption
- **Key:** PBKDF2-HMAC-SHA256 of the household passphrase with a random 16-byte salt and 210,000 iterations, giving a 256-bit key.
- **Each file:** AES-256-GCM with a fresh 12-byte IV. The file name is bound as associated data, so a renamed or swapped file fails to decrypt.
- **The passphrase:** never leaves the phone. Members share it in person.
- **Stored key:** the derived key is stored wrapped by an Android Keystore key.
- **Not encrypted:** file names and `household.json`, which holds no financial data, are visible to Google. So are file sizes and times.

## Trust
- Files are checked against the roster. A member's files must be owned by that member's Google account, and the Admin's files by the Admin.
- Anyone the Admin shares the folder with, and who knows the passphrase, is trusted: this is designed for a family.

## Not shared
- Bill photos and bill details stay on the phone that scanned them. A shared transaction loses its link to the bill.

## Google Drive permission
Reading files that another member wrote in a shared folder needs the full Drive permission. Google classes it as restricted, which means:
- every phone sees a "Google hasn't verified this app" screen once;
- at most 100 users;
- a Google security review would be needed before a Play Store release with sync.

The Drive code sits behind the `RemoteFolder` interface, so the transport can be replaced later.
