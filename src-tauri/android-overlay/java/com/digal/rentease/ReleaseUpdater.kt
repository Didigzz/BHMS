package com.digal.rentease

import android.app.AlertDialog
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.core.content.FileProvider
import org.json.JSONArray

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.InterruptedIOException
import java.io.OutputStream
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.Future
import javax.net.ssl.HttpsURLConnection

/** Separate authority and cache directory from the export/share provider. */
class UpdateApkProvider : FileProvider()

private const val TAG = "RentEaseUpdater"
private const val STATE_VERSION = "rentease.update.version"
private const val STATE_APPROVED = "rentease.update.approved"
private const val STATE_FINISHED = "rentease.update.finished"
private const val REPO = "Didigzz/BHMS"
private const val MAX_APK_BYTES = 128L * 1024 * 1024
private const val APK_MIME = "application/vnd.android.package-archive"
private const val CHECK_INTERVAL_MS = 15 * 60 * 1000L
private val versionPattern = Regex("(?:0|[1-9][0-9]*)\\.(?:0|[1-9][0-9]*)\\.(?:0|[1-9][0-9]*)")

/** UI state is main-thread confined. Only the worker accesses APK files. */
internal class ReleaseUpdater(private val activity: MainActivity) {
  private val app = activity.applicationContext
  private var work: Future<*>? = null
  private var nextCheckAt = 0L
  private var resumed = false
  private var finished = false
  private var approved = false
  private var version: String? = null
  private var verifiedFile: File? = null
  private var dialog: AlertDialog? = null

  fun start(state: Bundle?) {
    finished = state?.getBoolean(STATE_FINISHED) == true
    if (finished) return
    val restored = state?.getString(STATE_VERSION)?.takeIf(versionPattern::matches)
    version = restored
    approved = restored != null && state?.getBoolean(STATE_APPROVED) == true
    checkForUpdate(restored)
  }

  private fun checkForUpdate(restored: String? = null) {
    nextCheckAt = SystemClock.elapsedRealtime() + CHECK_INTERVAL_MS
    work = worker.submit {
      try {
        // A settings round trip can recreate the activity or process. Reverify the
        // private cached file before continuing, even when the device is offline.
        val update = if (restored == null) findUpdate(app) else {
          val file = apkFile(app, restored)
          verifyApk(app, file, restored)
          restored to file
        }
        activity.runOnUiThread {
          if (!activity.isDestroyed && !activity.isFinishing) {
            version = update?.first
            verifiedFile = update?.second
            work = null
            presentWhenResumed()
          }
        }
      } catch (e: Exception) {
        if (!Thread.currentThread().isInterrupted) {
          Log.i(TAG, "Skipping update check (${e.javaClass.simpleName})")
          activity.runOnUiThread {
            if (!activity.isDestroyed) {
              if (resumed && approved) message("Update unavailable. RentEase will check again later.")
              work = null
              approved = false
              version = null
            }
          }
        }
      }
    }
  }

  fun onResume() {
    resumed = true
    if (!finished && work == null && verifiedFile == null && SystemClock.elapsedRealtime() >= nextCheckAt) {
      checkForUpdate()
    } else {
      presentWhenResumed()
    }
  }

  fun onPause() {
    resumed = false
    dialog?.dismiss()
    dialog = null
  }

  fun onDestroy() {
    work?.cancel(true)
    dialog?.dismiss()
    dialog = null
  }

  fun saveState(state: Bundle) {
    state.putString(STATE_VERSION, version)
    state.putBoolean(STATE_APPROVED, approved)
    state.putBoolean(STATE_FINISHED, finished)
  }

