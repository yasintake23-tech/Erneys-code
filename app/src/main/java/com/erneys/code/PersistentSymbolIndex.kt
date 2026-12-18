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
internal data class ParsedSymbols(val symbols: List<SourceSymbol>, val complete: Boolean)

/** Concrete syntax trees are built on-device. Only names, spans, and file fingerprints are persisted. */
internal object SyntaxSymbols {
    private val loaded by lazy { TreeSitter.loadLibrary(); true }
    private val declarations = setOf("class_declaration", "object_declaration", "interface_declaration",
        "enum_declaration", "record_declaration", "annotation_type_declaration", "function_declaration",
        "method_declaration", "constructor_declaration", "class_definition", "function_definition", "type_alias")
    private val names = setOf("identifier", "simple_identifier", "type_identifier")
    private val imports = setOf("import_header", "import_declaration", "import_statement", "import_from_statement")

    private val indexedExtensions = setOf("kt", "kts", "java", "py", "js", "jsx", "mjs", "cjs", "ts", "tsx", "html", "htm", "css")
    fun supported(path: String) = path.substringAfterLast('.').lowercase(java.util.Locale.ROOT) in indexedExtensions
    private fun webSymbols(path: String, source: String, context: CoroutineContext): ParsedSymbols {
        val extension = path.substringAfterLast('.').lowercase(java.util.Locale.ROOT)
        val rows = mutableListOf<SourceSymbol>()
        val declaration = when (extension) {
            "js", "jsx", "mjs", "cjs", "ts", "tsx" -> Regex("^\\s*(?:export\\s+)?(?:default\\s+)?(?:async\\s+)?(?:function|class|interface|type|enum|const|let|var)\\s+([\\p{L}_$][\\p{L}\\p{N}_$]*)")
            "css" -> Regex("^\\s*([^@{}][^{}]*?)\\s*\\{")
            else -> Regex("\\bid\\s*=\\s*['\\\"]([^'\\\"]{1,100})['\\\"]")
        }
        val import = when (extension) {
            "js", "jsx", "mjs", "cjs", "ts", "tsx" -> Regex("^\\s*import\\b.*")
            "css" -> Regex("^\\s*@import\\b.*")
            else -> Regex("<(?:script|link)\\b[^>]*(?:src|href)\\s*=\\s*['\\\"][^'\\\"]+['\\\"][^>]*>", RegexOption.IGNORE_CASE)
        }
        source.lineSequence().forEachIndexed { index, line ->
            context.ensureActive()
            import.find(line)?.value?.let { rows += SourceSymbol(it.trim(), "import", index + 1, index + 1) }
            declaration.find(line)?.groupValues?.getOrNull(1)?.takeIf(String::isNotBlank)?.let {
                rows += SourceSymbol(it.trim(), if (extension == "css") "selector" else if (extension in setOf("html", "htm")) "element_id" else "declaration", index + 1, index + 1)
            }
        }
        return ParsedSymbols(rows, false)
    }
    fun parse(path: String, source: String, context: CoroutineContext): ParsedSymbols? {
        if (!supported(path)) return null
        context.ensureActive()
        return try {
            val extension = path.substringAfterLast('.').lowercase(java.util.Locale.ROOT)
            if (extension in setOf("js", "jsx", "mjs", "cjs", "ts", "tsx", "html", "htm", "css"))
                return webSymbols(path, source, context)
            check(loaded)
            val language = when (extension) {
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
                    if (root.isNull) return null
                    // Tree-sitter can recover declaration nodes from incomplete editor buffers.
                    // Do not throw away the entire file just because one subtree has a syntax error.
                    val complete = !root.hasErrors()
                    val rows = ArrayList<SourceSymbol>()
                    val stack = ArrayDeque<TSNode>()
                    stack.add(root)
                    var visited = 0
                    while (stack.isNotEmpty()) {
                        context.ensureActive()
                        if (++visited > 80_000 || rows.size >= 4000) return null
                        val node = stack.removeLast()
                        if (node.type in imports) {
                            val start = node.startByte / 2
                            val end = node.endByte / 2
                            if (start >= 0 && end in start..source.length && end - start in 1..256) {
                                val name = source.substring(start, end).trim().removeSuffix(";").trim()
                                if (name.matches(Regex("[\\p{L}\\p{N}_.$*, ]+")))
                                    rows += SourceSymbol(name, "import", node.startPoint.row + 1, node.endPoint.row + 1)
                            }
                        }
                        if (node.type in declarations) {
                            // The pinned Kotlin grammar does not define a "name" field.
                            // Use its direct identifier children; Java and Python define fields.
                            val kotlin = path.endsWith(".kt", true) || path.endsWith(".kts", true)
                            val field = if (kotlin) null else node.getChildByFieldName("name")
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
                    ParsedSymbols(rows, complete)
                }
            }
        } catch (cancelled: java.util.concurrent.CancellationException) { throw cancelled }
        catch (error: LinkageError) {
            android.util.Log.w("ErneysSymbolIndex", "Native parser unavailable: " + error.javaClass.simpleName)
            null
        } catch (error: RuntimeException) {
            android.util.Log.w("ErneysSymbolIndex", "Parser failed: " + error.javaClass.simpleName)
            null
        }
    }
}

/** Incremental SQLite index per private workspace. Never serves source bodies or authorizes writes. */
internal class PersistentSymbolIndex(private val workspace: Workspace, private val project: String) {
    private var dirty = true
    private var snapshotHead = ""
    private var fullScanComplete = false
    private var lastScan = 0L
    private var lastScope = ""
    private var nextOffset = 0
    fun invalidate() { dirty = true; nextOffset = 0 }
    private fun open(): SQLiteDatabase = SQLiteDatabase.openOrCreateDatabase(workspace.symbolIndexFile(project), null).apply {
        execSQL("CREATE TABLE IF NOT EXISTS files(path TEXT PRIMARY KEY, stamp TEXT NOT NULL, sha TEXT NOT NULL, complete INTEGER NOT NULL)")
        execSQL("CREATE TABLE IF NOT EXISTS symbols(path TEXT NOT NULL, name TEXT NOT NULL, kind TEXT NOT NULL, first_line INTEGER NOT NULL, last_line INTEGER NOT NULL)")
        execSQL("CREATE INDEX IF NOT EXISTS symbol_name ON symbols(name COLLATE NOCASE)")
        execSQL("CREATE INDEX IF NOT EXISTS symbol_path ON symbols(path)")
        // FTS5 is optional on Android's system SQLite. The relational index is the fallback.
        try {
            execSQL("CREATE VIRTUAL TABLE IF NOT EXISTS symbol_fts USING fts5(name, content='symbols', content_rowid='rowid')")
            execSQL("CREATE TRIGGER IF NOT EXISTS symbol_fts_insert AFTER INSERT ON symbols BEGIN INSERT INTO symbol_fts(rowid,name) VALUES(new.rowid,new.name); END")
            execSQL("CREATE TRIGGER IF NOT EXISTS symbol_fts_delete AFTER DELETE ON symbols BEGIN INSERT INTO symbol_fts(symbol_fts,rowid,name) VALUES('delete',old.rowid,old.name); END")
        } catch (_: android.database.sqlite.SQLiteException) { /* no FTS5 */ }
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
                if (dirty || head != snapshotHead || path != lastScope || !fullScanComplete || now - lastScan > 2_000_000_000L) {
                    if (dirty || head != snapshotHead || path != lastScope) nextOffset = 0
                    val old = linkedMapOf<String, Triple<String, String, Boolean>>()
                    db.rawQuery("SELECT path, stamp, sha, complete FROM files", null).use { c ->
                        while (c.moveToNext()) old[c.getString(0)] = Triple(c.getString(1), c.getString(2), c.getInt(3) != 0)
                    }
                    val scanStart = System.nanoTime()
                    var complete = true
                    var capped = false
                    var count = nextOffset
                    val start = workspace.resolve(project, path)
                    val entries = if (start.isFile) sequenceOf(start) else
                        workspace.scan(project, 20_001, skipGenerated = true, relativeRoot = path)
                    val offset = nextOffset
                    db.beginTransaction()
                    try {
                        for (file in entries.drop(offset)) {
                            context.ensureActive()
                            if (count >= 20_000 || System.nanoTime() - scanStart > 2_000_000_000L) { capped = true; complete = false; break }
                            count++
                            val relative = file.relativeTo(root).invariantSeparatorsPath
                            if (!allowedPath(relative, false) || !SyntaxSymbols.supported(relative) || !file.isFile) continue
                            val fileStamp = try { stamp(file) } catch (_: java.io.IOException) { complete = false; continue } ?: continue
                            val version = "$head:$fileStamp"
                            if (old[relative]?.first == version) {
                                if (old[relative]?.third != true) complete = false
                                continue
                            }
                            val source = try { workspace.read(project, relative, 512 * 1024L) }
                                catch (_: java.io.IOException) { complete = false; continue }
                                catch (_: IllegalArgumentException) { complete = false; continue }
                            val hash = changeFingerprint(source)
                            if (old[relative]?.second == hash && stamp(file) == fileStamp) {
                                db.update("files", ContentValues().apply { put("stamp", version) }, "path = ?", arrayOf(relative))
                                if (old[relative]?.third != true) complete = false
                                continue
                            }
                            db.delete("symbols", "path = ?", arrayOf(relative))
                            db.delete("files", "path = ?", arrayOf(relative))
                            val parsed = SyntaxSymbols.parse(relative, source, context)
                            if (parsed == null || stamp(file) != fileStamp) { complete = false; continue }
                            if (!parsed.complete) complete = false
                            parsed.symbols.forEach { symbol ->
                                context.ensureActive()
                                db.insertOrThrow("symbols", null, ContentValues().apply {
                                    put("path", relative); put("name", symbol.name); put("kind", symbol.kind)
                                    put("first_line", symbol.start); put("last_line", symbol.end)
                                })
                            }
                            db.insertOrThrow("files", null, ContentValues().apply { put("path", relative); put("stamp", version); put("sha", hash); put("complete", if (parsed.complete) 1 else 0) })
                        }
                        // Keep earlier pages on partial scans. Deleted entries are removed, and
                        // stale metadata is independently rejected when returning query results.
                        if (!capped) old.keys.forEach { stale ->
                            context.ensureActive()
                            if ((path.isBlank() || stale == path || stale.startsWith("$path/")) &&
                                !runCatching { workspace.resolve(project, stale).isFile }.getOrDefault(false)) {
                                db.delete("symbols", "path = ?", arrayOf(stale)); db.delete("files", "path = ?", arrayOf(stale))
                            }
                        }
                        db.setTransactionSuccessful()
                    } finally { db.endTransaction() }
                    nextOffset = if (capped && count < 20_000) count else 0
                    // A split scan cannot prove completeness for files skipped on earlier pages.
                    fullScanComplete = complete && offset == 0
                    lastScope = path
                    snapshotHead = head
                    lastScan = System.nanoTime()
                    dirty = false
                }
                val rows = ArrayList<String>()
                val scopeSql = "(? = '' OR s.path = ? OR substr(s.path,1,length(?)+1) = ? || '/')"
                val projection = "SELECT s.path,s.name,s.kind,s.first_line,s.last_line,f.stamp FROM symbols s JOIN files f ON s.path=f.path"
                val order = "ORDER BY CASE WHEN lower(s.name)=lower(?) THEN 0 ELSE 1 END,s.path,s.first_line LIMIT 4001"
                val scope = arrayOf(path, path, path, path, query)
                fun collect(cursor: android.database.Cursor) = cursor.use { c ->
                    while (c.moveToNext()) {
                        context.ensureActive()
                        if (rows.size >= 4000) break
                        val relative = c.getString(0)
                        if (!allowedPath(relative, false)) continue
                        val current = runCatching { stamp(workspace.resolve(project, relative)) }.getOrNull() ?: continue
                        if (c.getString(5) != "$head:$current") continue
                        rows += "$relative:${c.getInt(3)}-${c.getInt(4)}: ${c.getString(2)} ${c.getString(1)}"
                    }
                }
                // A simple identifier uses FTS5 prefix search first. Literal substring is the fallback.
                if (query.matches(Regex("[\\p{L}\\p{N}_]+"))) {
                    try {
                        collect(db.rawQuery("$projection WHERE s.rowid IN (SELECT rowid FROM symbol_fts WHERE symbol_fts MATCH ?) AND $scopeSql $order",
                            arrayOf("\"$query\"*") + scope))
                    } catch (_: android.database.sqlite.SQLiteException) { rows.clear() }
                }
                if (rows.isEmpty()) collect(db.rawQuery("$projection WHERE (? = '' OR instr(lower(s.name),lower(?)) > 0) AND $scopeSql $order",
                    arrayOf(query, query) + scope))
                SymbolResults(rows, fullScanComplete && rows.size < 4000)
            }
        } catch (cancelled: java.util.concurrent.CancellationException) { throw cancelled }
        catch (_: android.database.sqlite.SQLiteException) { SymbolResults(emptyList(), false) }
    }
}
