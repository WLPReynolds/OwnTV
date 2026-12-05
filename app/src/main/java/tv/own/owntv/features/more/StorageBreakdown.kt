package tv.own.owntv.features.more

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.tv.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.room.useReaderConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import tv.own.owntv.core.database.OwnTVDatabase
import tv.own.owntv.ui.theme.StageColors
import tv.own.owntv.ui.theme.stageAccent
import tv.own.owntv.ui.theme.stageText
import tv.own.owntv.ui.stage.StageTile
import tv.own.owntv.ui.theme.mpx
import java.io.File
import java.util.Locale

/*
 * STORAGE BREAKDOWN (diagnostic). Where the app's share of the TV's storage goes: the database split
 * into live channels, movies, series, the guide and the search index, then the image cache, downloads
 * kept in app storage, and everything else. English only, like the guide's timing readout: it is a
 * tool for deciding what to trim, not a finished screen.
 *
 * The bundled SQLite has no dbstat table, so a table's on-disk size can't be read directly. Instead
 * each table's stored bytes are added up (every column of every row), and the database file's real
 * size is shared out in proportion. Indexes and page overhead are spread the same way, so the parts
 * are estimates ("~") that add up to the true total.
 */

/** One line of the breakdown: what it is, its estimated size, and how many rows it holds. */
internal class StoragePart(val label: String, val bytes: Long, val rows: String?)

internal class StorageReport(
    val databaseBytes: Long,
    val databaseParts: List<StoragePart>,
    val imageCacheBytes: Long,
    val downloadsBytes: Long,
    /** Files outside the database the app keeps on purpose, each measured on its own (see [measureStorage]). */
    val fileParts: List<StoragePart>,
    val otherBytes: Long,
) {
    val totalBytes get() = databaseBytes + imageCacheBytes + downloadsBytes + fileParts.sumOf { it.bytes } + otherBytes
}

/** Which part of the breakdown a table belongs to; null for everything else. */
private fun groupOf(table: String): String? = when {
    "_fts" in table -> "Search index"
    table == "channels" -> "Live channels"
    table == "movies" -> "Movies"
    table == "series" || table == "seasons" || table == "episodes" || table == "series_sort_order" -> "Series"
    table.startsWith("epg_") || table == "tv_provider_programs" -> "Guide"
    else -> null
}

/** The guide's programmes by age, in the order measured: not yet finished, the last day, older. */
private val GUIDE_AGES = listOf("Upcoming", "Past day", "Older past")
private const val DAY_MS = 24L * 60 * 60 * 1000

/** Catch-up schedule rows are stored under guide ids at or below this (core ArchiveGuidePlan.storeId). */
private const val ARCHIVE_STORE_MAX_ID = -1_000_000_000L

private val GROUP_ORDER = listOf("Live channels", "Movies", "Series", "Guide", "Search index", "Everything else")

