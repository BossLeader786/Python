package com.bossleader.python.ui

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Monitor
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.ScreenshotMonitor
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import com.bossleader.python.preview.PreviewServer
import com.bossleader.python.preview.Resolution

private val Ink = Color(0xff202124)

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun WebPreview(server: PreviewServer, back: () -> Unit) {
    val context = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    var resolutionDialog by remember { mutableStateOf(false) }
    var desktop by remember(server) { mutableStateOf(false) }
    var resolution by remember(server) { mutableStateOf(Resolution.options.first()) }
    var browserError by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().background(Header)) {
        Row(Modifier.fillMaxWidth().height(57.dp), verticalAlignment = Alignment.CenterVertically) {
            Action(Icons.AutoMirrored.Outlined.ArrowBack, "Back to editor", size = 48, click = back)
            Column(Modifier.weight(1f)) {
                Text(server.entry.substringAfterLast('/'), color = TextColor, fontSize = 16.sp,
                    fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("Preview", color = Muted, fontSize = 11.sp)
            }
            Box(Modifier.padding(end = 8.dp)) {
                Action(Icons.Outlined.MoreVert, "Preview options", size = 44) { menu = true }
                MaterialTheme(colorScheme = lightColorScheme(primary = Blue, onSurface = Ink)) {
                    DropdownMenu(menu, { menu = false }, containerColor = Color.White,
                        modifier = Modifier.width(210.dp), shape = RoundedCornerShape(7.dp)) {
                        DropdownMenuItem(
                            text = { Text("Open in Browser", fontSize = 13.sp) },
                            leadingIcon = { Icon(Icons.Outlined.Language, null, Modifier.size(17.dp)) },
                            onClick = {
                                menu = false
                                try {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(server.browserUrl)))
                                } catch (_: ActivityNotFoundException) {
                                    browserError = true
                                }
                            },
                            modifier = Modifier.height(38.dp)
                        )
                        DropdownMenuItem(
                            text = { Text("Desktop mode", fontSize = 13.sp) },
                            leadingIcon = { Icon(Icons.Outlined.Monitor, null, Modifier.size(17.dp)) },
                            trailingIcon = { Switch(desktop, null, Modifier.padding(start = 3.dp)) },
                            onClick = { desktop = !desktop; menu = false },
                            modifier = Modifier.height(41.dp)
                        )
                        DropdownMenuItem(
                            text = { Text("Screen Resolution", fontSize = 13.sp) },
                            leadingIcon = { Icon(Icons.Outlined.ScreenshotMonitor, null, Modifier.size(17.dp)) },
                            onClick = { menu = false; resolutionDialog = true },
                            modifier = Modifier.height(38.dp)
                        )
                    }
                }
            }
        }
        HorizontalDivider(color = Line)
        key(server) {
            AndroidView(
                factory = {
                    WebView(it).apply {
                        setBackgroundColor(android.graphics.Color.WHITE)
                        settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            allowFileAccess = false
                            allowContentAccess = false
                            javaScriptCanOpenWindowsAutomatically = false
                            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            cacheMode = WebSettings.LOAD_NO_CACHE
                        }
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                                !server.owns(request.url)
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth().weight(1f),
                update = { webView ->
                    val configuration = desktop to resolution
                    if (webView.tag != configuration) {
                        webView.tag = configuration
                        webView.settings.userAgentString = if (desktop) {
                            val version = Regex("Chrome/[0-9.]+").find(WebSettings.getDefaultUserAgent(context))?.value ?: "Chrome"
                            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) $version Safari/537.36"
                        } else WebSettings.getDefaultUserAgent(context)
                        val viewport = if (desktop && resolution.width == 0) Resolution.desktop else resolution
                        webView.settings.useWideViewPort = viewport.width == 0
                        webView.settings.loadWithOverviewMode = false
                        webView.setInitialScale(0)
                        webView.loadUrl(server.url(viewport))
                    }
                },
                onRelease = { it.stopLoading(); it.destroy() }
            )
        }
    }
    if (resolutionDialog) {
        MaterialTheme(colorScheme = lightColorScheme(primary = Blue, onSurface = Ink)) {
            Dialog(onDismissRequest = { resolutionDialog = false }) {
                Surface(
                    shape = RoundedCornerShape(13.dp), color = Color.White,
                    modifier = Modifier.widthIn(max = 340.dp)
                ) {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 12.dp)) {
                        Text("Screen Resolution", Modifier.padding(start = 20.dp, top = 8.dp, bottom = 10.dp),
                            color = Ink, fontWeight = FontWeight.SemiBold, fontSize = 19.sp)
                        Resolution.options.forEach { preset ->
                            Row(
                                Modifier.fillMaxWidth().height(43.dp)
                                    .clickable { resolution = preset; resolutionDialog = false }
                                    .padding(horizontal = 19.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(selected = resolution == preset, onClick = null)
                                Text(preset.title, Modifier.padding(start = 12.dp), fontSize = 14.sp, color = Ink)
                            }
                        }
                        TextButton(onClick = { resolutionDialog = false },
                            modifier = Modifier.align(Alignment.End).padding(end = 10.dp)) { Text("Cancel") }
                    }
                }
            }
        }
    }
    if (browserError) {
        AlertDialog(onDismissRequest = { browserError = false }, title = { Text("No browser installed") },
            confirmButton = { TextButton(onClick = { browserError = false }) { Text("Close") } })
    }
}
