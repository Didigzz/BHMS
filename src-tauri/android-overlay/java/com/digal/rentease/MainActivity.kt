package com.digal.rentease

import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.KeyEvent
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import java.util.concurrent.atomic.AtomicInteger

class MainActivity : TauriActivity() {
  private lateinit var releaseUpdater: ReleaseUpdater

  // Depth of open overlays (room-details sheet / modals), mirrored from JS via
  // the AndroidBridge interface. Read on the back callbacks, written on a
  // WebView background thread — hence the atomic.
  private val overlayDepth = AtomicInteger(0)
  private var webView: WebView? = null

  // One back decision shared by both dispatch paths (API 33+ predictive back
  // and the legacy pre-33 key path): close the topmost overlay if one is open;
  // otherwise minimize the app (the platform default for a single-activity app).
  private fun handleBack(): Boolean {
    val overlayOpen = overlayDepth.get() > 0
    Log.d("RentEaseBack", "back handled via main handler, overlayDepth=" + overlayDepth.get())
    if (overlayOpen) {
      webView?.evaluateJavascript(
        "window.__renteaseCloseTopOverlay && window.__renteaseCloseTopOverlay()",
        null
      )
    }
    return overlayOpen
  }

  private fun handleBackPress() {
    if (!handleBack()) {
      moveTaskToBack(true)
    }
  }

  // WryActivity's open hook — called with the WebView right after it is set
  // up. Attach the JS interface the frontend uses to sync the overlay depth,
  // and (API 33+) take over back dispatch from the WebView's own callback.
  override fun onWebViewCreate(webView: WebView) {
    this.webView = webView
    webView.addJavascriptInterface(
      object : Any() {
        @JavascriptInterface
        fun setOverlayDepth(depth: Int) {
          overlayDepth.set(depth)
        }
      },
      "AndroidBridge"
    )

    // Belt-and-suspenders for the LEGACY back-key path (Android < 13, or any
    // device/OEM where predictive back never engages): WebView.onKeyDown
    // consumes KEYCODE_BACK by calling goBack() whenever it has history — the
    // same "back navigates to another page" bug. An OnKeyListener runs BEFORE
    // onKeyDown in View.dispatchKeyEvent, so consuming BACK here prevents the
    // WebView from ever seeing it. On 13+ with predictive back enabled this
    // listener never fires (the system routes back to the dispatcher instead).
    webView.setOnKeyListener { _, keyCode, _ ->
      if (keyCode == KeyEvent.KEYCODE_BACK) {
        handleBackPress()
        true
      } else {
        false
      }
    }

    // On Android 13+ the WebView registers its OWN OnBackInvokedCallback
    // (PRIORITY_DEFAULT) that calls goBack() whenever it has history — it
    // consumes every back press and never consults the app, so the back
    // button/gesture navigated the SPA to another page instead of closing the
    // open overlay. Register ours at PRIORITY_OVERLAY on the same dispatcher
    // so we win: overlay open -> close it, otherwise -> minimize the app.
    // NOTE: on Android 13 this path only engages because the manifest sets
    // android:enableOnBackInvokedCallback="true" (opt-in on API 33; default
    // on from API 34).
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      registerHighPriorityBackCallback(webView)
    }
  }

  private fun registerHighPriorityBackCallback(webView: WebView, attempts: Int = 0) {
    // The view's dispatcher only exists once the view is attached to a window;
    // wry attaches it right after this hook runs, so retry on the next UI pass.
    if (attempts > 10) return
    val dispatcher = webView.findOnBackInvokedDispatcher()
    if (dispatcher == null) {
      webView.post { registerHighPriorityBackCallback(webView, attempts + 1) }
      return
    }
    dispatcher.registerOnBackInvokedCallback(
      OnBackInvokedDispatcher.PRIORITY_OVERLAY,
      OnBackInvokedCallback {
        Log.d("RentEaseBack", "back handled via OnBackInvokedCallback")
        handleBackPress()
      }
    )
  }

  // Forwards the API 24-28 WRITE_EXTERNAL_STORAGE dialog result to the export
  // plugins, which hold their unresolved Invoke until the user decides (see
  // PDFSaver.kt / BackupSaver.kt). API 29+ (scoped storage) never requests
  // permissions. Each plugin ignores request codes that are not its own.
  override fun onRequestPermissionsResult(
    requestCode: Int,
    permissions: Array<out String>,
    grantResults: IntArray
  ) {
    super.onRequestPermissionsResult(requestCode, permissions, grantResults)
    PDFSaver.instance?.onRequestPermissionsResult(requestCode, grantResults)
    BackupSaver.instance?.onRequestPermissionsResult(requestCode, grantResults)
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    enableEdgeToEdge()
    super.onCreate(savedInstanceState)

    // Legacy (< API 33) back path: without predictive back the back key comes
    // through the activity dispatcher instead of an OnBackInvokedCallback.
    onBackPressedDispatcher.addCallback(
      this,
      object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
          Log.d("RentEaseBack", "back handled via OnBackPressedCallback")
          handleBackPress()
        }
      }
    )
    releaseUpdater = ReleaseUpdater(this)
    releaseUpdater.start(savedInstanceState)
  }

  override fun onResume() {
    super.onResume()
    releaseUpdater.onResume()
  }

  override fun onPause() {
    releaseUpdater.onPause()
    super.onPause()
  }

  override fun onDestroy() {
    releaseUpdater.onDestroy()
    super.onDestroy()
  }

  override fun onSaveInstanceState(outState: Bundle) {
    super.onSaveInstanceState(outState)
    releaseUpdater.saveState(outState)
  }
}
