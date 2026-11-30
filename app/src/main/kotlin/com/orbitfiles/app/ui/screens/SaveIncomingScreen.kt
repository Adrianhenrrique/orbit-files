package com.orbitfiles.app.ui.screens

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.SdCard
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.orbitfiles.app.AppContainer
import com.orbitfiles.app.data.IncomingShare
import com.orbitfiles.app.ops.OpKind
import com.orbitfiles.app.ui.components.FileIcon
import com.orbitfiles.app.ui.components.InputDialog
import com.orbitfiles.app.ui.components.ListRow
import com.orbitfiles.app.ui.components.SectionHeader
import com.orbitfiles.core.FileCategory
import com.orbitfiles.core.FileOps
import com.orbitfiles.core.Formatters
import com.orbitfiles.core.JournalEntry
import com.orbitfiles.core.NaturalComparator
import com.orbitfiles.core.OperationCancelledException
import com.orbitfiles.core.Progress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One thing to be saved: a content URI from another app, or shared plain text. */
data class IncomingItem(val uri: Uri?, val text: String?, val name: String, val size: Long?)

private fun stamp(): String = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(Date())

/**
 * Reads names and sizes of what was shared. Refuses URIs that point into this app's own
 * private storage (a hostile app could otherwise use us to leak the vault to public folders).
 */
fun resolveIncoming(context: Context, share: IncomingShare): List<IncomingItem> {
    val text = share.text
    if (text != null) {
        val base = FileOps.sanitizeName(share.subject?.take(60) ?: "Texto compartilhado", "Texto compartilhado")
        return listOf(IncomingItem(null, text, "$base.txt", text.toByteArray().size.toLong()))
    }
    val cr = context.contentResolver
    val own = context.packageName
    val external = Environment.getExternalStorageDirectory().absolutePath
    return share.uris.mapIndexedNotNull { i, uri ->
        val allowed = when (uri.scheme) {
            "content" -> uri.authority?.startsWith(own) != true
            "file" -> runCatching { File(uri.path ?: "").canonicalPath.startsWith("$external/") }.getOrDefault(false)
            else -> false
        }
        if (!allowed) return@mapIndexedNotNull null
        var name: String? = null
        var size: Long? = null
        runCatching {
            cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (ni >= 0 && !c.isNull(ni)) name = c.getString(ni)
                    val si = c.getColumnIndex(OpenableColumns.SIZE)
                    if (si >= 0 && !c.isNull(si)) size = c.getLong(si)
                }
            }
        }
        if (name == null && uri.scheme == "file") {
            name = uri.lastPathSegment
            size = uri.path?.let { File(it).length() }
        }
        val mime = runCatching { cr.getType(uri) }.getOrNull()
        val ext = mime?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
        val fallback = "arquivo_" + stamp() + if (share.uris.size > 1) "_${i + 1}" else ""
        var n = FileOps.sanitizeName(name ?: fallback, fallback)
        if (FileCategory.extensionOf(n).isEmpty() && !ext.isNullOrEmpty()) n = "$n.$ext"
        IncomingItem(uri, null, n, size)
    }
}

/** Copies the shared items into [dest] as a tracked background operation (progress, cancel, undo). */
fun startSaveIncoming(context: Context, c: AppContainer, items: List<IncomingItem>, dest: File) {
    val cr = context.applicationContext.contentResolver
    val count = items.size
    c.ops.run(OpKind.COPY, "Salvando " + if (count == 1) items[0].name else "$count arquivos") { task, progress ->
        val total = items.sumOf { it.size ?: 0L }
        var done = 0L
        val created = mutableListOf<File>()
        val failed = mutableListOf<String>()
        items.forEachIndexed { i, item ->
            try {
                val target = File(dest, FileOps.uniqueName(dest, item.name))
                val text = item.text
                val uri = item.uri
                val input = when {
                    text != null -> text.byteInputStream(Charsets.UTF_8)
                    uri != null -> cr.openInputStream(uri) ?: throw IOException("Sem acesso a ${item.name}")
                    else -> throw IOException("Item inválido")
                }
                input.use {
                    FileOps.copyStream(it, target, task.token) { b ->
                        done += b
                        progress(Progress(done, total, i, count, item.name))
                    }
                }
                created += target
            } catch (e: OperationCancelledException) {
                throw e
            } catch (_: Exception) {
                failed += item.name
            }
        }
        if (created.isEmpty()) throw IOException("Não foi possível salvar: " + failed.joinToString())
        c.ops.scan(created)
        val where = c.storage.displayPath(dest)
        val msg = buildString {
            append(if (created.size == 1) "\"${created[0].name}\" salvo em $where" else "${created.size} arquivos salvos em $where")
            if (failed.isNotEmpty()) append(" · ${failed.size} com erro")
        }
        msg to JournalEntry.Copied(created)
    }
}

