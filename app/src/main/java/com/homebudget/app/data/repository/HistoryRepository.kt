package com.homebudget.app.data.repository

import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.EntityVersionEntity
import com.homebudget.app.data.db.FloatingTime
import com.homebudget.app.domain.history.AdminHistoryRow
import com.homebudget.app.domain.history.EntryHistory
import com.homebudget.app.domain.history.HistoryChange
import com.homebudget.app.domain.history.HistoryMarker
import com.homebudget.app.domain.history.HistoryRepository as HistoryRepositoryContract
import com.homebudget.app.domain.history.HistoryVersion
import com.homebudget.app.data.settings.CurrencyProvider
import com.homebudget.app.data.settings.DefaultCurrencyProvider
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.money.MoneyFormatter
import com.homebudget.app.domain.recurring.Recurrence
import com.homebudget.app.domain.recurring.RepeatingHistoryTypes
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RoomHistoryRepository @Inject constructor(
    private val db: AppDatabase,
    private val spaceProvider: SpaceProvider = SharedSpaceProvider,
    private val currencyProvider: CurrencyProvider = DefaultCurrencyProvider,
) : HistoryRepositoryContract {
    private val dao = db.entityVersionDao()

    /** Display formatting for diffs, rebuilt when the selected currency changes. Stored snapshots are untouched. */
    private val fieldFormatter: Flow<HistoryFieldFormatter> =
        currencyProvider.currencyCode.map { HistoryFieldFormatter(MoneyFormatter(it)) }

    /** Only versions from the active space, so shared view never shows private-era versions. */
    override fun observeEntity(entityType: String, entityUid: String): Flow<EntryHistory?> =
        spaceProvider.current.flatMapLatest { space ->
            dao.observeForEntityInSpace(entityType, entityUid, space == Space.PRIVATE)
        }.combine(fieldFormatter) { versions, baseFormatter ->
            if (versions.isEmpty()) return@combine null
            val lookups = lookups()
            val formatter = lookups.prepare(baseFormatter)
            EntryHistory(
                entityType = entityType,
                entityUid = entityUid,
                label = formatter.entityLabel(versions.first(), lookups.ruleLabels),
                versions = versions.mapIndexed { index, version ->
                    formatter.historyVersion(version, versions.getOrNull(index + 1))
                },
            )
        }

    override fun observeAll(
        member: String?,
        entityType: String?,
        startAt: Long?,
        endAt: Long?,
    ): Flow<List<AdminHistoryRow>> =
        dao.observeShared().combine(fieldFormatter) { storedRows, baseFormatter ->
            val lookups = lookups()
            val formatter = lookups.prepare(baseFormatter)
            // Re-sort on the normalised time: the SQL order uses the raw column, which puts seconds-based rows last.
            val rows = storedRows.sortedWith(
                compareByDescending<EntityVersionEntity> { normalizeEpochMillis(it.createdAt) }.thenByDescending { it.id },
            )
            // Bounds use the same rule as the rows so the range stays consistent (real bounds are millis and unchanged).
            val start = startAt?.let(::normalizeEpochMillis)
            val end = endAt?.let(::normalizeEpochMillis)
            val filtered = rows.filter { version ->
                val createdAt = normalizeEpochMillis(version.createdAt)
                (member.isNullOrBlank() || version.authorName.contains(member, ignoreCase = true)) &&
                    (entityType.isNullOrBlank() || version.entityType.equals(entityType, ignoreCase = true)) &&
                    (start == null || createdAt >= start) &&
                    (end == null || createdAt < end)
            }
            val versionsByEntity = rows.groupBy { it.entityType to it.entityUid }
            filtered.map { version ->
                val entityVersions = versionsByEntity.getValue(version.entityType to version.entityUid)
                val nextOlder = entityVersions.dropWhile { it.id != version.id }.drop(1).firstOrNull()
                AdminHistoryRow(
                    id = version.id,
                    entityType = version.entityType,
                    entityUid = version.entityUid,
                    entryLabel = formatter.entityLabel(version, lookups.ruleLabels),
                    member = version.authorName,
                    whenLabel = dateTime(version.createdAt),
                    dateKey = dateKey(version.createdAt),
                    version = version.version,
                    changes = formatter.diff(version, nextOlder),
                    marker = marker(version),
                    status = version.status,
                )
            }
        }

    /** Names and dates the display text needs, read once per emission. */
    private class Lookups(
        val categories: Map<String, String>,
        /** Account and person uid to name. */
        val uids: Map<String, String>,
        /** Repeating rule uid to the payee or note of its latest version. */
        val ruleLabels: Map<String, String>,
        val cycleDue: (String, Int) -> LocalDate?,
    ) {
        fun prepare(base: HistoryFieldFormatter) = base
            .withCategoryLabels(categories)
            .withUidLabels(uids)
            .withCycleDueDates(cycleDue)
    }

    private suspend fun lookups(): Lookups {
        val rules = db.recurringDao().getAll()
        val ruleUidById = rules.associate { it.id to it.uid }
        val versionsByRule = db.recurringDao().getAllVersions()
            .groupBy { ruleUidById[it.ruleId] }
            .mapValues { (_, list) -> list.sortedBy { it.effectiveFromCycle } }
        val ruleLabels = versionsByRule.mapNotNull { (ruleUid, list) ->
            val latest = list.lastOrNull()
            val text = latest?.payee?.ifBlank { latest.note }?.takeIf { it.isNotBlank() }
            if (ruleUid == null || text == null) null else ruleUid to text
        }.toMap()
        val cycleDue: (String, Int) -> LocalDate? = due@{ ruleUid, cycle ->
            val list = versionsByRule[ruleUid] ?: return@due null
            val version = list.lastOrNull { it.effectiveFromCycle <= cycle } ?: list.firstOrNull() ?: return@due null
            if (cycle < version.anchorCycle) return@due null
            runCatching {
                Recurrence.occurrence(
                    FloatingTime.fromStored(version.startAt), version.frequency, version.interval, cycle - version.anchorCycle,
                ).toLocalDate()
            }.getOrNull()
        }
        val uids = db.accountDao().getAll().associate { it.uid to it.name } +
            db.familyAllocationDao().getAllPeopleForBackup().associate { it.uid to it.name }
        return Lookups(db.categoryDao().getAll().associate { it.uid to it.name }, uids, ruleLabels, cycleDue)
    }

    private fun HistoryFieldFormatter.historyVersion(version: EntityVersionEntity, older: EntityVersionEntity?) =
        HistoryVersion(
            id = version.id,
            version = version.version,
            member = version.authorName,
            whenLabel = dateTime(version.createdAt),
            changes = diff(version, older),
            marker = marker(version),
            status = version.status,
        )

    private fun HistoryFieldFormatter.entityLabel(version: EntityVersionEntity, ruleLabels: Map<String, String>): String {
        val snapshot = Json.parseToJsonElement(version.snapshot).jsonObjectOrEmpty()
        // A repeating rule and everything stored under it is named after the rule's payee or note.
        val ruleUid = when (version.entityType) {
            RepeatingHistoryTypes.RULE -> version.entityUid
            RepeatingHistoryTypes.VERSION, RepeatingHistoryTypes.CYCLE, RepeatingHistoryTypes.PAUSE,
            RepeatingHistoryTypes.MEMBER -> (snapshot["ruleUid"] as? JsonPrimitive)?.contentOrNull
            else -> null
        }
        ruleUid?.let { ruleLabels[it] }?.let { return it }
        val label = listOf("name", "merchant", "payee", "note", "key", "memberName", "memberId", "month")
            .firstNotNullOfOrNull { key ->
                value(version.entityType, key, snapshot).takeIf { it.isNotBlank() && it != "—" }
            }
        return label ?: "${version.entityType.replace('_', ' ')} ${version.entityUid.take(8)}"
    }

    /**
     * Field changes between two stored versions, as display text (formatting never touches the stored JSON).
     * A format 1 rule snapshot is first shown as the v7 fields it maps to (D3.3); next to a format 2 header only
     * the fields both have are compared. A move between spaces also shows as a change, so it is never an
     * empty version.
     */
    private fun HistoryFieldFormatter.diff(version: EntityVersionEntity, older: EntityVersionEntity?): List<HistoryChange> {
        val newer = displayObject(version)
        val before = older?.let { displayObject(it) } ?: JsonObject(emptyMap())
        val mixedFormats = older != null && version.entityType == RepeatingHistoryTypes.RULE &&
            (version.snapshotFormat == 1) != (older.snapshotFormat == 1)
        val changes = diff(version.entityType, newer, before, commonKeysOnly = mixedFormats)
        val space = when (version.kind) {
            "MAKE_PRIVATE" -> HistoryChange("Space", "Shared", "Private")
            "MAKE_SHARED" -> HistoryChange("Space", "Private", "Shared")
            else -> null
        }
        return if (space == null) changes else (changes + space).sortedBy { it.field }
    }

    private fun HistoryFieldFormatter.displayObject(version: EntityVersionEntity): JsonObject {
        val snapshot = Json.parseToJsonElement(version.snapshot).jsonObjectOrEmpty()
        return if (version.entityType == RepeatingHistoryTypes.RULE && version.snapshotFormat == 1 && !version.deleted) {
            legacyRuleView(snapshot)
        } else {
            snapshot
        }
    }

    private fun marker(version: EntityVersionEntity): HistoryMarker = when {
        version.deleted -> HistoryMarker.DELETED
        version.kind == "RESTORE" || version.kind == "UNDO" -> HistoryMarker.RESTORED
        else -> HistoryMarker.NORMAL
    }

    private fun JsonElement.jsonObjectOrEmpty(): JsonObject = this as? JsonObject ?: JsonObject(emptyMap())

    private fun dateTime(storedTime: Long): String = historyDateTime(storedTime)

    private fun dateKey(storedTime: Long): String = historyDateKey(storedTime)
}

