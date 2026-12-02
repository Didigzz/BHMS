package com.digal.rentease

import android.app.Activity
import android.content.Intent
import android.net.Uri
import app.tauri.annotation.Command
import app.tauri.annotation.InvokeArg
import app.tauri.annotation.TauriPlugin
import app.tauri.plugin.Invoke
import app.tauri.plugin.JSObject
import app.tauri.plugin.Plugin

/**
 * Offers a saved `.digal` backup through the Android share sheet (Drive, email,
 * chat apps…). Mirror of BackupSaver.kt: registered from Rust via
 * `register_android_plugin` and invoked with
 * `run_mobile_plugin("shareBackup", ...)` from the `share_backup_file` command.
 *
 * The URI comes from BackupSaver's report, so it is the MediaStore item for the
 * file the landlord just exported — already readable by other apps through the
 * granted read permission.
 */
@TauriPlugin
class BackupSharer(private val activity: Activity) : Plugin(activity) {

  @InvokeArg
  internal class ShareBackupArgs {
    lateinit var uri: String
    lateinit var fileName: String
  }

  @Command
  fun shareBackup(invoke: Invoke) {
    try {
      val args = invoke.parseArgs(ShareBackupArgs::class.java)
      val intent = Intent(Intent.ACTION_SEND).apply {
        // Must match BackupSaver. A `.digal` file declared as JSON is what made
        // receiving apps append ".json" to the name at the other end.
        type = "application/octet-stream"
        putExtra(Intent.EXTRA_STREAM, Uri.parse(args.uri))
        putExtra(Intent.EXTRA_SUBJECT, args.fileName)
        putExtra(Intent.EXTRA_TITLE, args.fileName)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
      }
      activity.startActivity(Intent.createChooser(intent, "Share backup"))
      invoke.resolve(JSObject())
    } catch (e: Exception) {
      invoke.reject(e.message ?: "Failed to share backup", e.toString())
    }
  }
}
