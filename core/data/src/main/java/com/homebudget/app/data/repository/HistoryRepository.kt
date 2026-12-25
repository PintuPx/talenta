package com.homebudget.app.data.repository

import androidx.annotation.VisibleForTesting
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.EntityVersionEntity
import com.homebudget.app.data.db.FloatingTime
import com.homebudget.app.data.db.HistoryVersionKey
import com.homebudget.app.data.db.MemberEntity
import com.homebudget.app.di.IoDispatcher
import com.homebudget.app.domain.family.FamilyRole
import com.homebudget.app.domain.history.AdminHistoryRow
import com.homebudget.app.domain.history.EntryHistory
import com.homebudget.app.domain.history.HISTORY_PAGE_SIZE
import com.homebudget.app.domain.history.HistoryChange
import com.homebudget.app.domain.history.HistoryFilter
import com.homebudget.app.domain.history.HistoryKind
import com.homebudget.app.domain.history.HistoryKinds
import com.homebudget.app.domain.history.HistoryList
import com.homebudget.app.domain.history.HistoryMarker
import com.homebudget.app.domain.history.HistoryMember
import com.homebudget.app.domain.history.HistoryRepository as HistoryRepositoryContract
import com.homebudget.app.domain.history.HistoryVersion
import com.homebudget.app.data.settings.AppMode
import com.homebudget.app.data.settings.CurrencyProvider
import com.homebudget.app.data.settings.DefaultCurrencyProvider
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.money.MoneyFormatter
import com.homebudget.app.domain.recurring.Recurrence
import com.homebudget.app.domain.recurring.RepeatingHistoryTypes
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.withIndex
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
    private val identity: IdentityProvider = LocalIdentity,
    @IoDispatcher private val io: CoroutineDispatcher = Dispatchers.IO,
) : HistoryRepositoryContract {
    private val dao = db.entityVersionDao()

    @VisibleForTesting
    internal var parseSnapshot: (String) -> JsonElement = { Json.parseToJsonElement(it) }

    /** Display formatting for diffs, rebuilt when the selected currency changes. Stored snapshots are untouched. */
    private val fieldFormatter: Flow<HistoryFieldFormatter> =
        currencyProvider.currencyCode.map { HistoryFieldFormatter(MoneyFormatter(it)) }

    /** Only versions from the active space. On a later change of space, a loading entry with no rows comes first, at once. */
    override fun observeEntity(entityType: String, entityUid: String): Flow<EntryHistory?> =
        spaceProvider.current.withIndex().flatMapLatest { (index, space) ->
            flow {
                if (index > 0) emit(EntryHistory(entityType, entityUid, label = "", versions = emptyList(), loading = true))
                emitAll(entryHistory(entityType, entityUid, space == Space.PRIVATE))
            }
        }.flowOn(io)

    private fun entryHistory(entityType: String, entityUid: String, privateSpace: Boolean): Flow<EntryHistory?> =
        dao.observeForEntityInSpace(entityType, entityUid, privateSpace)
            .combine(fieldFormatter) { versions, baseFormatter ->
                if (versions.isEmpty()) return@combine null
                val lookups = lookups(privateSpace)
                val formatter = lookups.prepare(baseFormatter)
                val snapshots = Snapshots()
                EntryHistory(
                    entityType = entityType,
                    entityUid = entityUid,
                    label = formatter.entityLabel(versions.first(), snapshots.of(versions.first()), lookups.ruleLabels),
                    versions = versions.mapIndexed { index, version ->
                        formatter.historyVersion(version, versions.getOrNull(index + 1), snapshots)
                    },
                )
            }

    override fun observeList(filter: HistoryFilter, pages: Flow<Int>): Flow<HistoryList> =
        spaceProvider.current.flatMapLatest { space ->
            val privateSpace = space == Space.PRIVATE
            flow {
                // At once, so rows of the other space never stay on screen.
                emit(HistoryList(loading = true, privateSpace = privateSpace))
                emitAll(loadedList(filter, pages, privateSpace))
            }
        }.flowOn(io)

    /** On a later change of space, an empty list comes first, at once. */
    override fun observeMembers(): Flow<List<HistoryMember>> =
        spaceProvider.current.withIndex().flatMapLatest { (index, space) ->
            flow {
                if (index > 0) emit(emptyList<HistoryMember>())
                emitAll(members(space == Space.PRIVATE))
            }
        }.flowOn(io)

    private fun members(privateSpace: Boolean): Flow<List<HistoryMember>> {
        val household = if (privateSpace) flowOf(emptyList<MemberEntity>()) else db.memberDao().observeAll()
        return combine(dao.observeHistoryAuthors(privateSpace), household) { authors, members ->
            val currentId = currentMemberId()
            val names = LinkedHashMap<String, String>()
            members.filter { it.active }.forEach { names[it.memberId] = it.name }
            authors.forEach { names.getOrPut(it.authorId) { it.authorName } }
            names.map { (id, name) -> HistoryMember(id, if (id == currentId) YOU else name) }
                .sortedWith(
                    compareByDescending<HistoryMember> { it.id == currentId }
                        .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
                        .thenBy { it.id },
                )
        }
    }

    /** Every write, or a change of currency, reloads the loaded pages from the top; more pages are appended. */
    private fun loadedList(filter: HistoryFilter, pages: Flow<Int>, privateSpace: Boolean): Flow<HistoryList> =
        channelFlow {
            combine(dao.observeHistoryWrites(), fieldFormatter) { _, formatter -> formatter }
                .collectLatest { formatter ->
                    val loader = PageLoader(filter, privateSpace, formatter)
                    var sent = false
                    pages.collect { requested ->
                        val wanted = requested.coerceAtLeast(1)
                        if (sent && (wanted <= loader.pages || !loader.hasMore)) return@collect
                        if (sent) send(loader.result(loading = true))
                        while (loader.pages < wanted && loader.hasMore) loader.loadPage()
                        send(loader.result(loading = false))
                        sent = true
                    }
                }
        }

    private suspend fun currentMemberId(): String? = try {
        identity.current().memberId
    } catch (_: IntegrityException) {
        null
    }

    /** Parsed snapshots of one load, so each stored version is parsed once. */
    private inner class Snapshots {
        private val parsed = HashMap<Long, JsonObject>()

        fun of(version: EntityVersionEntity): JsonObject =
            parsed.getOrPut(version.id) { parseSnapshot(version.snapshot).jsonObjectOrEmpty() }
    }

    /** One load of the list: the pages read so far and what was needed to build them. */
    private inner class PageLoader(
        private val filter: HistoryFilter,
        private val privateSpace: Boolean,
        private val baseFormatter: HistoryFieldFormatter,
    ) {
        var pages = 0
            private set
        var hasMore = true
            private set

        private val rows = ArrayList<AdminHistoryRow>()
        private var beforeAt: Long? = null
        private var beforeId: Long? = null
        private val snapshots = Snapshots()
        private val knownEntries = HashSet<Pair<String, String>>()
        /** Version id to the id of the next older version of the same entry. */
        private val olderIds = HashMap<Long, Long>()
        private var loadedLookups: Lookups? = null
        private var currentId: String? = null
        private lateinit var formatter: HistoryFieldFormatter

        fun result(loading: Boolean) = HistoryList(rows.toList(), hasMore, loading, privateSpace)

        suspend fun loadPage() {
            if (loadedLookups == null) {
                val read = lookups(privateSpace)
                loadedLookups = read
                formatter = read.prepare(baseFormatter)
                currentId = currentMemberId()
            }
            val zone = ZoneId.systemDefault()
            val kind = filter.kind
            val types = kind?.let { HistoryKinds.TYPES[it].orEmpty().toList() }.orEmpty()
            // Expense, income and transfer share one stored type, told apart by the parsed snapshot.
            val byTransactionKind = kind != null && HistoryKinds.TRANSACTION in types
            var found = 0
            while (true) {
                val stored = dao.historyPage(
                    privateSpace = privateSpace,
                    allTypes = kind == null,
                    types = types,
                    authorId = filter.memberId,
                    startAt = filter.from?.atStartOfDay(zone)?.toInstant()?.toEpochMilli(),
                    endAt = filter.to?.plusDays(1)?.atStartOfDay(zone)?.toInstant()?.toEpochMilli(),
                    beforeAt = beforeAt,
                    beforeId = beforeId,
                    limit = HISTORY_PAGE_SIZE,
                )
                val older = olderVersions(stored)
                for ((index, version) in stored.withIndex()) {
                    beforeAt = normalizeEpochMillis(version.createdAt)
                    beforeId = version.id
                    val previous = olderIds[version.id]?.let { older[it] }
                    val rowKind = kindOf(version, previous)
                    if (byTransactionKind && rowKind != kind) continue
                    rows += row(version, previous, rowKind)
                    found++
                    if (found == HISTORY_PAGE_SIZE) {
                        hasMore = index < stored.lastIndex || stored.size == HISTORY_PAGE_SIZE
                        pages++
                        return
                    }
                }
                if (stored.size < HISTORY_PAGE_SIZE) break
            }
            hasMore = false
            pages++
        }

        /** The next older version of each of [stored], by id. */
        private suspend fun olderVersions(stored: List<EntityVersionEntity>): Map<Long, EntityVersionEntity> {
            val unknown = stored.filter { (it.entityType to it.entityUid) !in knownEntries }
            if (unknown.isNotEmpty()) {
                val keys = dao.historyKeys(
                    privateSpace,
                    unknown.map { it.entityType }.distinct(),
                    unknown.map { it.entityUid }.distinct(),
                )
                keys.groupBy { it.entityType to it.entityUid }.forEach { (entry, versions) ->
                    if (knownEntries.add(entry)) {
                        versions.sortedWith(
                            compareByDescending<HistoryVersionKey> { normalizeEpochMillis(it.createdAt) }
                                .thenByDescending { it.id },
                        ).zipWithNext { newer, next -> olderIds[newer.id] = next.id }
                    }
                }
            }
            val inPage = stored.associateBy { it.id }
            val wanted = stored.mapNotNull { olderIds[it.id] }
            val missing = wanted.filter { it !in inPage }
            val read = if (missing.isEmpty()) emptyMap() else dao.getByIds(missing).associateBy { it.id }
            return wanted.mapNotNull { id -> (inPage[id] ?: read[id])?.let { id to it } }.toMap()
        }

        /** A transaction snapshot without a type (a move between spaces) takes the next older version's. */
        private fun kindOf(version: EntityVersionEntity, previous: EntityVersionEntity?): HistoryKind {
            if (version.entityType != HistoryKinds.TRANSACTION) return HistoryKinds.kindOf(version.entityType, null)
            fun type(of: EntityVersionEntity) = (snapshots.of(of)["type"] as? JsonPrimitive)?.contentOrNull
            return HistoryKinds.kindOf(version.entityType, type(version) ?: previous?.let(::type))
        }

        private fun row(version: EntityVersionEntity, previous: EntityVersionEntity?, kind: HistoryKind): AdminHistoryRow {
            val snapshot = snapshots.of(version)
            val amount = if (version.entityType == HistoryKinds.TRANSACTION) {
                formatter.value(version.entityType, "amount", snapshot).takeIf { it != "—" }
            } else {
                null
            }
            return AdminHistoryRow(
                id = version.id,
                entityType = version.entityType,
                entityUid = version.entityUid,
                entryLabel = formatter.entityLabel(version, snapshot, loadedLookups?.ruleLabels.orEmpty()),
                member = if (version.authorId == currentId) YOU else version.authorName,
                whenLabel = dateTime(version.createdAt),
                dateKey = dateKey(version.createdAt),
                version = version.version,
                changes = formatter.diff(version, previous, snapshots),
                marker = marker(version),
                status = version.status,
                kind = kind,
                createdAt = normalizeEpochMillis(version.createdAt),
                amount = amount,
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

    /**
     * Names from the space being shown. Categories and people belong to both spaces; private entries can also use
     * shared accounts, so Private mode reads every account.
     */
    private suspend fun lookups(privateSpace: Boolean): Lookups {
        val rules = db.recurringDao().getAllInSpace(privateSpace)
        val ruleUidById = rules.associate { it.id to it.uid }
        val versionsByRule = db.recurringDao().getAllVersions()
            .filter { it.ruleId in ruleUidById }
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
        val accounts = db.accountDao().getAll().filter { privateSpace || !it.isPrivate }
        // Payment methods and purposes: the reader's space only.
        val methods = db.paymentMethodDao().getAll().filter { it.isPrivate == privateSpace }
        val purposes = db.purposeDao().getAll().filter { it.isPrivate == privateSpace }
        val stockItems = db.stockDao().getAllItems().filter { it.isPrivate == privateSpace }
        val uids = accounts.associate { it.uid to it.name } +
            stockItems.associate { it.uid to it.name } +
            db.familyAllocationDao().getAllPeopleForBackup().associate { it.uid to it.name } +
            methods.associate { it.uid to it.name } +
            purposes.associate { it.uid to it.name }
        return Lookups(db.categoryDao().getAll().associate { it.uid to it.name }, uids, ruleLabels, cycleDue)
    }

    private fun HistoryFieldFormatter.historyVersion(
        version: EntityVersionEntity,
        older: EntityVersionEntity?,
        snapshots: Snapshots,
    ) =
        HistoryVersion(
            id = version.id,
            version = version.version,
            member = version.authorName,
            whenLabel = dateTime(version.createdAt),
            changes = diff(version, older, snapshots),
            marker = marker(version),
            status = version.status,
        )

    private fun HistoryFieldFormatter.entityLabel(
        version: EntityVersionEntity,
        snapshot: JsonObject,
        ruleLabels: Map<String, String>,
    ): String {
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
    private fun HistoryFieldFormatter.diff(
        version: EntityVersionEntity,
        older: EntityVersionEntity?,
        snapshots: Snapshots,
    ): List<HistoryChange> {
        val newer = displayObject(version, snapshots.of(version))
        val before = older?.let { displayObject(it, snapshots.of(it)) } ?: JsonObject(emptyMap())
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

    private fun HistoryFieldFormatter.displayObject(version: EntityVersionEntity, snapshot: JsonObject): JsonObject =
        if (version.entityType == RepeatingHistoryTypes.RULE && version.snapshotFormat == 1 && !version.deleted) {
            legacyRuleView(snapshot)
        } else {
            snapshot
        }

    private fun marker(version: EntityVersionEntity): HistoryMarker = when {
        version.deleted -> HistoryMarker.DELETED
        version.kind == "RESTORE" || version.kind == "UNDO" -> HistoryMarker.RESTORED
        version.kind == "ADD_FROM_MOVE" -> HistoryMarker.ADDED_BY_MOVE
        else -> HistoryMarker.NORMAL
    }

    private fun JsonElement.jsonObjectOrEmpty(): JsonObject = this as? JsonObject ?: JsonObject(emptyMap())

    private fun dateTime(storedTime: Long): String = historyDateTime(storedTime)

    private fun dateKey(storedTime: Long): String = historyDateKey(storedTime)
}

/** How the current user is named in History. */
private const val YOU = "You"

/** The identity used where no family setup is available (e.g. tests). */
private object LocalIdentity : IdentityProvider {
    override suspend fun current() = WriteIdentity("me", YOU, FamilyRole.ADMIN, AppMode.PERSONAL)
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