internal suspend fun measureStorage(context: Context, db: OwnTVDatabase): StorageReport = withContext(Dispatchers.IO) {
    val dbFile = context.getDatabasePath(OwnTVDatabase.NAME)
    val databaseBytes = listOf("", "-wal", "-shm").sumOf { File(dbFile.path + it).length() }

    // Stored bytes and rows per table. Text and blobs by their byte length, numbers by their text form
    // (close enough to their stored width for a share), plus a few bytes a row for its header.
    class TableStat(val name: String, val rows: Long, val bytes: Double)
    var freeBytes = 0L
    // The guide's programmes by age, to see what keeping less of the past would save. Index =
    // [GUIDE_AGES]; per bucket: rows, stored bytes, and rows from the providers' catch-up schedules.
    val ageRows = LongArray(GUIDE_AGES.size)
    val ageBytes = DoubleArray(GUIDE_AGES.size)
    val ageArchiveRows = LongArray(GUIDE_AGES.size)
    val now = System.currentTimeMillis()
    val stats = db.useReaderConnection { conn ->
        // Pages freed by deletes stay inside the file (nothing VACUUMs it); SQLite reuses them for new
        // rows but never hands them back to the TV. Counted exactly, and kept out of the shares below
        // so a big deletion doesn't make every remaining part look larger than it is.
        suspend fun pragma(name: String) = conn.usePrepared("PRAGMA $name") { st -> if (st.step()) st.getLong(0) else 0L }
        freeBytes = runCatching { pragma("freelist_count") * pragma("page_size") }.getOrDefault(0L)
        val tables = conn.usePrepared(
            "SELECT name, sql FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%'",
        ) { st ->
            buildList {
                while (st.step()) {
                    val sql = if (st.isNull(1)) "" else st.getText(1)
                    // A virtual table (FTS) keeps its data in its shadow tables, which are listed too.
                    if (!sql.startsWith("CREATE VIRTUAL", ignoreCase = true)) add(st.getText(0))
                }
            }
        }
        tables.mapNotNull { table ->
            val columns = conn.usePrepared("PRAGMA table_info(`$table`)") { st ->
                buildList { while (st.step()) add(st.getText(1)) }
            }
            if (columns.isEmpty()) return@mapNotNull null
            val payload = columns.joinToString(" + ") { "IFNULL(length(CAST(`$it` AS BLOB)), 0)" }
            if (table == "epg_programmes") {
                // Upcoming = not yet finished. Catch-up schedule rows live in guide stores of their
                // own, at ids of minus a billion and below (core ArchiveGuidePlan.storeId).
                conn.usePrepared(
                    "SELECT CASE WHEN stopMs > ? THEN 0 WHEN stopMs > ? THEN 1 ELSE 2 END, " +
                        "COUNT(*), TOTAL($payload), TOTAL(sourceId <= ?) FROM epg_programmes GROUP BY 1",
                ) { st ->
                    st.bindLong(1, now)
                    st.bindLong(2, now - DAY_MS)
                    st.bindLong(3, ARCHIVE_STORE_MAX_ID)
                    while (st.step()) {
                        val b = st.getLong(0).toInt().coerceIn(0, GUIDE_AGES.size - 1)
                        ageRows[b] = st.getLong(1)
                        ageBytes[b] = st.getDouble(2) + ageRows[b] * (columns.size + 4.0)
                        ageArchiveRows[b] = st.getDouble(3).toLong()
                    }
                }
            }
            conn.usePrepared("SELECT COUNT(*), TOTAL($payload) FROM `$table`") { st ->
                if (!st.step()) null
                else {
                    val rows = st.getLong(0)
                    TableStat(table, rows, st.getDouble(1) + rows * (columns.size + 4.0))
                }
            }
        }
    }

    val allBytes = stats.sumOf { it.bytes }.coerceAtLeast(1.0)
    val usedBytes = (databaseBytes - freeBytes).coerceAtLeast(0L)
    val byGroup = stats.groupBy { groupOf(it.name) ?: "Everything else" }
    fun rowsOf(vararg tables: String) = tables.sumOf { t -> stats.firstOrNull { it.name == t }?.rows ?: 0L }
    val parts = GROUP_ORDER.mapNotNull { group ->
        val tablesInGroup = byGroup[group] ?: return@mapNotNull null
        val share = tablesInGroup.sumOf { it.bytes } / allBytes
        val rows = when (group) {
            "Live channels" -> count(rowsOf("channels"), "channels")
            "Movies" -> count(rowsOf("movies"), "movies")
            "Series" -> count(rowsOf("series"), "series") + ", " + count(rowsOf("episodes"), "episodes")
            "Guide" -> count(rowsOf("epg_programmes"), "programmes")
            else -> null
        }
        val part = StoragePart(group, (usedBytes * share).toLong(), rows)
        if (group != "Guide") listOf(part)
        else listOf(part) + GUIDE_AGES.indices.filter { ageRows[it] > 0 }.map { b ->
            val fromArchive = ageArchiveRows[b].takeIf { it > 0 }?.let { ", " + count(it, "from catch-up schedules") }.orEmpty()
            StoragePart("   " + GUIDE_AGES[b], (usedBytes * ageBytes[b] / allBytes).toLong(), count(ageRows[b], "programmes") + fromArchive)
        }
    }.flatten() + listOfNotNull(
        StoragePart("Unused space", freeBytes, null).takeIf { freeBytes > 0 },
    )

    val imageCacheBytes = dirSize(File(context.cacheDir, "image_cache"))
    val downloadsBytes = dirSize(File(context.getExternalFilesDir(null) ?: context.filesDir, "OwnTV"))
    val dataDir = context.filesDir.parentFile
    // The app's private folder (database, cache, files) and its folder in shared storage (downloads and
    // the external cache live under it), which Android counts in the app's data too.
    val everything = (dataDir?.let(::dirSize) ?: 0L) +
        (context.getExternalFilesDir(null)?.parentFile?.let(::dirSize) ?: 0L)

    // Files kept outside the database, by what writes them. The guide download is each guide source's
    // whole XMLTV, kept uncompressed in the cache so a later match can top up programmes without
    // downloading it again (EpgRepository); a portal source keeps its JSON guide the same way.
    val cache = context.cacheDir
    fun cacheFiles(match: (String) -> Boolean) = cache.listFiles { f -> f.isFile && match(f.name) }.orEmpty()
    val guideFiles = cacheFiles { (it.startsWith("epg_") && (it.endsWith(".xmltv") || it.endsWith(".xmltv.tmp"))) || it.startsWith("portal_epg_") }
    val recordingScratch = cacheFiles { it.startsWith("owntv-dash-") }
    val fileParts = listOf(
        StoragePart("Guide download (cached)", guideFiles.sumOf { it.length() }, if (guideFiles.isEmpty()) null else count(guideFiles.size.toLong(), if (guideFiles.size == 1) "file" else "files")),
        StoragePart("Timeshift buffer", dirSize(File(context.noBackupFilesDir, "timeshift")), null),
        StoragePart("Channel logo art", dirSize(File(cache, "tv-live-logo-art")), null),
        StoragePart("Lists export", dirSize(File(cache, "remote-backup-export")), null),
        StoragePart("Recording scratch", recordingScratch.sumOf { it.length() }, null),
    )
    val otherBytes = (everything - databaseBytes - imageCacheBytes - downloadsBytes - fileParts.sumOf { it.bytes }).coerceAtLeast(0L)

    // Only what holds something, but the guide download always (it is the line being looked for).
    StorageReport(databaseBytes, parts, imageCacheBytes, downloadsBytes,
        fileParts.filter { it.bytes > 0 || it.label.startsWith("Guide") }, otherBytes)
}

