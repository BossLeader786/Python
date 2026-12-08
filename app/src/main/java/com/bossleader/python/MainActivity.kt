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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip

import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalFocusManager

import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.WebView
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.documentfile.provider.DocumentFile
import java.io.File
import org.json.JSONArray
import android.util.Base64

private val background = Color(0xFF101113)
private val surface = Color(0xFF1C1E21)
private val foreground = Color(0xFFE4E5E7)
private val muted = Color(0xFF92959B)
private val accent = Color(0xFFC6E8B4)
private val monospace = TextStyle(fontFamily=FontFamily.Monospace,fontSize=14.sp,lineHeight=22.sp,color=foreground)
private fun extension(path:String) = path.substringAfterLast('.', "").lowercase()
private fun language(path:String) = when(extension(path)) {
    "py" -> "Python"; "html","htm" -> "HTML"; "css" -> "CSS"; "js","mjs" -> "JavaScript"
    "json" -> "JSON"; "md" -> "Markdown"; else -> "Text"
}
private val keywords = mapOf(
    "Python" to "False|None|True|and|as|assert|async|await|break|class|continue|def|del|elif|else|except|finally|for|from|global|if|import|in|is|lambda|nonlocal|not|or|pass|raise|return|try|while|with|yield",
    "JavaScript" to "const|let|var|function|return|class|new|async|await|import|export|from|if|else|for|while|throw|try|catch|true|false|null|undefined|this|console",
    "CSS" to "color|background|display|position|padding|margin|width|height|border|flex|grid|important"
)
private fun highlighter(path:String): VisualTransformation {
    val lang=language(path)
    val comment=when(lang) { "Python" -> "#[^\\n]*"; "HTML" -> "<!--[\\s\\S]*?-->"; else -> "//[^\\n]*|/\\*[\\s\\S]*?\\*/" }
    val words=keywords[lang]
    val extra=when(lang) { "HTML" -> "|</?[A-Za-z][A-Za-z0-9:-]*|/?>"; else -> "" }
    val tokens=Regex(comment + """|"(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'|\b\d+(?:\.\d+)?\b""" + (if(words!=null) "|\\b(?:$words)\\b" else "") + extra)
    return VisualTransformation { input ->
        val result=AnnotatedString.Builder(input.text)
        tokens.findAll(input.text).forEach { m ->
            val v=m.value
            val c=when {
                v.startsWith("#")||v.startsWith("//")||v.startsWith("/*")||v.startsWith("<!--") -> Color(0xFF829787)
                v.startsWith("'")||v.startsWith("\"") -> Color(0xFFB5D5A7)
                v.first().isDigit() -> Color(0xFFDDBB8C)
                else -> Color(0xFFB9C7E5)
            }
            result.addStyle(SpanStyle(color=c),m.range.first,m.range.last+1)
        }
        TransformedText(result.toAnnotatedString(),OffsetMapping.Identity)
    }
}

