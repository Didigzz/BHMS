package com.digal.rentease

import android.Manifest
import android.app.Activity
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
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
import java.security.MessageDigest

/**
 * Saves `.digal` database backups into the device Downloads folder
 * (Download/RentEase, next to the sales-report PDFs).
 *
 * Mirrors PDFSaver.kt: registered from Rust via `register_android_plugin` in
 * src-tauri/src/lib.rs and invoked with `run_mobile_plugin("saveBackup", ...)`
 * from the `save_backup_to_downloads` command. Why not the save dialog + fs
 * plugin? Reading a file out of `/data/user/0/...` (app-private storage) is
 * refused by other apps — see the history note in src/lib/share.ts — so the
 * backup would land somewhere the landlord cannot open. MediaStore is the path
 * that works, and it is what receipts and PDFs already use.
 *
 * The report returned to Rust is computed from the bytes READ BACK out of the
 * saved item, so the frontend only reports success when the file on the device
 * is byte-identical to what it produced.
 *
 * Destination (same rules as PDFSaver.kt, tested on a Realme on Android 9):
 * - API 29+ (scoped storage): MediaStore.Downloads insert with
 *   RELATIVE_PATH = "Download/RentEase" and the IS_PENDING pattern. Existing
 *   files of the same name ("one dated backup per day" replaces it) are deleted
 *   first so the fresh insert is not rejected.
 * - API 24-28: WRITE_EXTERNAL_STORAGE (declared with maxSdkVersion="28"),
 *   requested at the point of export; the result is routed back here by
 *   MainActivity.onRequestPermissionsResult (via [instance]).
 */
@TauriPlugin
class BackupSaver(private val activity: Activity) : Plugin(activity) {

  private val requestCode = 24029 // API 24-28 storage permission request
  private var pending: PendingSave? = null

  /**
   * The MediaStore types tried, in order, when saving on API 29+.
   *
   * `application/json` was the original choice, and it is what produced the
   * wrong file name: MediaStore derives an extension from the MIME type and
   * appends it when the name does not already end with that extension, so
   * "BHMS-Backup-2026-09-17.digal" landed on the device as
   * "BHMS-Backup-2026-09-17.digal.json" (observed on a Realme, Android 13).
   * The neutral binary type is the primary attempt; `null` means "put no type
   * at all and let MediaStore derive one", which is the one remaining strategy
   * if the device rewrites the name anyway.
   */
  private val mimeAttempts: List<String?> = listOf("application/octet-stream", null)

  @InvokeArg
  internal class SaveBackupArgs {
    lateinit var content: String
    lateinit var fileName: String
  }

  private class PendingSave(val bytes: ByteArray, val fileName: String, val invoke: Invoke)