  private fun presentWhenResumed() {
    val apk = verifiedFile ?: return
    if (!resumed || finished || activity.isFinishing || activity.isDestroyed || dialog != null) return
    if (approved) {
      // Returning from Settings (or restored after process death). Never send a
      // user who declined the permission straight back to the settings screen.
      finishWithInstaller(apk)
      return
    }
    dialog = AlertDialog.Builder(activity)
      .setTitle("Update RentEase to $version?")
      .setMessage("The update is ready. Android will ask you to confirm installation.")
      .setNegativeButton("Later") { _, _ -> finished = true }
      .setOnCancelListener { finished = true }
      .setPositiveButton("Continue") { _, _ ->
        approved = true
        try {
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !activity.packageManager.canRequestPackageInstalls()) {
            message("Allow updates from RentEase in Settings, then return to the app.")
            activity.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}")))
          } else {
            finishWithInstaller(apk)
          }
        } catch (e: RuntimeException) {
          finished = true
          Log.w(TAG, "Update settings unavailable", e)
          message("Android could not open update settings. You can keep using RentEase.")
        }
      }.show()
  }


  private fun finishWithInstaller(apk: File) {
    finished = true
    try {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !activity.packageManager.canRequestPackageInstalls()) {
        message("Update postponed. RentEase can keep running.")
        return
      }
      if (!apk.isFile) {
        message("The cached update is unavailable. Try again next launch.")
        return
      }
      val uri = FileProvider.getUriForFile(app, "${app.packageName}.updates", apk)
      activity.startActivity(Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, APK_MIME)
        clipData = ClipData.newRawUri("RentEase update", uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
      })
    } catch (e: RuntimeException) {
      Log.w(TAG, "Android installer unavailable", e)
      message("Android could not open the installer. You can keep using RentEase.")
    }
  }

  private fun message(text: String) = Toast.makeText(activity, text, Toast.LENGTH_LONG).show()

  private companion object {
    // Serializes cache validation/publication across activity recreation.
    val worker = Executors.newSingleThreadExecutor()
  }
}

private fun apkFile(context: Context, version: String) =
  File(context.cacheDir, "release-updates/RentEase-$version.apk")

private fun newer(candidate: String, installed: String?): Boolean {
  if (!versionPattern.matches(candidate) || installed == null || !versionPattern.matches(installed)) return false
  val previous = installed.split('.')
  for ((index, value) in candidate.split('.').withIndex()) {
    val other = previous[index]
    if (value.length != other.length) return value.length > other.length
    if (value != other) return value > other
  }
  return false
}

@Suppress("DEPRECATION")
private fun findUpdate(app: Context): Pair<String, File>? {
  val installed = app.packageManager.getPackageInfo(app.packageName, 0).versionName
  // The most recent GitHub release can be an unsigned manual-build release.
  // Pick the highest eligible stable version in one bounded response.
  val releases = request(URL("https://api.github.com/repos/$REPO/releases?per_page=30"), asset = false) { input ->
    val json = ByteArrayOutputStream()
    copyLimited(input, json, 2L * 1024 * 1024)
    JSONArray(json.toString("UTF-8"))
  }
  val (version, expectedUrl, size) = selectRelease(releases, installed) ?: return null

  val destination = apkFile(app, version)
  val directory = requireNotNull(destination.parentFile)
  check(directory.isDirectory || directory.mkdirs())
  // Retire editions already installed. Leave accepted APKs in place while the
  // external installer may still be opening its granted URI.
  directory.listFiles()?.filter { it.name.startsWith("RentEase-") && it.name.endsWith(".apk") }?.forEach {
    val old = it.name.removePrefix("RentEase-").removeSuffix(".apk")
    if (old == installed || (installed != null && newer(installed, old))) it.delete()
  }
  if (destination.isFile && destination.length() == size) {
    try {
      verifyApk(app, destination, version)
      return version to destination
    } catch (_: IllegalArgumentException) {
      // Replace invalid cache entries only after verifying the new download.
    }
  }
  // The staging file is outside the provider's root. Only publish after all
  // bytes and the Android package/signature checks succeed.
  val staging = File(app.cacheDir, "rentease-release-download.part.apk")
  try {
    request(URL(expectedUrl), asset = true) { input ->
      staging.outputStream().use { check(copyLimited(input, it, size) == size) { "Incomplete APK" } }
    }
    verifyApk(app, staging, version)
    check(staging.renameTo(destination)) { "Cannot publish verified APK" }
    return version to destination
  } finally {
    staging.delete()
  }
}

