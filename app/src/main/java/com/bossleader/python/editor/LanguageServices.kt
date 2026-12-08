package com.bossleader.python.editor

import android.content.Context
import android.os.Bundle
import com.bossleader.python.workspace.Workspace
import io.github.rosemoe.sora.lang.EmptyLanguage
import io.github.rosemoe.sora.lang.Language
import io.github.rosemoe.sora.lang.completion.CompletionItem
import io.github.rosemoe.sora.lang.completion.CompletionItemKind
import io.github.rosemoe.sora.lang.completion.CompletionPublisher
import io.github.rosemoe.sora.langs.textmate.TextMateColorScheme
import io.github.rosemoe.sora.langs.textmate.TextMateLanguage
import io.github.rosemoe.sora.langs.textmate.registry.FileProviderRegistry
import io.github.rosemoe.sora.langs.textmate.registry.GrammarRegistry
import io.github.rosemoe.sora.langs.textmate.registry.ThemeRegistry
import io.github.rosemoe.sora.langs.textmate.registry.model.ThemeModel
import io.github.rosemoe.sora.text.CharPosition
import io.github.rosemoe.sora.text.Content
import io.github.rosemoe.sora.text.ContentReference
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme
import org.eclipse.tm4e.core.registry.IThemeSource

internal enum class SourceLanguage(val scope: String?, val symbols: List<String>) {
    PYTHON("source.python", listOf("()", "[]", "{}", "=", ":", "\"\"", "_")),
    HTML("text.html.basic", listOf("<>", "</>", "=", "\"\"", "/", "!", "&")),
    CSS("source.css", listOf("{}", "px", ".", ":", ";", "\"\"", "%")),
    JAVASCRIPT("source.js", listOf("()", "[]", "{}", "=>", ";", "\"\"", ".")),
    JSON("source.json", listOf("{}", "[]", ":", ",", "\"\"", "-", ".")),
    TEXT(null, listOf("()", "[]", "{}", "=", ":", "\"\"", "_"));

    companion object {
        fun forFile(path: String) = when (Workspace.extension(path)) {
            "py", "pyw" -> PYTHON
            "html", "htm" -> HTML
            "css" -> CSS
            "js", "mjs", "cjs" -> JAVASCRIPT
            "json" -> JSON
            else -> TEXT
        }
    }
}

internal data class Suggestion(val trigger: String, val label: String, val insertion: String, val cursor: Int) {
    companion object {
        fun atMarker(trigger: String, template: String, label: String = template.replace("¦", "")): Suggestion {
            val index = template.indexOf('¦')
            val text = template.replace("¦", "")
            return Suggestion(trigger, label, text, if (index >= 0) index else text.length)
        }
    }
}

internal object LanguageServices {
    private var initialized = false

    fun setup(context: Context) {
        synchronized(this) {
            if (initialized) return
            val assets = context.applicationContext.assets
            FileProviderRegistry.getInstance().addFileProvider { path ->
                runCatching { assets.open(path) }.getOrNull()
            }
            ThemeRegistry.getInstance().apply {
                val theme = "textmate/dark.json"
                assets.open(theme).use { loadTheme(ThemeModel(IThemeSource.fromInputStream(it, theme, null), "python-dark").apply { isDark = true }) }
                setTheme("python-dark")
            }
            GrammarRegistry.getInstance().loadGrammars("textmate/languages.json")
            initialized = true
        }
    }

    fun colors(): EditorColorScheme = TextMateColorScheme.create(ThemeRegistry.getInstance()).apply {
        setColor(EditorColorScheme.WHOLE_BACKGROUND, 0xff1f1f1f.toInt())
        setColor(EditorColorScheme.LINE_NUMBER_BACKGROUND, 0xff1f1f1f.toInt())
        setColor(EditorColorScheme.CURRENT_LINE, 0xff262626.toInt())
        setColor(EditorColorScheme.SELECTED_TEXT_BACKGROUND, 0xff264f78.toInt())
        setColor(EditorColorScheme.COMPLETION_WND_BACKGROUND, 0xff252526.toInt())
        setColor(EditorColorScheme.COMPLETION_WND_CORNER, 0xff303030.toInt())
        setColor(EditorColorScheme.COMPLETION_WND_TEXT_PRIMARY, 0xffcccccc.toInt())
        setColor(EditorColorScheme.COMPLETION_WND_ITEM_CURRENT, 0xff25364a.toInt())
        setColor(EditorColorScheme.BLOCK_LINE, 0xff303030.toInt())
        setColor(EditorColorScheme.BLOCK_LINE_CURRENT, 0xff5a5a5a.toInt())
    }

    fun apply(editor: CodeEditor, type: SourceLanguage) {
        editor.colorScheme = colors()
        editor.setEditorLanguage(type.scope?.let {
            CompletionLanguage(TextMateLanguage.create(it, true), type)
        } ?: EmptyLanguage())
    }

    val boilerplate = """
        <!DOCTYPE html>
        <html lang="en">
        <head>
          <meta charset="UTF-8">
          <meta name="viewport" content="width=device-width, initial-scale=1.0">
          <meta http-equiv="X-UA-Compatible" content="ie=edge">
          <title>Document</title>
        </head>
        <body>
          ¦
        </body>
        </html>
    """.trimIndent()

