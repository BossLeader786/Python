package com.bossleader.python

import android.os.*
import android.content.*
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.Alignment

private val pythonTokens = Regex("""#[^\n]*|"(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'|\b(?:False|None|True|and|as|assert|async|await|break|class|continue|def|del|elif|else|except|finally|for|from|global|if|import|in|is|lambda|nonlocal|not|or|pass|raise|return|try|while|with|yield)\b|\b\d+(?:\.\d+)?\b""")
private val pythonHighlight = VisualTransformation { input ->
    val result = AnnotatedString.Builder(input.text)
    pythonTokens.findAll(input.text).forEach { match ->
        val color = when {
            match.value.startsWith("#") -> Color(0xFF667D72)
            match.value.first().isDigit() -> Color(0xFF9C5024)
            match.value.startsWith("\"") || match.value.startsWith("'") -> Color(0xFF24794B)
            else -> Color(0xFF7550A8)
        }
        result.addStyle(SpanStyle(color=color), match.range.first, match.range.last+1)
    }
    TransformedText(result.toAnnotatedString(), OffsetMapping.Identity)
}

class MainActivity : ComponentActivity() {
    private var code by mutableStateOf("print(\"Hello, Python!\")\n")
    private var output by mutableStateOf("")
    private var busy by mutableStateOf(false)
    private var ready by mutableStateOf(false)
    private var waiting by mutableStateOf(false)
    private var runner: Messenger? = null
    private var bound = false
    private val replies = Messenger(object : Handler(Looper.getMainLooper()) {
        override fun handleMessage(msg: Message) {
            val value = msg.data.getString("text").orEmpty()
            when (msg.what) {
                2 -> output = (output + value).takeLast(100000)
                3 -> { busy = false; waiting = false; output += "\n[Exit code $value]" }
                5 -> waiting = true
            }
        }
    })
    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) { runner = Messenger(binder); ready = true }
        override fun onServiceDisconnected(name: ComponentName?) {
            runner = null; ready = false
            if (busy) output += "\n[Process stopped]"
            busy = false; waiting = false
        }
    }
    private fun send(what: Int, key: String = "", value: String = "") {
        try { runner?.send(Message.obtain(null,what).apply { replyTo = replies; data = Bundle().apply { putString(key,value) } }) }
        catch (_: RemoteException) { busy = false; waiting = false; output += "\n[Runtime disconnected]" }
    }
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        enableEdgeToEdge()
        code = getPreferences(MODE_PRIVATE).getString("draft",code) ?: code
        bound = bindService(Intent(this,RunnerService::class.java),connection,BIND_AUTO_CREATE)
        setContent { PythonScreen() }
    }
    override fun onStop() {
        getPreferences(MODE_PRIVATE).edit().putString("draft",code).apply()
        super.onStop()
    }
    override fun onDestroy() {
        if(bound) unbindService(connection)
        super.onDestroy()
    }
    @Composable private fun PythonScreen() {
        val ink = Color(0xFF172B37)
        val paper = Color(0xFFF8F6EF)
        val accent = Color(0xFFF6CF58)
        var line by remember { mutableStateOf("") }
        val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if(uri != null) try { contentResolver.openInputStream(uri)?.bufferedReader()?.use { code = it.readText() } } catch(t: Exception) { output = t.message.orEmpty() }
        }
        val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/x-python")) { uri ->
            if(uri != null) try { contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(code) } } catch(t: Exception) { output = t.message.orEmpty() }
        }
        MaterialTheme(colorScheme = lightColorScheme(primary=ink,onPrimary=Color.White,background=paper,surface=paper,onSurface=ink)) {
            Column(Modifier.fillMaxSize().background(paper).safeDrawingPadding().imePadding().padding(16.dp)) {
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                    Text("Python",fontSize=30.sp,modifier=Modifier.weight(1f))
                    Text("CPython 3.15.2",fontSize=12.sp)
                }
                Text("OFFLINE  /  ARM64",fontSize=11.sp,color=ink.copy(alpha=.65f))
                Spacer(Modifier.height(14.dp))
                HorizontalDivider()
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                    Text("main.py",modifier=Modifier.weight(1f))
                    TextButton(onClick={open.launch(arrayOf("*/*"))},enabled=!busy){Text("Open")}
                    TextButton(onClick={save.launch("main.py")}){Text("Save")}
                }
                val editorScroll = rememberScrollState()
                Row(Modifier.weight(1.3f).fillMaxWidth().background(Color.White).verticalScroll(editorScroll).padding(12.dp)) {
                    Text((1..code.count{it=='\n'}+1).joinToString("\n"),style=TextStyle(fontFamily=FontFamily.Monospace,fontSize=14.sp,lineHeight=22.sp,color=Color.Gray))
                    Spacer(Modifier.width(14.dp))
                    BasicTextField(value=code,onValueChange={code=it},modifier=Modifier.weight(1f),textStyle=TextStyle(fontFamily=FontFamily.Monospace,fontSize=14.sp,lineHeight=22.sp,color=ink),cursorBrush=SolidColor(ink),visualTransformation=pythonHighlight)
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    Button(onClick={ output=""; busy=true; waiting=false; send(1,"code",code) },enabled=ready&&!busy,modifier=Modifier.weight(1f),colors=ButtonDefaults.buttonColors(containerColor=accent,contentColor=ink),shape=MaterialTheme.shapes.small){Text(if(busy) "Running..." else "Run")}
                    OutlinedButton(onClick={send(4)},enabled=busy,shape=MaterialTheme.shapes.small){Text("Stop")}
                }
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                    Text("Console",modifier=Modifier.weight(1f))
                    TextButton(onClick={output=""}){Text("Clear")}
                }
                val scroll = rememberScrollState()
                LaunchedEffect(output) { scroll.scrollTo(scroll.maxValue) }
                Box(Modifier.weight(1f).fillMaxWidth().background(ink).verticalScroll(scroll).padding(12.dp)) {
                    SelectionContainer { Text(output.ifEmpty { if(ready) "Ready." else "Connecting runtime..." },fontFamily=FontFamily.Monospace,fontSize=13.sp,color=Color(0xFFE8F0E9)) }
                }
                if(waiting) {
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        OutlinedTextField(value=line,onValueChange={line=it},modifier=Modifier.weight(1f),singleLine=true,label={Text("Input")})
                        TextButton(onClick={output += line+"\n";send(2,"input",line);line="";waiting=false}){Text("Send")}
                    }
                }
            }
        }
    }
}
