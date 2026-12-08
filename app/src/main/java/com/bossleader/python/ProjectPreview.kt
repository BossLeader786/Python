package com.bossleader.python
import android.content.Context
import android.webkit.*
import android.net.Uri
import java.io.File
import java.io.ByteArrayInputStream

@Suppress("SetJavaScriptEnabled")
class ProjectPreview(context:Context, private val root:File, private val log:(String)->Unit):WebView(context){
    init{
        settings.javaScriptEnabled=true
        settings.domStorageEnabled=true
        settings.allowFileAccess=false
        settings.allowContentAccess=false
        settings.javaScriptCanOpenWindowsAutomatically=false
        settings.mixedContentMode=WebSettings.MIXED_CONTENT_NEVER_ALLOW
        settings.cacheMode=WebSettings.LOAD_NO_CACHE
        webChromeClient=object:WebChromeClient(){
            override fun onConsoleMessage(message:ConsoleMessage):Boolean{
                log("[JS] "+message.message()+" ("+message.lineNumber()+")")
                return true
            }
        }
        webViewClient=object:WebViewClient(){
            override fun shouldOverrideUrlLoading(view:WebView,request:WebResourceRequest):Boolean = !allowed(request.url)
            override fun shouldInterceptRequest(view:WebView,request:WebResourceRequest):WebResourceResponse?{
                val uri=request.url
                if(!allowed(uri))return response(403,"Forbidden")
                if(uri.host!="preview.invalid")return null
                return try{
                    val path=uri.path.orEmpty().trimStart('/').ifBlank{"index.html"}
                    val file=File(root,path).canonicalFile
                    if(!file.path.startsWith(root.canonicalPath+File.separator)||path.split('/').any{it.startsWith(".")}||!file.isFile)response(404,"Not found")
                    else{
                        val mime=when(file.extension.lowercase()){
                            "html","htm"->"text/html";"css"->"text/css";"js","mjs"->"application/javascript";"json"->"application/json";"svg"->"image/svg+xml";"wasm"->"application/wasm";else->MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase())?:"application/octet-stream"
                        }
                        WebResourceResponse(mime,if(mime.startsWith("text/")||mime.contains("javascript")||mime.contains("json"))"UTF-8" else null,file.inputStream())
                    }
                }catch(_:Exception){response(404,"Not found")}
            }
        }
    }
    private fun allowed(uri:Uri):Boolean =
        (uri.scheme=="https"&&uri.host=="preview.invalid"&&uri.userInfo==null)||
        (uri.scheme=="http"&&uri.host in listOf("127.0.0.1","localhost")&&uri.userInfo==null)
    private fun response(code:Int,message:String)=WebResourceResponse("text/plain","UTF-8",code,message,mapOf("Cache-Control" to "no-store"),ByteArrayInputStream(message.toByteArray()))
}