private data class ReleaseAsset(val version: String, val url: String, val size: Long)

private fun selectRelease(releases: JSONArray, installed: String?): ReleaseAsset? {
  var best: ReleaseAsset? = null
  for (index in 0 until minOf(30, releases.length())) {
    val release = releases.optJSONObject(index) ?: continue
    if (release.optBoolean("draft", true) || release.optBoolean("prerelease", true)) continue
    val tag = release.optString("tag_name")
    val version = tag.removePrefix("v")
    if (tag != "v$version" || !newer(version, best?.version ?: installed)) continue
    val name = "RentEase-$version.apk"
    val url = "https://github.com/$REPO/releases/download/$tag/$name"
    val assets = release.optJSONArray("assets") ?: continue
    val asset = (0 until assets.length()).mapNotNull { assets.optJSONObject(it) }
      .singleOrNull { it.optString("name") == name } ?: continue
    val size = asset.optLong("size", 0L)
    if (asset.optString("state") == "uploaded" && asset.optString("browser_download_url") == url && size in 1..MAX_APK_BYTES) {
      best = ReleaseAsset(version, url, size)
    }
  }
  return best
}

@Suppress("DEPRECATION")
private fun verifyApk(app: Context, file: File, version: String) {
  val pm = app.packageManager
  val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
  val installed = pm.getPackageInfo(app.packageName, flags)
  // Requesting signing data makes the platform verify the archive's signatures.
  val archive = requireNotNull(pm.getPackageArchiveInfo(file.absolutePath, flags)) { "Invalid signed APK" }
  require(archive.packageName == app.packageName && archive.versionName == version && newer(version, installed.versionName))
  fun code(info: PackageInfo) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else info.versionCode.toLong()
  require(code(archive) > code(installed)) { "APK version code must increase" }
  // Match the entire current signer set. A historical certificate alone is not
  // authorization for an update. Key rotation requires a separate release policy.
  fun signers(info: PackageInfo) = (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
    info.signingInfo?.apkContentsSigners
  } else info.signatures)?.toSet().orEmpty()
  val trusted = signers(installed)
  require(trusted.isNotEmpty() && signers(archive) == trusted) { "APK signer mismatch" }
}

private fun <T> request(initial: URL, asset: Boolean, read: (InputStream) -> T): T {
  var url = initial
  val assetHosts = setOf("github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com", "github-releases.githubusercontent.com")
  repeat(5) {
    check(url.protocol == "https" && url.port in setOf(-1, 443) && url.userInfo == null)
    check(if (asset) url.host in assetHosts else url.host == "api.github.com")
    val connection = url.openConnection() as HttpsURLConnection
    try {
      connection.instanceFollowRedirects = false
      connection.connectTimeout = 10_000
      connection.readTimeout = 20_000
      connection.setRequestProperty("User-Agent", "RentEase-Android-Updater")
      connection.setRequestProperty("Accept", if (asset) "application/octet-stream" else "application/vnd.github+json")
      when (val status = connection.responseCode) {
        200 -> return connection.inputStream.use(read)
        301, 302, 303, 307, 308 -> {
          check(asset) { "Unexpected release API redirect" }
          url = URL(url, requireNotNull(connection.getHeaderField("Location")))
        }
        else -> error("Release request returned HTTP $status")
      }
    } finally {
      connection.disconnect()
    }
  }
  error("Too many download redirects")
}

private fun copyLimited(input: InputStream, output: OutputStream, limit: Long): Long {
  val buffer = ByteArray(32 * 1024)
  var total = 0L
  while (true) {
    if (Thread.currentThread().isInterrupted) throw InterruptedIOException()
    val count = input.read(buffer)
    if (count == -1) return total
    total += count
    check(total <= limit) { "Download exceeds expected size" }
    output.write(buffer, 0, count)
  }
}
