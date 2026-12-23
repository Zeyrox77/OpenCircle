package org.opencircle.authentication.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean

const val LIFE360_LOGIN_URL = "https://www.life360.com/login"
private val ALLOWED_ORIGINS = setOf("https://www.life360.com", "https://life360.com", "https://*.life360.com")

enum class TokenSource {
    OAUTH_RESPONSE,
    WEB_STORAGE
}

private const val BRIDGE_NAME = "OpenCircleBridge"

private val HOOK_JS = """
(function() {
  try {
    if (window.__ocHooked) return;
    window.__ocHooked = true;
    function report(tok, src) {
      try {
        if (typeof tok === 'string' && tok.length > 20 && !window.__ocSent && window.OpenCircleBridge) {
          window.__ocSent = true;
          window.OpenCircleBridge.postMessage(JSON.stringify({ t: tok, s: src }));
        }
      } catch (e) {}
    }
    function inspect(url, text) {
      try {
        if (!url || !/oauth2\/token|\/token/i.test(String(url))) return;
        if (!text || typeof text !== 'string') return;
        var j = JSON.parse(text);
        if (j && typeof j.access_token === 'string') {
          report(j.access_token, 'oauth');
        }
      } catch (e) {}
    }
    if (window.fetch) {
      var origFetch = window.fetch;
      window.fetch = function(input, init) {
        var reqUrl = (typeof input === 'string') ? input : (input && input.url ? input.url : '');
        return origFetch.apply(this, arguments).then(function(res) {
          try {
            res.clone().text().then(function(txt) { inspect(reqUrl, txt); }).catch(function() {});
          } catch (e) {}
          return res;
        });
      };
    }
    if (window.XMLHttpRequest) {
      var origOpen = XMLHttpRequest.prototype.open;
      XMLHttpRequest.prototype.open = function(method, url) {
        try {
          this.__ocUrl = url;
          this.addEventListener('load', function() {
            try {
              var body = '';
              if (this.responseType === 'json' && this.response) {
                body = JSON.stringify(this.response);
              } else if (!this.responseType || this.responseType === 'text') {
                body = this.responseText;
              }
              inspect(this.__ocUrl, body);
            } catch (e) {}
          });
        } catch (e) {}
        return origOpen.apply(this, arguments);
      };
    }
  } catch (e) {}
})();
""".trimIndent()

private val STORAGE_SCAN_JS = """
(function() {
  try {
    if (!window.OpenCircleBridge || window.__ocSent) return;
    function report(tok) {
      if (typeof tok === 'string' && tok.length > 20 && !window.__ocSent) {
        window.__ocSent = true;
        window.OpenCircleBridge.postMessage(JSON.stringify({ t: tok, s: 'storage' }));
      }
    }
    var keyRegex = /^(access_?token|LIFE360_AUTH_TOKEN|authToken)$/i;
    function scanStorage(store) {
      if (!store) return;
      for (var i = 0; i < store.length; i++) {
        var k = store.key(i);
        var v = store.getItem(k);
        if (!v) continue;
        if (keyRegex.test(k) && v.length > 20) {
          report(v);
          return;
        }
        try {
          var parsed = JSON.parse(v);
          if (parsed && typeof parsed === 'object') {
            if (typeof parsed.access_token === 'string') { report(parsed.access_token); return; }
            for (var pk in parsed) {
              if (parsed[pk] && typeof parsed[pk] === 'object' && typeof parsed[pk].access_token === 'string') {
                report(parsed[pk].access_token);
                return;
              }
            }
          }
        } catch (e) {}
      }
    }
    scanStorage(window.localStorage);
    if (!window.__ocSent) scanStorage(window.sessionStorage);
    if (!window.__ocSent && document.cookie) {
      var parts = document.cookie.split(';');
      for (var c = 0; c < parts.length; c++) {
        var kv = parts[c].trim();
        var eq = kv.indexOf('=');
        if (eq > 0) {
          var ck = kv.substring(0, eq).trim();
          var cv = decodeURIComponent(kv.substring(eq + 1).trim());
          if ((ck === 'LIFE360_AUTH_TOKEN' || ck === 'access_token') && cv.length > 20) {
            report(cv);
            break;
          }
        }
      }
    }
  } catch (e) {}
})();
""".trimIndent()

@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Life360WebLoginScreen(
    onTokenCaptured: (String, TokenSource) -> Unit,
    onCancel: () -> Unit,
    onUnsupported: () -> Unit
) {
    val supported = remember {
        WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) &&
            WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)
    }
    var isLoading by remember { mutableStateOf(true) }
    val delivered = remember { AtomicBoolean(false) }

    LaunchedEffect(supported) {
        if (!supported) {
            onUnsupported()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Sign in with Life360") },
                navigationIcon = {
                    IconButton(onClick = onCancel) {
                        Icon(Icons.Outlined.Close, contentDescription = "Close")
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Row(
                    modifier = Modifier.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Outlined.Lock, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "You sign in directly on life360.com. OpenCircle never sees your password — it only stores the session token Life360 issues to you, encrypted with Android Keystore.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }

            if (isLoading && supported) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            if (supported) {
                val bgArgb = MaterialTheme.colorScheme.background.toArgb()
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            setBackgroundColor(bgArgb)
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            CookieManager.getInstance().setAcceptCookie(true)
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?
                                ): Boolean {
                                    val scheme = request?.url?.scheme?.lowercase()
                                    return scheme != "https"
                                }

                                override fun onPageStarted(
                                    view: WebView?,
                                    url: String?,
                                    favicon: Bitmap?
                                ) {
                                    isLoading = true
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    isLoading = false
                                    if (url != null) {
                                        val uri = android.net.Uri.parse(url)
                                        val host = uri.host?.lowercase().orEmpty()
                                        val path = uri.path?.lowercase().orEmpty()
                                        if (host.endsWith("life360.com") && !path.contains("login")) {
                                            view?.evaluateJavascript(STORAGE_SCAN_JS, null)
                                        }
                                    }
                                }
                            }

                            WebViewCompat.addWebMessageListener(
                                this,
                                BRIDGE_NAME,
                                ALLOWED_ORIGINS
                            ) { view, message, _, _, _ ->
                                val raw = message.data ?: return@addWebMessageListener
                                val parsed = runCatching { JSONObject(raw) }.getOrNull()
                                    ?: return@addWebMessageListener
                                val token = parsed.optString("t").trim()
                                val src = if (parsed.optString("s") == "storage") {
                                    TokenSource.WEB_STORAGE
                                } else {
                                    TokenSource.OAUTH_RESPONSE
                                }
                                if (token.length > 20 && delivered.compareAndSet(false, true)) {
                                    CookieManager.getInstance().removeAllCookies(null)
                                    WebStorage.getInstance().deleteAllData()
                                    view.clearCache(true)
                                    onTokenCaptured(token, src)
                                }
                            }

                            WebViewCompat.addDocumentStartJavaScript(
                                this,
                                HOOK_JS,
                                ALLOWED_ORIGINS
                            )

                            loadUrl(LIFE360_LOGIN_URL)
                        }
                    },
                    onRelease = { webView ->
                        webView.destroy()
                    }
                )
            }
        }
    }
}