private fun count(n: Long, what: String) = String.format(Locale.ROOT, "%,d %s", n, what)

/** Every file under [dir], following no links. */
private fun dirSize(dir: File): Long =
    if (!dir.exists()) 0L else dir.walkTopDown().onEnter { !java.nio.file.Files.isSymbolicLink(it.toPath()) }
        .filter { it.isFile }.sumOf { it.length() }

private fun megabytes(bytes: Long): String = when {
    bytes >= 1_000_000_000L -> String.format(Locale.ROOT, "%.1f GB", bytes / 1_000_000_000.0)
    bytes >= 10_000_000L -> String.format(Locale.ROOT, "%d MB", bytes / 1_000_000L)
    else -> String.format(Locale.ROOT, "%.1f MB", bytes / 1_000_000.0)
}

/** The tile on the About page: measured each time the page opens (a few seconds on a large playlist). */
@Composable
internal fun StorageBreakdownTile(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val db: OwnTVDatabase = koinInject()
    val report by produceState<StorageReport?>(null) { value = runCatching { measureStorage(context, db) }.getOrNull() }
    val accent = stageAccent.accent
    StageTile(modifier.width(1000.mpx)) {
        Column {
            Row(horizontalArrangement = Arrangement.spacedBy(12.mpx)) {
                Text("Storage on this TV", style = stageText(22, 800), color = StageColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                report?.let { Text(megabytes(it.totalBytes), style = stageText(22, 800), color = accent, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            val r = report
            if (r == null) {
                Text("Measuring…", style = stageText(16, 500), color = StageColors.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.mpx))
            } else {
                StorageLine("Database", megabytes(r.databaseBytes), null, strong = true)
                r.databaseParts.forEach { StorageLine("   " + it.label, "~" + megabytes(it.bytes), it.rows) }
                StorageLine("Image cache", megabytes(r.imageCacheBytes), null, strong = true)
                StorageLine("Downloads in app storage", megabytes(r.downloadsBytes), null, strong = true)
                r.fileParts.forEach { StorageLine(it.label, megabytes(it.bytes), it.rows, strong = true) }
                StorageLine("Other files", megabytes(r.otherBytes), null, strong = true)
            }
        }
    }
}

@Composable
private fun StorageLine(label: String, size: String, detail: String?, strong: Boolean = false) {
    Row(Modifier.padding(top = 4.mpx), horizontalArrangement = Arrangement.spacedBy(10.mpx)) {
        Text(label, style = stageText(15.5f, if (strong) 700 else 500), color = if (strong) StageColors.Text else StageColors.Muted,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(330.mpx))
        Text(size, style = stageText(15.5f, 700), color = StageColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(150.mpx))
        detail?.let { Text(it, style = stageText(15.5f, 500), color = StageColors.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
}
