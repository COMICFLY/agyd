package io.github.comicfly.agyd.ui.screens

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Message
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.comicfly.agyd.data.remote.AntigravityRemoteClient
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private const val GOOGLE_LOGIN_URL =
    "https://accounts.google.com/ServiceLogin?continue=https%3A%2F%2Fantigravity.google.com%2Fremote-control"

/**
 * Reusable 3-way segmented mode switcher ("本机" / "远程PC" / "官方远程") displayed at the top of the sidebar.
 */
@Composable
internal fun SidebarModeSwitcher(
    isRemoteActive: Boolean,
    isRemotePcDaemonActive: Boolean = false,
    onSelectLocal: () -> Unit,
    onSelectRemotePc: () -> Unit = onSelectLocal,
    onSelectRemote: () -> Unit,
    modifier: Modifier = Modifier
) {
    val primary = MiuixTheme.colorScheme.primary
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val onDeviceSelected = !isRemoteActive && !isRemotePcDaemonActive
    val remotePcSelected = !isRemoteActive && isRemotePcDaemonActive
    val officialRemoteSelected = isRemoteActive

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MiuixTheme.colorScheme.surface.copy(alpha = 0.48f))
            .border(0.75.dp, MiuixTheme.colorScheme.outline.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(11.dp))
                .background(if (onDeviceSelected) MiuixTheme.colorScheme.surface else Color.Transparent)
                .clickable(onClick = onSelectLocal)
                .padding(vertical = 7.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "本机",
                fontSize = 12.sp,
                fontWeight = if (onDeviceSelected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (onDeviceSelected) primary else muted
            )
        }
        Box(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(11.dp))
                .background(if (remotePcSelected) MiuixTheme.colorScheme.surface else Color.Transparent)
                .clickable(onClick = onSelectRemotePc)
                .padding(vertical = 7.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "远程PC",
                fontSize = 12.sp,
                fontWeight = if (remotePcSelected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (remotePcSelected) primary else muted
            )
        }
        Box(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(11.dp))
                .background(if (officialRemoteSelected) MiuixTheme.colorScheme.surface else Color.Transparent)
                .clickable(onClick = onSelectRemote)
                .padding(vertical = 7.dp),
            contentAlignment = Alignment.Center
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                RemoteGlobeGlyph(
                    color = if (officialRemoteSelected) primary else muted,
                    modifier = Modifier.size(12.dp)
                )
                Text(
                    text = "官方远程",
                    fontSize = 12.sp,
                    fontWeight = if (officialRemoteSelected) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (officialRemoteSelected) primary else muted
                )
            }
        }
    }
}