  @Command
  fun saveBackup(invoke: Invoke) {
    try {
      val args = invoke.parseArgs(SaveBackupArgs::class.java)
      // The document is JSON text: write exactly these bytes as UTF-8.
      val bytes = args.content.toByteArray(Charsets.UTF_8)
      val fileName = sanitizeFileName(args.fileName)

      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        saveToDownloadsApi29(activity, bytes, fileName, invoke)
      } else if (hasStoragePermission()) {
        saveLegacy(bytes, fileName, invoke)
      } else {
        pending = PendingSave(bytes, fileName, invoke)
        ActivityCompat.requestPermissions(
          activity,
          arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE),
          requestCode
        )
        // The Invoke stays unresolved until MainActivity forwards the dialog
        // result (see onRequestPermissionsResult below).
      }
    } catch (e: Exception) {
      invoke.reject(e.message ?: "Failed to save backup", e.toString())
    }
  }

  /**
   * Reduce any requested name to `<stem>.digal`.
   *
   * The extension is forced rather than copied: a name that arrives already
   * doubled ("X.digal.json") must not be able to carry a `.json` extension onto
   * the device, because the importer refuses any file that is not a `.digal`.
   */
  private fun sanitizeFileName(raw: String): String {
    val stem = raw.substringBeforeLast(".").replace(Regex("[^A-Za-z0-9_-]"), "_")
    return "${stem.ifEmpty { "BHMS-Backup" }}.digal"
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
    // Verify by re-reading the file that actually landed on disk, and report the
    // name that is really there rather than the one we asked for.
    val written = file.readBytes()
    invoke.resolve(report(file.absolutePath, "Downloads/RentEase/${file.name}", written))
  }

  private fun saveToDownloadsApi29(
    context: Context,
    bytes: ByteArray,
    fileName: String,
    invoke: Invoke
  ) {
    val resolver = context.contentResolver
    var lastStoredName = ""

    // Try each type until the name the device actually stored ends in `.digal`.
    // A row whose name is wrong is deleted before the next attempt and before
    // failing, so the user is never left holding a file this app would refuse.
    for (mimeType in mimeAttempts) {
      val uri = insertDownload(resolver, bytes, fileName, mimeType)
      val storedName = readDisplayName(resolver, uri)
      if (storedName.endsWith(".digal")) {
        // Verify by reading the item back out of MediaStore.
        val written = resolver.openInputStream(uri)?.use { it.readBytes() }
          ?: throw IllegalStateException("Could not re-open the saved backup")
        invoke.resolve(report(uri.toString(), "Downloads/RentEase/$storedName", written))
        return
      }
      lastStoredName = storedName
      resolver.delete(uri, null, null)
    }

    val shown = if (lastStoredName.isEmpty()) "an unreadable name" else "\"$lastStoredName\""
    throw IllegalStateException(
      "This device saved the backup as $shown instead of a .digal file, so it was removed."
    )
  }

  /** One MediaStore insert + write, committed with the IS_PENDING pattern. */
  private fun insertDownload(
    resolver: ContentResolver,
    bytes: ByteArray,
    fileName: String,
    mimeType: String?
  ): Uri {
    // A pending insert whose collection already contains this name triggers
    // RECURSE_OWNERSHIP — delete the old item first (same-day re-export).
    resolver.delete(
      MediaStore.Downloads.EXTERNAL_CONTENT_URI,
      "${MediaStore.Downloads.DISPLAY_NAME} = ?",
      arrayOf(fileName)
    )
    val values = ContentValues().apply {
      put(MediaStore.Downloads.DISPLAY_NAME, fileName)
      if (mimeType != null) put(MediaStore.Downloads.MIME_TYPE, mimeType)
      // "Download/" belongs to MY_PICTURES, which exempts the pending insert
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
    return uri
  }

  /** The name MediaStore actually stored ("" when the row cannot be read). */
  private fun readDisplayName(resolver: ContentResolver, uri: Uri): String {
    resolver.query(uri, arrayOf(MediaStore.Downloads.DISPLAY_NAME), null, null, null)
      ?.use { cursor ->
        if (cursor.moveToFirst()) return cursor.getString(0) ?: ""
      }
    return ""
  }

  private fun report(uri: String, location: String, written: ByteArray): JSObject {
    val digest = MessageDigest.getInstance("SHA-256").digest(written)
    val hex = digest.joinToString("") { "%02x".format(it) }
    return JSObject().apply {
      put("uri", uri)
      put("location", location)
      put("bytes", written.size)
      put("sha256", hex)
    }
  }

  /** Called by MainActivity when the API 24-28 runtime permission dialog resolves. */
  fun onRequestPermissionsResult(requestCode: Int, grantResults: IntArray) {
    if (requestCode != this.requestCode) return
    val save = pending ?: return
    pending = null
    val granted = grantResults.isNotEmpty() &&
      grantResults[0] == PackageManager.PERMISSION_GRANTED
    if (!granted) {
      save.invoke.reject(
        "Storage permission required to save the backup",
        "WRITE_EXTERNAL_STORAGE not granted"
      )
      return
    }
    try {
      saveLegacy(save.bytes, save.fileName, save.invoke)
    } catch (e: Exception) {
      save.invoke.reject(e.message ?: "Failed to save backup", e.toString())
    }
  }

  companion object {
    // Filled when the plugin is constructed via register_android_plugin (from
    // Rust during app setup). MainActivity uses it to forward
    // onRequestPermissionsResult for the API 24-28 export permission dialog.
    @Volatile
    var instance: BackupSaver? = null
      private set
  }

  init {
    instance = this
  }
}