    private fun words(line: String) = line.split(' ').filter(String::isNotEmpty).map { Suggestion.atMarker(it, it) }

    private val suggestions = mapOf(
        SourceLanguage.PYTHON to listOf(
            Suggestion.atMarker("print", "print(¦)"), Suggestion.atMarker("pow", "pow(¦)"),
            Suggestion.atMarker("property", "property(¦)"), Suggestion.atMarker("input", "input(¦)"),
            Suggestion.atMarker("range", "range(¦)"), Suggestion.atMarker("enumerate", "enumerate(¦)"),
            Suggestion.atMarker("def", "def ¦function():\n    pass", "def · function")
        ) + words("False None True and as assert async await break class continue del elif else except finally for from global if import in is lambda nonlocal not or pass raise return try while with yield len list dict tuple str int float set sorted super zip isinstance"),
        SourceLanguage.HTML to listOf(
            Suggestion.atMarker("html5", boilerplate, "HTML5 boilerplate"),
            Suggestion.atMarker("!", boilerplate, "HTML5 boilerplate")
        ) + "div span p main section header footer nav article h1 h2 script style button label ul ol li".split(' ')
            .map { Suggestion.atMarker(it, "<$it>¦</$it>") },
        SourceLanguage.CSS to words("display position color background background-color margin padding border border-radius gap grid-template-columns align-items justify-content flex flex-direction width height min-width max-width font-size font-family font-weight line-height overflow opacity z-index inline block none grid relative absolute"),
        SourceLanguage.JAVASCRIPT to listOf(Suggestion.atMarker("log", "console.log(¦)")) +
            words("const let var function return class extends new async await import export default from if else for while throw try catch true false null undefined this console document window fetch addEventListener querySelector"),
        SourceLanguage.JSON to words("true false null")
    )

    fun matching(type: SourceLanguage, prefix: String, context: String): List<Suggestion> {
        if (prefix.isEmpty()) return emptyList()
        if (type == SourceLanguage.PYTHON && context.trimStart().startsWith("#")) return emptyList()
        val cssValue = type == SourceLanguage.CSS && ':' in context.substringAfterLast('{').substringAfterLast(';')
        val values = setOf("flex", "inline", "block", "none", "grid", "relative", "absolute")
        val console = type == SourceLanguage.JAVASCRIPT && context.endsWith("console.")
        if (console) return listOf("log", "warn", "error", "info").filter { it.startsWith(prefix) }
            .map { Suggestion.atMarker(it, "$it(¦)") }
        return suggestions[type].orEmpty().filter {
            it.trigger.startsWith(prefix, ignoreCase = true) && (type != SourceLanguage.CSS || cssValue == (it.trigger in values))
        }
    }
}

private class CompletionLanguage(private val base: TextMateLanguage, private val type: SourceLanguage) : Language by base {
    override fun requireAutoComplete(content: ContentReference, position: CharPosition, publisher: CompletionPublisher, extra: Bundle) {
        val before = content.getLine(position.line).subSequence(0, position.column).toString()
        val prefix = before.takeLastWhile { it.isLetterOrDigit() || it == '_' || type == SourceLanguage.CSS && it == '-' }
            .ifEmpty { if (type == SourceLanguage.HTML && before.endsWith("!")) "!" else "" }
        val context = before.dropLast(prefix.length)
        val completions = LanguageServices.matching(type, prefix, context)
        completions.forEach { entry ->
            val consumeBracket = type == SourceLanguage.HTML && entry.insertion.startsWith("<") && context.endsWith("<")
            publisher.addItem(object : CompletionItem(entry.label, type.name.lowercase()) {
                init {
                    kind = if (entry.insertion == entry.trigger) CompletionItemKind.Keyword else CompletionItemKind.Snippet
                    prefixLength = prefix.length + if (consumeBracket) 1 else 0
                }
                override fun performCompletion(editor: CodeEditor, text: Content, line: Int, column: Int) {
                    val start = column - prefixLength
                    if (start < 0) return
                    val indentation = text.getLine(line).takeWhile { it == ' ' || it == '\t' }
                    val insertion = if (type == SourceLanguage.PYTHON) entry.insertion.replace("\n", "\n$indentation") else entry.insertion
                    val index = text.getCharIndex(line, start)
                    text.replace(line, start, line, column, insertion)
                    val caret = text.indexer.getCharPosition(index + entry.cursor)
                    editor.setSelection(caret.line, caret.column)
                }
            })
        }
        if (prefix.any(Char::isLetterOrDigit) && !context.trimStart().startsWith("#")) {
            base.requireAutoComplete(content, position, publisher, extra)
        }
    }

    override fun getIndentAdvance(content: ContentReference, line: Int, column: Int): Int {
        val before = content.getLine(line).subSequence(0, column).trimEnd()
        if (type == SourceLanguage.PYTHON && before.endsWith(':')) return 4
        return base.getIndentAdvance(content, line, column)
    }

    override fun getIndentAdvance(
        content: ContentReference, line: Int, column: Int, spaceCountOnLine: Int, tabCountOnLine: Int
    ): Int = getIndentAdvance(content, line, column)
}
