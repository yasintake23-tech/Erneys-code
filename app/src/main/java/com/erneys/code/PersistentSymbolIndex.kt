package com.erneys.code

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import com.itsaky.androidide.treesitter.TreeSitter
import com.itsaky.androidide.treesitter.TSNode
import com.itsaky.androidide.treesitter.TSParser
import com.itsaky.androidide.treesitter.java.TSLanguageJava
import com.itsaky.androidide.treesitter.kotlin.TSLanguageKotlin
import com.itsaky.androidide.treesitter.python.TSLanguagePython
import kotlinx.coroutines.ensureActive
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.attribute.BasicFileAttributes
import kotlin.coroutines.CoroutineContext

internal data class SourceSymbol(val name: String, val kind: String, val start: Int, val end: Int)
internal data class SymbolResults(val rows: List<String>, val complete: Boolean)

/** Concrete syntax trees are built on-device. Only names, spans, and file fingerprints are persisted. */
internal object SyntaxSymbols {
    private val loaded by lazy { TreeSitter.loadLibrary(); true }
    private val declarations = setOf("class_declaration", "object_declaration", "interface_declaration",
        "enum_declaration", "record_declaration", "annotation_type_declaration", "function_declaration",
        "method_declaration", "constructor_declaration", "class_definition", "function_definition", "type_alias")
    private val names = setOf("identifier", "simple_identifier", "type_identifier")

    fun supported(path: String) = path.substringAfterLast('.').lowercase(java.util.Locale.ROOT) in setOf("kt", "kts", "java", "py")
    fun parse(path: String, source: String, context: CoroutineContext): List<SourceSymbol>? {
        if (!supported(path)) return null
        context.ensureActive()
        return try {
            check(loaded)
            val language = when (path.substringAfterLast('.').lowercase(java.util.Locale.ROOT)) {
                "kt", "kts" -> TSLanguageKotlin.getInstance()
                "java" -> TSLanguageJava.getInstance()
                else -> TSLanguagePython.getInstance()
            }
            TSParser.create().use { parser ->
                parser.setLanguage(language)
                parser.setTimeout(250_000L)
                parser.parseString(source).use { tree ->
                    if (tree == null) return null
                    val root = tree.rootNode
                    if (root.isNull || root.hasErrors()) return null
                    val rows = ArrayList<SourceSymbol>()
                    val stack = ArrayDeque<TSNode>()
                    stack.add(root)
                    var visited = 0
                    while (stack.isNotEmpty()) {
                        context.ensureActive()
                        if (++visited > 80_000 || rows.size >= 4000) return null
                        val node = stack.removeLast()
                        if (node.type in declarations) {
                            val field = node.getChildByFieldName("name")
                            val nameNode = if (field != null && !field.isNull) field else
                                (0 until node.namedChildCount).asSequence().map(node::getNamedChild)
                                    .firstOrNull { it.type in names }
                            if (nameNode != null) {
                                // parseString uses UTF-16; Tree-sitter offsets are bytes.
                                val start = nameNode.startByte / 2
                                val end = nameNode.endByte / 2
                                if (start >= 0 && end in start..source.length && end - start in 1..128) {
                                    val name = source.substring(start, end).removeSurrounding("`")
                                    if (name.matches(Regex("[\\p{L}_$][\\p{L}\\p{N}_$]*")))
                                        rows += SourceSymbol(name, node.type, node.startPoint.row + 1, node.endPoint.row + 1)
                                }
                            }
                        }
                        for (i in node.namedChildCount - 1 downTo 0) stack.add(node.getNamedChild(i))
                    }
                    rows
                }
            }
        } catch (cancelled: java.util.concurrent.CancellationException) { throw cancelled }
        catch (_: LinkageError) { null }
        catch (_: RuntimeException) { null }
    }
}

