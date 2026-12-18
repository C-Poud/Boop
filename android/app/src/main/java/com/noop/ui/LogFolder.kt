package com.noop.ui

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.File
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Save

/**
 * "Logs for support" (Boop): a folder the wearer picks (Downloads, or one their Drive app syncs) where
 * Boop copies its strap log every day, and on demand. The files are the same PII-scrubbed strap logs the
 * daily debug export already writes to private storage; this only puts copies somewhere the wearer can
 * reach, so they can attach one to a chat or bug report. Nothing is uploaded by Boop.
 */
object LogFolder {
    private const val PREFS = "noop_log_folder"
    private const val KEY_TREE = "tree_uri"
    private const val PREFIX = "noop-straplog-"

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun treeUri(c: Context): Uri? = prefs(c).getString(KEY_TREE, null)?.let(Uri::parse)

    fun setTreeUri(c: Context, uri: Uri?) {
        prefs(c).edit().apply { if (uri == null) remove(KEY_TREE) else putString(KEY_TREE, uri.toString()) }.apply()
    }

    /** A readable name for the chosen folder ("Download/BoopLogs"), or null. */
    fun folderLabel(c: Context): String? = treeUri(c)?.let { runCatching {
        DocumentsContract.getTreeDocumentId(it).substringAfter(':').ifBlank { "Phone storage" }
    }.getOrNull() }

    /** Write a fresh log now (from [liveLogText] plus the rolling buffer) and copy it to the folder. */
    suspend fun saveNow(c: Context, liveLogText: String): Int {
        val files = LogExport.writeScheduledExport(c, liveLogText)
        return copyToFolder(c, files)
    }

    /** Copy [files] into the chosen folder and keep only the newest [DebugExportSettings.keepCount] days. */
    fun copyToFolder(c: Context, files: List<File>): Int {
        val tree = treeUri(c) ?: return 0
        val resolver = c.contentResolver
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        var copied = 0
        for (f in files) {
            if (!f.exists()) continue
            val mime = if (f.name.endsWith(".txt")) "text/plain" else "application/octet-stream"
            val doc = runCatching { DocumentsContract.createDocument(resolver, parent, mime, f.name) }.getOrNull() ?: continue
            val ok = runCatching { resolver.openOutputStream(doc)?.use { out -> f.inputStream().use { it.copyTo(out) } } != null }.getOrDefault(false)
            if (ok) copied++ else runCatching { DocumentsContract.deleteDocument(resolver, doc) }
        }
        prune(c, tree, DebugExportSettings.from(c).keepCount)
        return copied
    }

    /** Pure: which of [names] to delete so only the newest [keepDays] dated logs remain (oldest first). */
    fun namesToPrune(names: List<String>, keepDays: Int): List<String> {
        val ours = names.filter { it.startsWith(PREFIX) }
        val stamps = ours.map { it.removePrefix(PREFIX).substringBeforeLast('.') }.distinct().sortedDescending()
        val keep = stamps.take(keepDays).toSet()
        return ours.filter { it.removePrefix(PREFIX).substringBeforeLast('.') !in keep }.sorted()
    }

    private fun prune(c: Context, tree: Uri, keepDays: Int) = runCatching {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val docs = ArrayList<Pair<String, Uri>>()
        c.contentResolver.query(children, arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        ), null, null, null)?.use { cur ->
            while (cur.moveToNext()) {
                val name = cur.getString(1) ?: continue
                docs.add(name to DocumentsContract.buildDocumentUriUsingTree(tree, cur.getString(0)))
            }
        }
        val drop = namesToPrune(docs.map { it.first }, keepDays).toSet()
        docs.filter { it.first in drop }.forEach { runCatching { DocumentsContract.deleteDocument(c.contentResolver, it.second) } }
    }
}

/** Settings card: pick the folder, switch the daily copy on, or save a log right now. */
@androidx.compose.runtime.Composable
fun LogsForSupportCard(vm: AppViewModel) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val settings = androidx.compose.runtime.remember { DebugExportSettings.from(ctx) }
    var folder by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(LogFolder.folderLabel(ctx)) }
    var daily by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(settings.enabled) }
    var status by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    var busy by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val pickFolder = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri != null) {
            runCatching {
                ctx.contentResolver.takePersistableUriPermission(uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            }
            LogFolder.setTreeUri(ctx, uri)
            folder = LogFolder.folderLabel(ctx)
            status = null
        }
    }
    SettingsCard(
        icon = androidx.compose.material.icons.Icons.Filled.BugReport,
        title = "Logs for support",
        blurb = "Boop saves its strap log to a folder you choose, every day and whenever you tap Save. " +
            "To get help, attach the newest file in a chat. Logs have device IDs removed and never leave " +
            "your phone unless you share them.",
    ) {
        androidx.compose.foundation.layout.Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp)) {
            androidx.compose.material3.Text(
                folder?.let { "Saving to: $it" } ?: "No folder chosen yet. Downloads works well (make a BoopLogs folder there).",
                style = NoopType.footnote, color = Palette.textSecondary,
            )
            NoopButton(
                text = if (folder == null) "Choose folder" else "Change folder",
                leadingIcon = androidx.compose.material.icons.Icons.Filled.Folder,
                kind = NoopButtonKind.Secondary, fullWidth = true,
            ) { pickFolder.launch(null) }
            SettingsToggleRow(
                title = "Save a log every day",
                detail = "Around 7am, keeping the last ${settings.keepCount} days in the folder.",
                checked = daily,
                onCheckedChange = { on ->
                    daily = on; settings.enabled = on
                    DebugExportScheduler.reschedule(ctx)
                },
            )
            NoopButton(
                text = if (busy) "Saving…" else "Save log now",
                leadingIcon = androidx.compose.material.icons.Icons.Filled.Save,
                kind = NoopButtonKind.Primary, fullWidth = true, enabled = folder != null && !busy,
            ) {
                busy = true
                scope.launch {
                    val n = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        runCatching { LogFolder.saveNow(ctx, vm.ble.exportLogText()) }.getOrDefault(0)
                    }
                    status = if (n > 0) "Saved to $folder. Attach the newest noop-straplog file in a chat." else
                        "Couldn't write to that folder. Choose it again."
                    busy = false
                }
            }
            status?.let { androidx.compose.material3.Text(it, style = NoopType.footnote, color = Palette.textTertiary) }
        }
    }
}