/**
 * Values below this are read as epoch seconds. In millis it is early 1973 (before any real history row);
 * in seconds it is the year 5138, so no real seconds value reaches it.
 */
internal const val EPOCH_SECONDS_LIMIT: Long = 100_000_000_000L

/**
 * Returns a stored history timestamp (`entity_versions.created_at` / `decided_at`) as epoch millis.
 * Rows written by the 0.1.x -> 0.2.0 upgrade stored seconds for some tables; those are scaled up here,
 * on read, so stored rows are never rewritten.
 */
internal fun normalizeEpochMillis(storedTime: Long): Long =
    if (storedTime in 1 until EPOCH_SECONDS_LIMIT) storedTime * 1000L else storedTime

private val HISTORY_DATE_TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
private val HISTORY_DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")

/** Display date and time of a stored history timestamp (seconds or millis). */
internal fun historyDateTime(storedTime: Long, zone: ZoneId = ZoneId.systemDefault()): String =
    Instant.ofEpochMilli(normalizeEpochMillis(storedTime)).atZone(zone).format(HISTORY_DATE_TIME_FORMAT)

/** `yyyy-MM-dd` key of a stored history timestamp (seconds or millis), used by the date filter. */
internal fun historyDateKey(storedTime: Long, zone: ZoneId = ZoneId.systemDefault()): String =
    Instant.ofEpochMilli(normalizeEpochMillis(storedTime)).atZone(zone).format(HISTORY_DATE_FORMAT)