class MainActivity : ComponentActivity() {
    private val roots by lazy { File(filesDir,"workspaces").apply { mkdirs() } }
    private var project by mutableStateOf("Workspace")
    private val root get()=File(roots,project)
    private val tabs=mutableStateListOf<String>()
    private val buffers=mutableStateMapOf<String,TextFieldValue>()
    private var selected by mutableStateOf("")
    private var files by mutableStateOf(listOf<Pair<String,Boolean>>())
    private var projects by mutableStateOf(listOf<String>())
    private var screen by mutableStateOf("Editor")
    private val undo=mutableMapOf<String,ArrayDeque<TextFieldValue>>()
    private val redo=mutableMapOf<String,ArrayDeque<TextFieldValue>>()
    private fun edit(path:String,next:TextFieldValue){
        val old=buffers[path]?:TextFieldValue("")
        if(old.text!=next.text){val history=undo.getOrPut(path){ArrayDeque()};history.addLast(old.copy(composition=null));while(history.size>80)history.removeFirst();redo[path]?.clear()}
        buffers[path]=next
    }
    private fun history(path:String,back:Boolean){val from=if(back)undo else redo;val to=if(back)redo else undo;val next=from[path]?.removeLastOrNull()?:return;buffers[path]?.let{to.getOrPut(path){ArrayDeque()}.addLast(it.copy(composition=null))};buffers[path]=next}
    private fun insert(path:String,s:String){val v=buffers[path]?:return;val a=v.selection.min;val b=v.selection.max;edit(path,TextFieldValue(v.text.replaceRange(a,b,s),TextRange(a+s.length)))}
    private var output by mutableStateOf("")
    private var busy by mutableStateOf(false)
    private var ready by mutableStateOf(false)
    private var waiting by mutableStateOf(false)
    private var terminalOpen by mutableStateOf(false)
    private var previewOpen by mutableStateOf(false)
    private val prompt get() = root.absolutePath + " $ "
    private var runtimeStatus by mutableStateOf("Idle")
    private var preview by mutableStateOf("https://preview.invalid/index.html")
    private var revision by mutableIntStateOf(0)
    private var runner:Messenger?=null
    private var connection:ServiceConnection?=null
    private var pending:Bundle?=null
    private val handler=Handler(Looper.getMainLooper())
    private var connectionTimeout:Runnable?=null
    private var stopping=false
    private val replies=Messenger(object:Handler(Looper.getMainLooper()) {
        override fun handleMessage(msg:Message) {
            val value=msg.data.getString("text").orEmpty()
            when(msg.what) {
                2 -> append(value)
                3 -> { busy=false;waiting=false;stopping=false;runtimeStatus=if(value=="0")"Finished" else "Exit $value";append("\n[Exit code $value]\n");refresh() }
                5 -> {waiting=true;terminalOpen=true}
                6 -> runtimeStatus=value
            }
        }
    })
    private fun append(s:String) { output=(output+s).takeLast(150000) }
    private fun clearTimeout() {
        connectionTimeout?.let{handler.removeCallbacks(it)}
        connectionTimeout=null
    }
    private fun disconnect() {
        clearTimeout()
        val old=connection
        connection=null;runner=null;ready=false
        if(old!=null)try{unbindService(old)}catch(_:IllegalArgumentException){}
    }
    private fun runtimeLost(message:String) {
        val wasStopping=stopping
        disconnect();pending=null;busy=false;waiting=false;stopping=false
        runtimeStatus=if(wasStopping)"Stopped" else "Disconnected"
        append("\n"+message+"\n")
    }
    private fun dispatch() {
        val data=pending?:return
        pending=null;runtimeStatus="Starting";send(1,data)
    }
    private fun connectForRun() {
        if(ready&&runner?.binder?.isBinderAlive==true){dispatch();return}
        disconnect()
        runtimeStatus="Connecting"
        val current=object:ServiceConnection {
            override fun onServiceConnected(name:ComponentName?,binder:IBinder?) {
                if(connection!==this)return
                clearTimeout()
                if(binder==null){runtimeLost("Python service returned no binder. Tap Run to retry.");return}
                runner=Messenger(binder);ready=true;dispatch()
            }
            override fun onServiceDisconnected(name:ComponentName?) {
                if(connection===this)runtimeLost(if(stopping)"[Stopped]" else "[Python process disconnected. Tap Run to reconnect.]")
            }
            override fun onBindingDied(name:ComponentName?) {
                if(connection===this)runtimeLost("[Python service binding died. Tap Run to reconnect.]")
            }
            override fun onNullBinding(name:ComponentName?) {
                if(connection===this)runtimeLost("[Python service could not start. Tap Run to retry.]")
            }
        }
        connection=current
        try{
            if(!bindService(Intent(this,RunnerService::class.java),current,BIND_AUTO_CREATE)){
                runtimeLost("[Could not bind Python service. Tap Run to retry.]");return
            }
            val timeout=Runnable{if(connection===current&&!ready)runtimeLost("[Python service connection timed out. Tap Run to retry.]")}
            connectionTimeout=timeout;handler.postDelayed(timeout,20000)
        }catch(t:Exception){runtimeLost("[Connection error: "+t.message+"]")}
    }
    private fun send(what:Int,data:Bundle=Bundle()) {
        try{runner?.send(Message.obtain(null,what).apply{replyTo=replies;this.data=data})?:error("Service is not connected")}
        catch(t:Exception){runtimeLost("[Python service error: "+t.message+". Tap Run to retry.]")}
    }
    private fun stopRun() {
        if(!busy)return
        if(!ready){runtimeLost("[Stopped]");return}
        stopping=true;runtimeStatus="Stopping";send(4)
        handler.postDelayed({if(stopping)runtimeLost("[Stopped; connection reset]")},3000)
    }
    private fun safeFile(path:String):File {
        require(path.isNotBlank() && !path.startsWith("/") && !path.contains('\\') && path.split('/').none{it.isBlank()||it=="."||it==".."||it.startsWith(".")}) { "Invalid relative path" }
        val f=File(root,path).canonicalFile
        require(f.path.startsWith(root.canonicalPath+File.separator)) { "Path outside project" }
        return f
    }
    private fun refresh() {
        projects=roots.listFiles()?.filter{it.isDirectory&&!it.name.startsWith(".")}?.map{it.name}?.sorted().orEmpty()
        files=root.walkTopDown().onEnter{it==root||!it.name.startsWith(".")&&it.name!="__pycache__"}.drop(1).filter{!it.name.startsWith(".")}.take(3000).map{it.relativeTo(root).invariantSeparatorsPath to it.isDirectory}.toList().sortedBy{it.first}
    }
    private fun saveAll() {
        buffers.forEach { (name,value) -> safeFile(name).apply{parentFile?.mkdirs();writeText(value.text)} }
    }
    private fun saveOne() {
        try{saveAll();append("[Saved]\n")}catch(t:Exception){append(t.message.orEmpty()+"\n")}
    }
    private fun openFile(path:String) {
        try {
            val f=safeFile(path)
            require(f.isFile && f.length()<=2_000_000){"File is missing or larger than 2 MB"}
            if(path !in buffers) buffers[path]=TextFieldValue(f.readText())
            if(path !in tabs) tabs.add(path)
            selected=path;screen="Editor"
        }catch(t:Exception){append(t.message.orEmpty()+"\n");screen="Editor";terminalOpen=true}
    }
    private fun changeProject(name:String) {
        if(busy)return
        require(name.isNotBlank() && name!="." && name!=".." && !name.startsWith(".") && '/' !in name && '\\' !in name)
        saveAll()
        project=name;root.mkdirs();buffers.clear();undo.clear();redo.clear();tabs.clear();selected="";preview="https://preview.invalid/index.html";revision++;refresh()
        getPreferences(MODE_PRIVATE).edit().putString("project",name).apply()
        files.firstOrNull{!it.second&&extension(it.first) in listOf("py","html","js","css","txt","md","json")}?.let{openFile(it.first)}
        screen="Files"
    }
    private fun newPath(path:String,folder:Boolean) {
        val f=safeFile(path)
        require(!f.exists()){"Already exists"}
        if(folder) check(f.mkdirs()) else {f.parentFile?.mkdirs();f.writeText("")}
        refresh()
        if(!folder)openFile(path)
    }
    private fun start(path:String?,command:String?=null) {
        if(busy)return
        try{
            saveAll()
            if(path!=null) require(safeFile(path).isFile){"Python file not found"}
            busy=true;waiting=false;terminalOpen=true;screen="Editor"
            pending=Bundle().apply{putString("project",project);putString("path",path);putString("command",command)}
            connectForRun()
        }catch(t:Exception){busy=false;append(t.message.orEmpty()+"\n")}
    }
    private fun showStatic(path:String) {
        try{saveAll();require(safeFile(path).isFile);preview="https://preview.invalid/"+path.split('/').joinToString("/"){Uri.encode(it)};revision++;previewOpen=true}
        catch(t:Exception){append(t.message.orEmpty()+"\n");screen="Editor";terminalOpen=true}
    }
    private fun runSelected() {
        when(extension(selected)) {
            "py" -> {if(!busy){output="";append(prompt+"python $selected\n");start(selected)}}
            "html","htm" -> showStatic(selected)
            "css","js","mjs" -> {
                val entry=files.firstOrNull{!it.second&&it.first=="index.html"}?:files.firstOrNull{!it.second&&extension(it.first) in listOf("html","htm")}
                if(entry!=null)showStatic(entry.first)else{append("Create an HTML entry file to preview CSS/JS.\n");screen="Editor";terminalOpen=true}
            }
            else -> {append("Select a .py or .html file to run.\n");screen="Editor";terminalOpen=true}
        }
    }
    private fun terminal(raw:String) {
        val cmd=raw.trim()
        if(waiting){append(raw+"\n");send(2,Bundle().apply{putString("input",raw)});waiting=false;return}
        if(cmd.isEmpty())return
        if(cmd=="clear"){output="";return}
        append(prompt+cmd+"\n")
        when {
            cmd=="help" -> append("python <file.py> | python --version | pip install <package> | pip install -r requirements.txt | pip list | ls | pwd | clear\n")
            cmd=="pwd" -> append(root.absolutePath+"\n")
            cmd=="ls" -> append(files.joinToString("\n"){it.first+if(it.second) "/" else ""}+"\n")
            cmd=="python --version"||cmd=="python -V" -> start(null,"version")
            cmd.startsWith("python ") && !cmd.removePrefix("python ").startsWith("-") -> start(cmd.removePrefix("python ").trim().removeSurrounding("\"").removeSurrounding("'"))
            cmd=="pip list" || cmd.startsWith("pip install ") -> start(null,cmd)
            else -> append("Unsupported command. Type help. This is an embedded Python terminal, not a system shell.\n")
        }
    }
    private fun localPreview(url:String) {
        val uri=Uri.parse(url)
        if(uri.scheme=="http"&&uri.host in listOf("127.0.0.1","localhost")&&uri.port in 1..65535&&uri.userInfo==null){
            preview=url;revision++;previewOpen=true
        }else append("Use http://127.0.0.1:PORT or http://localhost:PORT\n")
    }
    override fun onCreate(state:Bundle?) {
        super.onCreate(state);enableEdgeToEdge()
        project=getPreferences(MODE_PRIVATE).getString("project","Workspace")?:"Workspace"
        root.mkdirs()
        if(root.listFiles().isNullOrEmpty() && project=="Workspace"){
            val legacy=File(filesDir,"projects/main.py")
            File(root,"main.py").writeText(getPreferences(MODE_PRIVATE).getString("draft",null)?:legacy.takeIf{it.isFile}?.readText()?:"print(\"Hello, Python!\")\n")
        }
        refresh()
        files.firstOrNull{!it.second&&it.first.endsWith(".py")}?.let{openFile(it.first)}
        setContent{Studio()}
    }
    override fun onStop(){try{saveAll()}catch(_:Exception){};super.onStop()}
    override fun onDestroy(){if(busy&&ready)send(4);disconnect();handler.removeCallbacksAndMessages(null);super.onDestroy()}
    private fun importFile(uri:Uri) {
        try {
            val name=contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use{if(it.moveToFirst())it.getString(0)else null} ?: "imported.txt"
            val f=safeFile(name)
            require(!f.exists()){"A file with that name already exists"}
            val bytes=contentResolver.openInputStream(uri)?.use{it.readNBytesCompat(2_000_001)}?:error("Cannot read file")
            require(bytes.size<=2_000_000){"File larger than 2 MB"}
            f.writeBytes(bytes);refresh();openFile(name)
        }catch(t:Exception){append(t.message.orEmpty()+"\n");screen="Editor";terminalOpen=true}
    }
    private fun importFolder(uri:Uri) {
        if(busy)return
        val source=DocumentFile.fromTreeUri(this,uri)?:return
        val name=(source.name?:"Imported").replace(Regex("[/\\\\]"),"_").trimStart('.').ifBlank{"Imported"}
        val dest=File(roots,name)
        if(dest.exists()){append("Project already exists: $name\n");return}
        append("Importing $name...\n")
        Thread {
            try {
                var count=0;var total=0L
                fun copy(doc:DocumentFile,target:File,depth:Int){
                    require(depth<30&&++count<=3000){"Import limit exceeded"}
                    if(doc.isDirectory){target.mkdirs();doc.listFiles().forEach{child->
                        val n=child.name?:return@forEach
                        if(n.startsWith(".")||n=="__pycache__"||n=="node_modules")return@forEach
                        require(n!=".."&&'/' !in n&&'\\' !in n)
                        copy(child,File(target,n),depth+1)
                    }}else{
                        contentResolver.openInputStream(doc.uri)?.use{input->
                            target.outputStream().use{out->val b=ByteArray(8192);while(true){val n=input.read(b);if(n<0)break;total+=n;require(total<=50_000_000){"Import exceeds 50 MB"};out.write(b,0,n)}}
                        }?:error("Unable to read "+doc.name)
                    }
                }
                copy(source,dest,0)
                runOnUiThread{refresh();if(!busy)changeProject(name);append("[Imported $name]\n")}
            }catch(t:Exception){dest.deleteRecursively();runOnUiThread{append("Import failed: "+t.message+"\n")}}
        }.start()
    }
    @Composable private fun Studio(){
        var dialog by remember{mutableStateOf("")}
        var value by remember{mutableStateOf("")}
        var error by remember{mutableStateOf("")}
        var menu by remember{mutableStateOf(false)}
        var command by remember{mutableStateOf("")}
        val keyboard=LocalSoftwareKeyboardController.current
        val focus=LocalFocusManager.current
        val clipboard=LocalClipboardManager.current
        var drawer by remember{mutableStateOf(false)}
        var search by remember{mutableStateOf("")}
        var searchOpen by remember{mutableStateOf(false)}
        var symbols by remember{mutableStateOf(false)}
        androidx.activity.compose.BackHandler(drawer){drawer=false}
        var address by remember(preview){mutableStateOf(if(preview.startsWith("http://"))preview else "http://127.0.0.1:5000")}
        val open=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){it?.let(::importFile)}
        val folder=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()){it?.let(::importFolder)}
        val export=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")){uri->
            if(uri!=null)try{contentResolver.openOutputStream(uri)?.use{it.write((buffers[selected]?.text?:"").toByteArray())}}catch(t:Exception){append(t.message.orEmpty()+"\n")}
        }
        MaterialTheme(colorScheme=darkColorScheme(primary=accent,background=background,surface=surface,onBackground=foreground,onSurface=foreground)){
            Box(Modifier.fillMaxSize().background(background).safeDrawingPadding().imePadding()){
            Column(Modifier.fillMaxSize()){
                Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal=10.dp),verticalAlignment=Alignment.CenterVertically){
                    TextButton(onClick={focus.clearFocus();keyboard?.hide();drawer=true}){Text("☰",fontSize=22.sp)}
                    LanguageMark(selected)
                    Text(selected.substringAfterLast('/').ifBlank{"Python"},Modifier.weight(1f).padding(start=8.dp),fontSize=17.sp,fontWeight=FontWeight.Medium,maxLines=1,overflow=TextOverflow.Ellipsis)
                    TextButton(onClick={searchOpen=!searchOpen}){Text("⌕",fontSize=23.sp)}
                    if(!busy) Button(onClick={focus.clearFocus();keyboard?.hide();runSelected()},enabled=selected.isNotEmpty(),shape=RoundedCornerShape(6.dp),colors=ButtonDefaults.buttonColors(containerColor=accent,contentColor=background),contentPadding=PaddingValues(horizontal=10.dp)){Text("▶ Run",fontSize=12.sp)}
                    if(busy) TextButton(onClick={stopRun()}){Text("■ Stop")}
                    Box{TextButton(onClick={menu=true}){Text("⋮",fontSize=20.sp)}
                        DropdownMenu(expanded=menu,onDismissRequest={menu=false}){
                            DropdownMenuItem(text={Text("Save")},onClick={menu=false;saveOne()})
                            DropdownMenuItem(text={Text("Localhost preview")},onClick={menu=false;dialog="Local URL";value=address;error=""})
                            DropdownMenuItem(text={Text("New project")},enabled=!busy,onClick={menu=false;dialog="Project";value="";error=""})
                            DropdownMenuItem(text={Text("Switch project")},enabled=!busy,onClick={menu=false;dialog="Switch"})
                            DropdownMenuItem(text={Text("Import folder")},enabled=!busy,onClick={menu=false;folder.launch(null)})
                            DropdownMenuItem(text={Text("Import file")},onClick={menu=false;open.launch(arrayOf("*/*"))})
                            DropdownMenuItem(text={Text("Export file")},enabled=selected.isNotEmpty(),onClick={menu=false;export.launch(selected.substringAfterLast('/'))})
                        }
                    }
                }
                HorizontalDivider(color=surface)
                Column(Modifier.weight(1f).fillMaxWidth()){

                        Row(Modifier.fillMaxWidth().background(surface).horizontalScroll(rememberScrollState())){
                            tabs.toList().forEach{path->
                                Row(Modifier.background(if(path==selected)Color(0xFF292D30) else background).height(38.dp).padding(start=8.dp),verticalAlignment=Alignment.CenterVertically){
                                    LanguageMark(path)
                                    Text(path.substringAfterLast('/'),Modifier.clickable{selected=path}.padding(horizontal=12.dp),color=if(path==selected)accent else muted,fontSize=12.sp)
                                    Text("×",Modifier.clickable{try{saveAll();tabs.remove(path);buffers.remove(path);if(selected==path)selected=tabs.lastOrNull().orEmpty()}catch(t:Exception){append(t.message.orEmpty())}}.padding(8.dp),color=muted)
                                }
                            }
                        }
                        if(selected.isEmpty()){Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.Center){TextButton(onClick={drawer=true}){Text("Open a file")}}}
                        else{
                            val path=selected
                            val current=buffers[path]?:TextFieldValue("")
                            val suggestions=remember(path,current.text,current.selection){completionList(path,current)}
                            if(searchOpen){OutlinedTextField(value=search,onValueChange={search=it},singleLine=true,label={Text("Find in file")},modifier=Modifier.fillMaxWidth(),trailingIcon={TextButton(onClick={val i=current.text.indexOf(search,current.selection.max).let{if(it<0)current.text.indexOf(search)else it};if(search.isNotEmpty()&&i>=0)buffers[path]=current.copy(selection=TextRange(i,i+search.length))}){Text("Next")}})}
                            Text(project+" / "+path,Modifier.padding(horizontal=12.dp,vertical=5.dp),fontSize=11.sp,color=muted)
                            val requester=remember(path){FocusRequester()}
                            val scroll=rememberScrollState()
                            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()){
                            val editorHeight=(maxHeight-22.dp).coerceAtLeast(0.dp)
                            Row(Modifier.fillMaxSize().verticalScroll(scroll).padding(top=10.dp,bottom=12.dp)){
                                Text((1..(current.text.count{it=='\n'}+1)).joinToString("\n"),style=monospace.copy(color=muted),modifier=Modifier.padding(horizontal=10.dp))
                                BasicTextField(value=current,onValueChange={next->
                                    val before=current.text
                                    val pos=next.selection.start
                                    if(next.text.length==before.length+1 && pos>0 && next.text[pos-1]=='\n'){
                                        val previous=next.text.substring(0,pos-1).substringAfterLast('\n')
                                        val indent=previous.takeWhile{it==' '||it=='\t'}+if(previous.trimEnd().endsWith(":")&&language(path)=="Python")"    " else ""
                                        edit(path,next.copy(text=next.text.substring(0,pos)+indent+next.text.substring(pos),selection=TextRange(pos+indent.length),composition=null))
                                    }else edit(path,next)
                                },modifier=Modifier.weight(1f).heightIn(min=editorHeight).focusRequester(requester).padding(end=10.dp),textStyle=monospace,cursorBrush=SolidColor(accent),visualTransformation=remember(path){highlighter(path)},decorationBox={inner->Box(Modifier.fillMaxWidth().heightIn(min=editorHeight)){Box(Modifier.matchParentSize().pointerInput(path){detectTapGestures{buffers[path]?.let{buffers[path]=it.copy(selection=TextRange(it.text.length))};requester.requestFocus();keyboard?.show()}});inner()}})
                            }
                            }
                            if(suggestions.isNotEmpty()) Row(Modifier.fillMaxWidth().background(surface).horizontalScroll(rememberScrollState()).padding(4.dp)){suggestions.forEach{item->TextButton(onClick={val v=buffers[path]?:return@TextButton;edit(path,applyCompletion(v,item))}){Text(item.label,fontSize=12.sp)}}}
                            if(symbols) Row(Modifier.fillMaxWidth().background(surface).horizontalScroll(rememberScrollState())){
                                listOf("Tab" to "    ","(" to "(",")" to ")","[" to "[","]" to "]","{" to "{","}" to "}","<" to "<",">" to ">","=" to "=",":" to ":","/" to "/","\"" to "\"","'" to "'").forEach{(label,insert)->
                                    Text(label,Modifier.clickable{
                                        val v=buffers[path]?:return@clickable;val a=v.selection.min;val b=v.selection.max
                                        edit(path,TextFieldValue(v.text.substring(0,a)+insert+v.text.substring(b),TextRange(a+insert.length)))
                                    }.padding(horizontal=12.dp,vertical=10.dp),fontFamily=FontFamily.Monospace,fontSize=13.sp)
                                }
                            }
                            
                        }
                }
                run {
                    HorizontalDivider(color=surface)
                    Row(Modifier.fillMaxWidth().background(surface).height(38.dp).padding(horizontal=10.dp),verticalAlignment=Alignment.CenterVertically){
                        Text(if(terminalOpen)"⌄  Terminal" else "›  Terminal",Modifier.weight(1f).clickable{terminalOpen=!terminalOpen},fontSize=13.sp,color=foreground)
                        Text(runtimeStatus,fontSize=11.sp,color=muted)
                        TextButton(onClick={output=""}){Text("Clear",fontSize=12.sp)}
                    }
                    if(terminalOpen){
                        Text(root.absolutePath,Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal=10.dp,vertical=3.dp),fontSize=10.sp,color=muted,maxLines=1)
                        Box(Modifier.fillMaxWidth().weight(0.35f).padding(10.dp)){
                            val scroll=rememberScrollState()
                            Column(Modifier.fillMaxSize().verticalScroll(scroll)){
                                LaunchedEffect(output){scroll.scrollTo(scroll.maxValue)}
                                SelectionContainer{Text(output.ifEmpty{"Run your code to see the output here."},style=monospace.copy(fontSize=13.sp))}
                            }
                        }
                        Row(Modifier.fillMaxWidth().background(surface).padding(horizontal=8.dp,vertical=2.dp),verticalAlignment=Alignment.CenterVertically){
                            Text(if(waiting)">" else "$",color=accent,modifier=Modifier.padding(8.dp))
                            BasicTextField(value=command,onValueChange={command=it},modifier=Modifier.weight(1f).heightIn(min=30.dp),singleLine=true,textStyle=monospace,cursorBrush=SolidColor(accent))
                            TextButton(onClick={val c=command;command="";terminal(c)},enabled=!busy||waiting){Text(if(waiting)"Send" else "Enter")}
                        }
                    }
                }
                HorizontalDivider(color=surface)
                val v=buffers[selected]?:TextFieldValue("")
                val prefix=v.text.take(v.selection.start)
                Row(Modifier.fillMaxWidth().background(surface).padding(6.dp),verticalAlignment=Alignment.CenterVertically){
                    Text("Ln "+(prefix.count{it=='\n'}+1)+", Col "+(prefix.substringAfterLast('\n').length+1),Modifier.weight(1f),fontSize=10.sp,color=muted)
                    Text("Spaces: 4   "+language(selected)+"   UTF-8",fontSize=10.sp,color=muted)
                }
                Row(Modifier.fillMaxWidth().height(44.dp),horizontalArrangement=Arrangement.SpaceEvenly,verticalAlignment=Alignment.CenterVertically){
                    listOf("⇥","↶","↷","▢","✂","▤","+").forEachIndexed{i,label->Text(label,Modifier.clickable{
                        val current=buffers[selected]?:return@clickable
                        when(i){0->insert(selected,"    ");1->history(selected,true);2->history(selected,false);3->clipboard.setText(AnnotatedString(current.text.substring(current.selection.min,current.selection.max)));4->{clipboard.setText(AnnotatedString(current.text.substring(current.selection.min,current.selection.max)));insert(selected,"")};5->insert(selected,clipboard.getText()?.text.orEmpty());6->symbols=!symbols}
                    }.padding(10.dp),fontSize=21.sp)}
                }
            }
            if(drawer){
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha=.55f)).clickable{drawer=false})
                Column(Modifier.fillMaxHeight().fillMaxWidth(.84f).background(surface).padding(12.dp)){
                    Row(verticalAlignment=Alignment.CenterVertically){Text("Explorer",Modifier.weight(1f),fontSize=20.sp,fontWeight=FontWeight.Medium);TextButton(onClick={drawer=false}){Text("×",fontSize=22.sp)}}
                    TextButton(onClick={dialog="Switch"}){Text(project+"  ⌄")}
                    Row(verticalAlignment=Alignment.CenterVertically){Text("FILES",Modifier.weight(1f),fontSize=11.sp,color=muted);TextButton(onClick={dialog="File";value="";error=""}){Text("+ File")};TextButton(onClick={dialog="Folder";value="";error=""}){Text("+ Folder")}}
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())){
                        files.forEach{(path,isDir)->Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)).background(if(path==selected)Color(0xFF29332A) else surface).clickable(enabled=!isDir){openFile(path);drawer=false}.padding(start=(8+path.count{it=='/'}.coerceAtMost(8)*12).dp,top=12.dp,bottom=12.dp),verticalAlignment=Alignment.CenterVertically){
                            if(isDir)Text("▱",color=muted)else LanguageMark(path)
                            Text(path.substringAfterLast('/'),Modifier.padding(start=10.dp),fontSize=13.sp,color=foreground)
                        }}
                    }
                    TextButton(onClick={drawer=false;menu=true}){Text("Project options")}
                }
            }
            }
            if(previewOpen){
                Dialog(onDismissRequest={previewOpen=false},properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)){
                    Column(Modifier.fillMaxSize().background(background).safeDrawingPadding()){
                        Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal=8.dp),verticalAlignment=Alignment.CenterVertically){
                            Text("Web preview",Modifier.weight(1f),fontSize=16.sp)
                            TextButton(onClick={revision++}){Text("Reload")}
                            TextButton(onClick={previewOpen=false}){Text("Close")}
                        }
                        Text(preview,Modifier.padding(horizontal=12.dp,vertical=4.dp),fontSize=11.sp,color=muted,maxLines=1,overflow=TextOverflow.Ellipsis)
                        key(project,revision,preview){
                            var web by remember{mutableStateOf<WebView?>(null)}
                            AndroidView(factory={ctx->ProjectPreview(ctx,root){line->append(line+"\n")}.also{web=it;it.loadUrl(preview)}},modifier=Modifier.weight(1f).fillMaxWidth())
                            DisposableEffect(Unit){onDispose{web?.stopLoading();web?.destroy()}}
                        }
                    }
                }
            }
            if(dialog=="Switch"){
                AlertDialog(onDismissRequest={dialog=""},title={Text("Projects")},text={Column(Modifier.heightIn(max=300.dp).verticalScroll(rememberScrollState())){projects.forEach{n->TextButton(onClick={changeProject(n);dialog=""}){Text(n)}}}},confirmButton={TextButton(onClick={dialog=""}){Text("Close")}})
            }else if(dialog.isNotEmpty()){
                AlertDialog(onDismissRequest={dialog=""},title={Text(if(dialog=="Local URL")"Local web server" else "New $dialog")},text={Column{OutlinedTextField(value=value,onValueChange={value=it;error=""},singleLine=true,label={Text(if(dialog=="Local URL")"URL" else if(dialog=="Project")"Name" else "Relative path")});if(error.isNotEmpty())Text(error,color=MaterialTheme.colorScheme.error,fontSize=12.sp)}},confirmButton={TextButton(onClick={
                    try{when(dialog){"Project"->{require(!File(roots,value.trim()).exists()){"Project exists"};changeProject(value.trim())};"Folder"->newPath(value.trim(),true);"File"->newPath(value.trim(),false);"Local URL"->{address=value.trim();localPreview(address)}};dialog=""}catch(t:Exception){error=t.message.orEmpty()}
                }){Text("OK")}},dismissButton={TextButton(onClick={dialog=""}){Text("Cancel")}})
            }
        }
    }
}
private fun java.io.InputStream.readNBytesCompat(limit:Int):ByteArray {
    val output=java.io.ByteArrayOutputStream();val buffer=ByteArray(8192)
    while(output.size()<limit){val n=read(buffer,0,minOf(buffer.size,limit-output.size()));if(n<0)break;output.write(buffer,0,n)}
    return output.toByteArray()
}
