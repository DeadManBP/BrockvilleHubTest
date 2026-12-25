package ca.brockvillehub.test

import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {
    private lateinit var webView: WebView
    private val notifPermissionCode = 1001

    /** JS bridge for native event reminders: window.Android.scheduleReminder(...) etc. */
    inner class ReminderBridge {
        @JavascriptInterface
        fun hasNotificationPermission(): String {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return "yes"
            return if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) "yes" else "no"
        }

        @JavascriptInterface
        fun requestNotificationPermission() {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                onReminderPermissionResult(true)
                return
            }
            runOnUiThread {
                requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), notifPermissionCode)
            }
        }

        @JavascriptInterface
        fun scheduleReminder(id: String, title: String, triggerAtMillis: Long, location: String, whenText: String): String {
            if (triggerAtMillis <= System.currentTimeMillis()) return "past"
            if (hasNotificationPermission() != "yes") return "no-permission"
            val ok = ReminderAlarm.schedule(this@MainActivity, Reminder(id, title, triggerAtMillis, location, whenText))
            return if (ok) "ok" else "past"
        }

        @JavascriptInterface
        fun cancelReminder(id: String): String {
            ReminderAlarm.cancel(this@MainActivity, id)
            return "ok"
        }
    }

    private fun onReminderPermissionResult(granted: Boolean) {
        if (::webView.isInitialized) {
            webView.evaluateJavascript("window.onReminderPermissionResult && window.onReminderPermissionResult($granted)", null)
        }
    }

    // Open a URL in a real browser app (not the Facebook app, not this app's WebView).
    // Returns true if the URL was handed off, false to let the WebView load it instead.
    private fun openInRealBrowser(url: String): Boolean {
        // Find a browser package (anything that handles https but is not Facebook / this app).
        return try {
            val probe = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.example.com/"))
            val handlers = packageManager.queryIntentActivities(probe, android.content.pm.PackageManager.MATCH_ALL)
            var browserPkg: String? = null
            for (info in handlers) {
                val pkg = info.activityInfo.packageName
                if (pkg != "com.facebook.katana" && pkg != "com.facebook.lite" && pkg != packageName) {
                    browserPkg = pkg
                    break
                }
            }
            val browserIntent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            if (browserPkg != null) {
                browserIntent.setPackage(browserPkg)
            }
            startActivity(browserIntent)
            true
        } catch (_: Exception) {
            false
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == notifPermissionCode) {
            val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
            onReminderPermissionResult(granted)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        webView = WebView(this)
        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String) {
                super.onPageFinished(view, url)
                view.evaluateJavascript("window.HUB_VERSION_CODE=" + BuildConfig.VERSION_CODE + ";window.HUB_VERSION_NAME='" + BuildConfig.VERSION_NAME + "';", null)
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url.toString()
                if (url.contains("/releases/download/") || url.endsWith(".apk")) {
                    // App update download: hand to the browser so Android can download and install it.
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    } catch (_: Exception) {
                        return false
                    }
                    return true
                }
                val lowerUrl = url.lowercase()
                if (lowerUrl.endsWith(".pdf") || lowerUrl.contains(".pdf?") || lowerUrl.contains(".pdf#")) {
                    // PDFs (transit route map, collection calendars): the WebView cannot
                    // render them, so hand them to the browser/PDF viewer instead.
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    } catch (_: Exception) {
                        return false
                    }
                    return true
                }
                if (url.startsWith("https://www.facebook.com/") ||
                    url.startsWith("https://facebook.com/") ||
                    url.startsWith("https://m.facebook.com/")) {
                    // Open the specific Facebook Page (e.g. BrockvilleON), not the main feed.
                    // The Facebook app ignores the Page path on both https and facewebmodal links
                    // and lands on News Feed, so open the full Page URL in a real browser instead.
                    return openInRealBrowser(url)
                }
                if (url.contains("tatasbrockville.ca")) {
                    // Tata's ordering site challenges embedded WebViews (bot check);
                    // open it in a real browser instead.
                    return openInRealBrowser(url)
                }
                if (url.startsWith("https://www.google.com/maps/") ||
                    url.startsWith("https://maps.google.com/") ||
                    url.startsWith("geo:") ||
                    url.startsWith("intent:")) {
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    } catch (_: Exception) {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/maps/search/?api=1&query=Brockville+Ontario")))
                    }
                    return true
                }
                if (url.startsWith("https://calendar.google.com/")) {
                    // Event reminders: open Google Calendar in the browser/app where the
                    // user is signed in, not inside the WebView.
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    } catch (_: Exception) {
                        return false
                    }
                    return true
                }
                if (url.startsWith("http://")) {
                    // Cleartext HTTP sites (blocked inside the WebView on modern Android,
                    // so those buttons look dead): open them in a real browser instead.
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    } catch (_: Exception) {
                        return false
                    }
                    return true
                }
                if (url.startsWith("tel:") || url.startsWith("sms:") || url.startsWith("mailto:")) {
                    // Phone, text and email links: hand to the dialer, messaging or mail app.
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    } catch (_: Exception) {
                        return false
                    }
                    return true
                }
                return false
            }
        }
        webView.webChromeClient = WebChromeClient()
        webView.addJavascriptInterface(ReminderBridge(), "Android")
        // Re-arm any event reminders after an app update (alarms survive updates,
        // but this keeps everything in sync if the schedule was ever cleared).
        ReminderStore.rescheduleAll(this)
        setContentView(webView)
        webView.loadUrl("file:///android_asset/index.html")

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.url == "file:///android_asset/index.html") {
                    webView.evaluateJavascript(
                        "(function(){var b=document.querySelector('.bottom .active');return (b&&b.dataset&&b.dataset.p)||'home';})()"
                    ) { page ->
                        if (page.contains("home")) {
                            isEnabled = false
                            onBackPressedDispatcher.onBackPressed()
                        } else {
                            webView.evaluateJavascript("history.back()", null)
                        }
                    }
                } else if (webView.canGoBack()) {
                    webView.goBack()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
    }
}
