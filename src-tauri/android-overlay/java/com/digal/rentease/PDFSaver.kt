package com.digal.rentease

import android.Manifest
import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import app.tauri.annotation.Command
import app.tauri.annotation.InvokeArg
import app.tauri.annotation.TauriPlugin
import app.tauri.plugin.Invoke
import app.tauri.plugin.JSObject
import app.tauri.plugin.Plugin
import java.io.File
import java.io.FileOutputStream

/**
 * Saves sales-report PDFs into the device Downloads folder.
 *
 * Mirrors GallerySaver.kt: registered from Rust via `register_android_plugin` in
 * src-tauri/src/lib.rs and invoked with `run_mobile_plugin("savePdf", ...)` from
 * the `save_pdf_to_downloads` command.
 *
 * Destination (sales-report-spec.md §6.2, tested on a Realme on Android 9):
 * - API 29+ (scoped storage): MediaStore.Downloads insert with
 *   RELATIVE_PATH = "Download/RentEase" and the IS_PENDING pattern. The
 *   MediaStore DAILY/DOWNLOAD_OWNER/PENDING requirements are satisfied by
 *   "Download/" belonging to MY_PICTURES (and moving any pre-existing file of
 *   the same name first) — no permission needed.
 * - API 24-28: WRITE_EXTERNAL_STORAGE (declared with maxSdkVersion="28" in
 *   AndroidManifest.xml). It is requested AT THE POINT OF EXPORT — first export
 *   shows the runtime dialog before writing — then the file is written to
 *   Environment.getExternalStoragePublicDirectory(DIRECTORY_DOWNLOADS), which
 *   the download scanner picks up. The dialog's result is routed back here by
 *   MainActivity.onRequestPermissionsResult (via [instance]).
 */
@TauriPlugin
class PDFSaver(private val activity: Activity) : Plugin(activity) {

  private val requestCode = 24028 // API 24-28 storage permission request
  private var pending: PendingSave? = null

  @InvokeArg
  internal class SavePdfArgs {
    lateinit var base64: String
    lateinit var fileName: String
  }

  private class PendingSave(val bytes: ByteArray, val fileName: String, val invoke: Invoke)

  @Command
  fun savePdf(invoke: Invoke) {
    try {
      val args = invoke.parseArgs(SavePdfArgs::class.java)
      val bytes = Base64.decode(args.base64, Base64.DEFAULT)
      val fileName = sanitizeFileName(args.fileName)

      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        saveToDownloadsApi29(activity, bytes, fileName, invoke)
      } else {
        if (hasStoragePermission()) {
          saveLegacy(bytes, fileName, invoke)
        } else {
          pending = PendingSave(bytes, fileName, invoke)
          ActivityCompat.requestPermissions(
            activity,
            arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE),
            requestCode
          )
          // The result arrives in MainActivity.onRequestPermissionsResult (which
          // forwards here); the Invoke is kept unresolved so the Rust command
          // resolves/rejects with the real outcome once the dialog resolves.
        }
      }
    } catch (e: Exception) {
      invoke.reject(e.message ?: "Failed to save PDF", e.toString())
    }
  }

  private fun sanitizeFileName(raw: String): String {
    val base = raw.substringBeforeLast(".")
    val ext = raw.substringAfterLast(".", "pdf").lowercase()
    val cleaned = base.replace(Regex("[^A-Za-z0-9_-]"), "_")
    return "$cleaned.$ext"
  }

  private fun hasStoragePermission(): Boolean {
    return ContextCompat.checkSelfPermission(
      activity,
      Manifest.permission.WRITE_EXTERNAL_STORAGE
    ) == PackageManager.PERMISSION_GRANTED
  }

  private fun saveLegacy(bytes: ByteArray, fileName: String, invoke: Invoke) {
    val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
    val renteaseDir = File(dir, "RentEase")
    if (!renteaseDir.exists()) renteaseDir.mkdirs()
    val file = File(renteaseDir, fileName)
    FileOutputStream(file).use { it.write(bytes) }
    invoke.resolve(result(URI = file.absolutePath))
  }

  private fun saveToDownloadsApi29(context: Context, bytes: ByteArray, fileName: String, invoke: Invoke) {
    val resolver = context.contentResolver
    // A pending insert into the collection containing an existing file with the
    // same name (e.g. last month's identical name) triggers RECURSE_OWNERSHIP —
    // delete it first so the fresh report isn't rejected.
    deleteExistingApi29(resolver, fileName)
    val values = ContentValues().apply {
      put(MediaStore.Downloads.DISPLAY_NAME, fileName)
      put(MediaStore.Downloads.MIME_TYPE, "application/pdf")
      // "Download/" is part of MY_PICTURES, which exempts the pending insert
      // from the DAILY / DOWNLOAD_OWNER / PENDING requirements.
      put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/RentEase")
      put(MediaStore.Downloads.IS_PENDING, 1)
    }
    val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
      ?: throw IllegalStateException("MediaStore insert returned null")
    resolver.openOutputStream(uri)?.use { it.write(bytes) }
      ?: throw IllegalStateException("Could not open output stream")
    values.clear()
    values.put(MediaStore.Downloads.IS_PENDING, 0)
    resolver.update(uri, values, null, null)
    invoke.resolve(result(URI = uri.toString()))
  }

  private fun deleteExistingApi29(resolver: android.content.ContentResolver, fileName: String) {
    resolver.delete(
      MediaStore.Downloads.EXTERNAL_CONTENT_URI,
      "${MediaStore.Downloads.DISPLAY_NAME} = ?",
      arrayOf(fileName)
    )
  }

  private fun result(URI: String): JSObject = JSObject().apply { put("uri", URI) }

  /** Called by MainActivity when the API 24-28 runtime permission dialog resolves. */
  fun onRequestPermissionsResult(requestCode: Int, grantResults: IntArray) {
    if (requestCode != this.requestCode) return
    val save = pending ?: return
    pending = null
    val granted = grantResults.isNotEmpty() &&
      grantResults[0] == PackageManager.PERMISSION_GRANTED
    if (!granted) {
      save.invoke.reject(
        "Storage permission required to save the PDF",
        "WRITE_EXTERNAL_STORAGE not granted"
      )
      return
    }
    try {
      saveLegacy(save.bytes, save.fileName, save.invoke)
    } catch (e: Exception) {
      save.invoke.reject(e.message ?: "Failed to save PDF", e.toString())
    }
  }

  companion object {
    // Filled when the plugin is constructed via register_android_plugin (from
    // Rust during app setup). MainActivity uses it to forward
    // onRequestPermissionsResult for the API 24-28 export permission dialog.
    @Volatile
    var instance: PDFSaver? = null
      private set
  }

  init {
    instance = this
  }
}