/**
 * Login-only WebView dialog whose sole purpose is signing in to Google to capture session cookies
 * (`SAPISID` / `__Secure-3PAPISID`) for [AntigravityRemoteClient]. Auto-closes as soon as login completes.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun GoogleCredentialLoginDialog(
    onCredentialsCaptured: () -> Unit,
    onDismiss: () -> Unit
) {
    val onSurface = MiuixTheme.colorScheme.onSurface
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val primary = MiuixTheme.colorScheme.primary
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    var progress by remember { mutableIntStateOf(0) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var capturedOnce by remember { mutableStateOf(false) }

    fun checkAndCaptureIfReady(url: String?) {
        if (capturedOnce) return
        val onTarget = url != null &&
            url.startsWith("https://antigravity.google.com", ignoreCase = true)
        if (onTarget) {
            CookieManager.getInstance().flush()
            if (AntigravityRemoteClient.hasCredentials()) {
                capturedOnce = true
                onCredentialsCaptured()
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.stopLoading()
            webViewRef?.destroy()
            webViewRef = null
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MiuixTheme.colorScheme.background)
                .padding(top = statusBarTop, bottom = navBarBottom)
                .imePadding()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(onSurface.copy(alpha = 0.08f))
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center
                ) {
                    Text("×", fontSize = 17.sp, color = onSurface)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "登录 Google 获取远程凭据",
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = onSurface
                    )
                    Text(
                        text = "登录完成后将自动关闭网页并切回原生界面",
                        fontSize = 11.sp,
                        color = muted
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(primary.copy(alpha = 0.14f))
                        .clickable {
                            CookieManager.getInstance().flush()
                            if (AntigravityRemoteClient.hasCredentials()) {
                                capturedOnce = true
                                onCredentialsCaptured()
                            }
                        }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Text("已完成", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = primary)
                }
            }

            if (progress in 1..99) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp)
                        .background(onSurface.copy(alpha = 0.08f))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(progress / 100f)
                            .height(2.dp)
                            .background(primary)
                    )
                }
            }

            AndroidView(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                factory = { ctx ->
                    WebView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        isFocusable = true
                        isFocusableInTouchMode = true
                        requestFocus(View.FOCUS_DOWN)
                        setOnTouchListener { v, event ->
                            if (event.action == MotionEvent.ACTION_DOWN || event.action == MotionEvent.ACTION_UP) {
                                if (!v.hasFocus()) v.requestFocus()
                            }
                            false
                        }
                        val cm = CookieManager.getInstance()
                        cm.setAcceptCookie(true)
                        cm.setAcceptThirdPartyCookies(this, true)

                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.useWideViewPort = true
                        settings.loadWithOverviewMode = true
                        settings.javaScriptCanOpenWindowsAutomatically = true
                        settings.setSupportMultipleWindows(true)
                        settings.userAgentString = settings.userAgentString
                            .replace("; wv", "")
                            .replace("Version/4.0 ", "")

                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): Boolean {
                                if (request?.isForMainFrame == false) return false
                                val uri = request?.url ?: return false
                                val scheme = uri.scheme?.lowercase().orEmpty()
                                if (scheme in setOf("http", "https", "about", "blob", "data")) {
                                    checkAndCaptureIfReady(uri.toString())
                                    return false
                                }
                                if (scheme == "intent") {
                                    val fallback = runCatching {
                                        Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME)
                                            .getStringExtra("browser_fallback_url")
                                    }.getOrNull()
                                    if (!fallback.isNullOrBlank()) view?.loadUrl(fallback)
                                }
                                return true
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                checkAndCaptureIfReady(url)
                            }
                        }

                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                progress = newProgress
                            }

                            override fun onCreateWindow(
                                view: WebView?,
                                isDialog: Boolean,
                                isUserGesture: Boolean,
                                resultMsg: Message?
                            ): Boolean {
                                val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                                val hostView = view ?: return false
                                val tempPopup = WebView(hostView.context).apply {
                                    settings.javaScriptEnabled = true
                                    webViewClient = object : WebViewClient() {
                                        override fun shouldOverrideUrlLoading(
                                            popupView: WebView?,
                                            request: WebResourceRequest?
                                        ): Boolean {
                                            val popupUrl = request?.url?.toString().orEmpty()
                                            if (popupUrl.startsWith("http://") || popupUrl.startsWith("https://")) {
                                                hostView.loadUrl(popupUrl)
                                            }
                                            popupView?.destroy()
                                            return true
                                        }
                                    }
                                }
                                transport.webView = tempPopup
                                resultMsg.sendToTarget()
                                return true
                            }
                        }

                        loadUrl(GOOGLE_LOGIN_URL)
                        webViewRef = this
                    }
                }
            )
        }
    }
}

/**
 * Custom lightweight vector glyph for Remote Control mode.
 */
@Composable
internal fun RemoteGlobeGlyph(
    color: Color,
    modifier: Modifier = Modifier.size(16.dp)
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val r = minOf(w, h) * 0.42f
        val cx = w / 2f
        val cy = h / 2f
        val stroke = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round)
        drawCircle(color = color, radius = r, center = Offset(cx, cy), style = stroke)
        drawLine(
            color = color,
            start = Offset(cx - r, cy),
            end = Offset(cx + r, cy),
            strokeWidth = 1.3.dp.toPx(),
            cap = StrokeCap.Round
        )
        drawOval(
            color = color,
            topLeft = Offset(cx - r * 0.45f, cy - r),
            size = androidx.compose.ui.geometry.Size(r * 0.90f, r * 2f),
            style = Stroke(width = 1.3.dp.toPx())
        )
    }
}
