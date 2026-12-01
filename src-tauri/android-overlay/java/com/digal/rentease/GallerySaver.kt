package com.digal.rentease

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Base64
import app.tauri.annotation.Command
import app.tauri.annotation.InvokeArg
import app.tauri.annotation.TauriPlugin
import app.tauri.plugin.Invoke
import app.tauri.plugin.JSObject
import app.tauri.plugin.Plugin

/**
 * Saves receipt images straight into the device gallery (Photos app).
 *
 * Registered from Rust via `register_android_plugin` in src-tauri/src/lib.rs and
 * invoked with `run_mobile_plugin("saveImage", ...)` from the
 * `save_receipt_to_gallery` command. Uses the Android MediaStore so the PNG
 * lands in Pictures and shows up in the Photos/Gallery app (the previous
 * app-data + openPath approach failed: `/data/user/0/...` is app-private and
 * Android refuses to view/share it).
 *
 * API 29+ needs no permission; API 24-28 needs WRITE_EXTERNAL_STORAGE, declared
 * in AndroidManifest.xml with maxSdkVersion="28".
 */
@TauriPlugin
class GallerySaver(private val activity: Activity) : Plugin(activity) {

  @InvokeArg
  internal class SaveImageArgs {
    lateinit var base64: String
    lateinit var fileName: String
  }

  @Command
  fun saveImage(invoke: Invoke) {
    try {
      val args = invoke.parseArgs(SaveImageArgs::class.java)
      val bytes = Base64.decode(args.base64, Base64.DEFAULT)
      val uri = saveToGallery(activity, bytes, args.fileName)
      val result = JSObject()
      result.put("uri", uri.toString())
      invoke.resolve(result)
    } catch (e: Exception) {
      invoke.reject(e.message ?: "Failed to save image", e.toString())
    }
  }

  private fun saveToGallery(context: Context, bytes: ByteArray, fileName: String): Uri {
    val resolver = context.contentResolver
    val values = ContentValues().apply {
      put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
      put(MediaStore.Images.Media.MIME_TYPE, "image/png")
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        // API 29+: scoped storage, no permission needed. IS_PENDING hides the
        // half-written file from the gallery until we're done.
        put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/RentEase")
        put(MediaStore.Images.Media.IS_PENDING, 1)
      }
    }
    val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
      ?: throw IllegalStateException("MediaStore insert returned null")
    resolver.openOutputStream(uri)?.use { it.write(bytes) }
      ?: throw IllegalStateException("Could not open output stream")
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      values.clear()
      values.put(MediaStore.Images.Media.IS_PENDING, 0)
      resolver.update(uri, values, null, null)
    }
    return uri
  }
}