/** Incremental SQLite index per private workspace. Never serves source bodies or authorizes writes. */
internal class PersistentSymbolIndex(private val workspace: Workspace, private val project: String) {
    private var dirty = true
    private var snapshotHead = ""
    private var fullScanComplete = false
    private var lastScan = 0L
    fun invalidate() { dirty = true }
    private fun open(): SQLiteDatabase = SQLiteDatabase.openOrCreateDatabase(workspace.symbolIndexFile(project), null).apply {
        execSQL("CREATE TABLE IF NOT EXISTS files(path TEXT PRIMARY KEY, stamp TEXT NOT NULL)")
        execSQL("CREATE TABLE IF NOT EXISTS symbols(path TEXT NOT NULL, name TEXT NOT NULL, kind TEXT NOT NULL, first_line INTEGER NOT NULL, last_line INTEGER NOT NULL)")
        execSQL("CREATE INDEX IF NOT EXISTS symbol_name ON symbols(name COLLATE NOCASE)")
        execSQL("CREATE INDEX IF NOT EXISTS symbol_path ON symbols(path)")
    }
    private fun stamp(file: File): String? {
        val a = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        if (!a.isRegularFile || a.size() > 512 * 1024) return null
        return "${a.size()}:${a.lastModifiedTime()}:${a.fileKey()}"
    }
    @Synchronized fun search(query: String, path: String, context: CoroutineContext): SymbolResults {
        context.ensureActive()
        return try {
            open().use { db ->
                val root = workspace.root(project)
                val head = runCatching { LocalGit(root).head() }.getOrDefault("")
                val now = System.nanoTime()
                // Briefly reuse an index during clustered searches; broker mutations invalidate immediately.
                if (dirty || head != snapshotHead || now - lastScan > 2_000_000_000L) {
                    val old = linkedMapOf<String, String>()
                    db.rawQuery("SELECT path, stamp FROM files", null).use { c ->
                        while (c.moveToNext()) old[c.getString(0)] = c.getString(1)
                    }
                    val seen = hashSetOf<String>()
                    var complete = true
                    db.beginTransaction()
                    try {
                        val entries = workspace.scan(project, 20_001, skipGenerated = true)
                        var count = 0
                        for (file in entries) {
                            context.ensureActive()
                            if (++count > 20_000) { complete = false; break }
                            val relative = file.relativeTo(root).invariantSeparatorsPath
                            if (!allowedPath(relative, false) || !SyntaxSymbols.supported(relative) || !file.isFile) continue
                            val fileStamp = try { stamp(file) } catch (_: java.io.IOException) { complete = false; continue } ?: continue
                            seen += relative
                            val version = "$head:$fileStamp"
                            if (old[relative] == version) continue
                            db.delete("symbols", "path = ?", arrayOf(relative))
                            db.delete("files", "path = ?", arrayOf(relative))
                            val source = try { workspace.read(project, relative, 512 * 1024L) }
                                catch (_: java.io.IOException) { complete = false; continue }
                                catch (_: IllegalArgumentException) { complete = false; continue }
                            val parsed = SyntaxSymbols.parse(relative, source, context)
                            if (parsed == null || stamp(file) != fileStamp) { complete = false; continue }
                            parsed.forEach { symbol ->
                                context.ensureActive()
                                db.insertOrThrow("symbols", null, ContentValues().apply {
                                    put("path", relative); put("name", symbol.name); put("kind", symbol.kind)
                                    put("first_line", symbol.start); put("last_line", symbol.end)
                                })
                            }
                            db.insertOrThrow("files", null, ContentValues().apply { put("path", relative); put("stamp", version) })
                        }
                        // On a bounded/partial scan discard unseen entries rather than return stale declarations.
                        (old.keys - seen).forEach { stale ->
                            db.delete("symbols", "path = ?", arrayOf(stale)); db.delete("files", "path = ?", arrayOf(stale))
                        }
                        db.setTransactionSuccessful()
                    } finally { db.endTransaction() }
                    fullScanComplete = complete
                    snapshotHead = head
                    lastScan = System.nanoTime()
                    dirty = false
                }
                val rows = ArrayList<String>()
                // instr avoids wildcard injection. Exact identifier matches sort first.
                db.rawQuery("SELECT path,name,kind,first_line,last_line FROM symbols WHERE instr(lower(name),lower(?)) > 0 AND (? = '' OR path = ? OR substr(path,1,length(?)+1) = ? || '/') ORDER BY CASE WHEN lower(name)=lower(?) THEN 0 ELSE 1 END,path,first_line LIMIT 4001",
                    arrayOf(query, path, path, path, path, query)).use { c ->
                    while (c.moveToNext()) {
                        context.ensureActive()
                        if (rows.size >= 4000) break
                        val relative = c.getString(0)
                        if (allowedPath(relative, false) && runCatching { workspace.resolve(project, relative).isFile }.getOrDefault(false))
                            rows += "$relative:${c.getInt(3)}-${c.getInt(4)}: ${c.getString(2)} ${c.getString(1)}"
                    }
                    SymbolResults(rows, fullScanComplete && rows.size < 4000)
                }
            }
        } catch (cancelled: java.util.concurrent.CancellationException) { throw cancelled }
        catch (_: android.database.sqlite.SQLiteException) { SymbolResults(emptyList(), false) }
    }
}