private data class Shortcut(val label: String, val dir: File, val icon: ImageVector)

/** Full screen "Salvar no Orbit": pick (or create) a folder and save what another app shared. */
@Composable
fun SaveIncomingScreen(c: AppContainer, share: IncomingShare, onCancel: () -> Unit, onSaved: (File) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by c.settings.settings.collectAsState()
    BackHandler(onBack = onCancel)

    val items by produceState<List<IncomingItem>?>(null, share) {
        value = withContext(Dispatchers.IO) { runCatching { resolveIncoming(context, share) }.getOrDefault(emptyList()) }
    }
    var name by remember(items) { mutableStateOf(items?.singleOrNull()?.name ?: "") }

    val initial = remember {
        settings.lastSaveDir?.let { File(it) }?.takeIf { it.isDirectory && it.canWrite() }
            ?: File(c.storage.primaryRoot, Environment.DIRECTORY_DOWNLOADS).takeIf { it.isDirectory }
            ?: c.storage.primaryRoot
    }
    var dir by remember { mutableStateOf(initial) }
    var refresh by remember { mutableIntStateOf(0) }
    var newFolder by remember { mutableStateOf(false) }
    val showHidden = settings.showHidden
    val subdirs by produceState<List<File>?>(null, dir, refresh, showHidden) {
        value = withContext(Dispatchers.IO) {
            dir.listFiles().orEmpty()
                .filter { it.isDirectory && (showHidden || !it.name.startsWith(".")) }
                .sortedWith { a, b -> NaturalComparator.compare(a.name, b.name) }
        }
    }
    val shortcuts = remember(settings.bookmarks) {
        val list = mutableListOf<Shortcut>()
        c.storage.volumes().forEach { v -> list += Shortcut(v.name, v.root, if (v.removable) Icons.Rounded.SdCard else Icons.Rounded.Smartphone) }
        c.storage.quickFolders().forEach { (label, f) -> list += Shortcut(label, f, Icons.Rounded.Folder) }
        settings.bookmarks.map { File(it) }.filter { it.isDirectory }.forEach { f -> list += Shortcut(f.name, f, Icons.Rounded.Star) }
        list.distinctBy { it.dir.absolutePath }
    }
    val vol = remember(dir) { c.storage.volumeFor(dir) }
    val canGoUp = dir.parentFile != null && (vol == null || dir.absolutePath != vol.root.path)
    val folderLabel = vol?.takeIf { it.root.path == dir.absolutePath }?.name ?: dir.name

    val current = items
    val single = current?.size == 1
    val nameError = if (single) FileOps.validateName(name.trim()) else null
    val canWrite = dir.canWrite()
    val ready = current != null && current.isNotEmpty() && nameError == null && canWrite

    fun save() {
        val list = items ?: return
        val finalItems = if (list.size == 1) listOf(list[0].copy(name = name.trim())) else list
        val dest = dir
        scope.launch { c.settings.setLastSaveDir(dest.absolutePath) }
        startSaveIncoming(context, c, finalItems, dest)
        onSaved(dest)
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Salvar no Orbit")
                        Text(
                            current?.let { if (it.size == 1) "1 arquivo recebido" else "${it.size} arquivos recebidos" } ?: "Preparando…",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = { IconButton(onClick = onCancel) { Icon(Icons.Rounded.Close, "Cancelar") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
            )
        },
        bottomBar = {
            Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp)) {
                    if (!canWrite) {
                        Text("Sem permissão para gravar nesta pasta. Escolha outra.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.height(8.dp))
                    }
                    Button(
                        onClick = { save() },
                        enabled = ready,
                        modifier = Modifier.fillMaxWidth().height(56.dp),
                        shape = MaterialTheme.shapes.large,
                    ) {
                        Icon(Icons.Rounded.SaveAlt, null)
                        Spacer(Modifier.width(10.dp))
                        Text("Salvar em $folderLabel", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        },
    ) { padding ->
        LazyColumn(contentPadding = padding) {
            item {
                Surface(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                ) {
                    Column(Modifier.padding(14.dp)) {
                        when {
                            current == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 3.dp)
                                Spacer(Modifier.width(12.dp))
                                Text("Lendo o que foi compartilhado…")
                            }
                            current.isEmpty() -> Text(
                                "Nenhum arquivo compatível foi recebido. O app de origem pode não ter liberado o acesso.",
                                color = MaterialTheme.colorScheme.error,
                            )
                            current.size == 1 -> {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    val shown = name.ifBlank { current[0].name }
                                    FileIcon(File(shown), FileCategory.ofName(shown), size = 44.dp, thumbnails = false)
                                    Spacer(Modifier.width(12.dp))
                                    Text(
                                        current[0].size?.let { Formatters.size(it) } ?: "Tamanho desconhecido",
                                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Spacer(Modifier.height(12.dp))
                                OutlinedTextField(
                                    value = name,
                                    onValueChange = { name = it },
                                    label = { Text("Nome do arquivo") },
                                    singleLine = true,
                                    isError = nameError != null,
                                    supportingText = { if (nameError != null) Text(nameError) },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = MaterialTheme.shapes.medium,
                                )
                            }
                            else -> {
                                Text(
                                    "${current.size} arquivos · ${Formatters.size(current.sumOf { it.size ?: 0L })}",
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                Spacer(Modifier.height(8.dp))
                                current.take(6).forEach { item ->
                                    Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                        FileIcon(File(item.name), FileCategory.ofName(item.name), size = 32.dp, thumbnails = false)
                                        Spacer(Modifier.width(10.dp))
                                        Text(item.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.MiddleEllipsis, style = MaterialTheme.typography.bodyMedium)
                                        val s = item.size
                                        if (s != null) Text(Formatters.size(s), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                                if (current.size > 6) Text("+${current.size - 6} arquivos", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
            item { SectionHeader("Escolha a pasta") }
            item {
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(shortcuts, key = { it.dir.absolutePath }) { s ->
                        AssistChip(
                            onClick = { dir = s.dir },
                            label = { Text(s.label, maxLines = 1) },
                            leadingIcon = { Icon(s.icon, null, Modifier.size(18.dp)) },
                            shape = MaterialTheme.shapes.medium,
                        )
                    }
                }
            }
            item {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { dir.parentFile?.let { dir = it } }, enabled = canGoUp) { Icon(Icons.Rounded.ArrowUpward, "Pasta acima") }
                    Text(
                        c.storage.displayPath(dir), Modifier.weight(1f),
                        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            val subs = subdirs
            when {
                subs == null -> item {
                    Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                }
                subs.isEmpty() -> item {
                    Text(
                        "Nenhuma subpasta aqui. Salve nesta pasta ou crie uma nova.",
                        Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                else -> items(subs, key = { it.absolutePath }) { f ->
                    ListRow(f.name, null, Icons.Rounded.Folder, onClick = { dir = f })
                }
            }
            item {
                ListRow("Nova pasta aqui", null, Icons.Rounded.CreateNewFolder, MaterialTheme.colorScheme.tertiary, onClick = { newFolder = true })
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    if (newFolder) {
        InputDialog(
            "Nova pasta", "", confirm = "Criar", selectBaseName = false,
            validate = { FileOps.validateName(it) ?: if (File(dir, it).exists()) "Já existe" else null },
            onDismiss = { newFolder = false },
        ) { folderName ->
            newFolder = false
            scope.launch {
                c.ops.createFolder(dir, folderName)?.let { dir = it }
                refresh++
            }
        }
    }
}
