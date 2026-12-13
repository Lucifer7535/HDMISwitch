package dev.dedsec.autohdmi.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import dev.dedsec.autohdmi.BuildConfig
import dev.dedsec.autohdmi.util.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Downloads a release APK and hands it to the system package installer.
 *
 * Android deliberately does not allow a normal app to install packages
 * silently. The best an app can do is download the APK, verify that it belongs
 * to this package and carries the same signing key, and open the installer UI
 * (the user still confirms the install).
 */
object UpdateInstaller {

    const val APK_MIME = "application/vnd.android.package-archive"

    enum class InstallLaunch { INSTALLER, RELEASE_PAGE, FAILED }

    fun canInstall(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            context.packageManager.canRequestPackageInstalls()

    fun openInstallPermissionSettings(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { context.startActivity(intent) }.isSuccess) return

        val details = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(details) }
            .onFailure { AppLog.w("No install-permission settings screen", it) }
    }

    suspend fun download(
        context: Context,
        release: ReleaseInfo,
        onProgress: (Int) -> Unit = {}
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val directory = File(context.cacheDir, "updates").apply { mkdirs() }
            directory.listFiles()?.forEach { it.delete() }

            val safeName = release.apkName
                .replace(Regex("[^A-Za-z0-9._-]"), "_")
                .ifBlank { "HDMISwitch-update.apk" }
            val target = File(directory, safeName)

            val connection = URL(release.apkUrl).openConnection() as HttpURLConnection
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("Accept", "application/octet-stream")
            connection.setRequestProperty("User-Agent", "HDMISwitch/${BuildConfig.VERSION_NAME}")
            try {
                val code = connection.responseCode
                if (code !in 200..299) {
                    throw IOException("Download failed (HTTP $code).")
                }
                val total = contentLengthCompat(connection).takeIf { it > 0 }
                    ?: release.apkSize.takeIf { it > 0 }
                    ?: 0L
                var copied = 0L
                var lastPercent = -1
                connection.inputStream.use { input ->
                    target.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            copied += read
                            val percent =
                                if (total > 0) ((copied * 100) / total).toInt() else -1
                            if (percent != lastPercent) {
                                lastPercent = percent
                                withContext(Dispatchers.Main.immediate) { onProgress(percent) }
                            }
                        }
                    }
                }
                if (target.length() == 0L) throw IOException("The downloaded file is empty.")
                validate(context, target)
            } finally {
                connection.disconnect()
            }
            target
        }
    }

    /**
     * Refuses to hand the installer an APK that would fail anyway: a wrong
     * package, an older build, or a different signing key (which happens when a
     * debug-signed build is still installed).
     */
    private fun validate(context: Context, apk: File) {
        val manager = context.packageManager
        val flags = signingFlags()
        val archive = manager.getPackageArchiveInfo(apk.absolutePath, flags)
            ?: throw IOException("The downloaded file is not a valid APK.")
        if (archive.packageName != context.packageName) {
            throw IOException("The downloaded APK belongs to a different app.")
        }

        val installed = runCatching { manager.getPackageInfo(context.packageName, flags) }
            .getOrNull()
        if (installed != null) {
            val archiveCode = archive.longVersionCodeCompat()
            val installedCode = installed.longVersionCodeCompat()
            if (archiveCode in 1 until installedCode) {
                throw IOException("The downloaded APK is older than the installed build.")
            }
            val archiveSigners = archive.signerDigests()
            val installedSigners = installed.signerDigests()
            if (archiveSigners.isNotEmpty() && installedSigners.isNotEmpty() &&
                archiveSigners.intersect(installedSigners).isEmpty()
            ) {
                throw IOException(
                    "This installed copy was signed with a different key, so Android cannot " +
                        "update it in place. Uninstall HDMISwitch, then install the release APK."
                )
            }
        }
    }

    fun startInstaller(context: Context, apk: File, releasePageUrl: String): InstallLaunch {
        val uri = runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.updates", apk)
        }.getOrElse {
            AppLog.w("Could not expose the downloaded APK", it)
            return openReleasePage(context, releasePageUrl)
        }

        val view = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, APK_MIME)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        if (runCatching { context.startActivity(view) }.isSuccess) {
            return InstallLaunch.INSTALLER
        }

        // TV builds sometimes only register the legacy install action.
        @Suppress("DEPRECATION")
        val legacy = Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
            data = uri
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        if (runCatching { context.startActivity(legacy) }.isSuccess) {
            return InstallLaunch.INSTALLER
        }

        AppLog.w("No APK installer activity was found")
        return openReleasePage(context, releasePageUrl)
    }

    private fun openReleasePage(context: Context, url: String): InstallLaunch {
        if (url.isBlank()) return InstallLaunch.FAILED
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return if (runCatching { context.startActivity(intent) }.isSuccess) {
            InstallLaunch.RELEASE_PAGE
        } else {
            InstallLaunch.FAILED
        }
    }

    @Suppress("DEPRECATION")
    private fun signingFlags(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }

    @Suppress("DEPRECATION")
    private fun contentLengthCompat(connection: HttpURLConnection): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            connection.contentLengthLong
        } else {
            connection.contentLength.toLong()
        }

    @Suppress("DEPRECATION")
    private fun PackageInfo.longVersionCodeCompat(): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            longVersionCode
        } else {
            versionCode.toLong()
        }

    @Suppress("DEPRECATION")
    private fun PackageInfo.signerDigests(): Set<String> {
        val certs: Array<Signature> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            signingInfo?.apkContentsSigners ?: return emptySet()
        } else {
            signatures ?: return emptySet()
        }
        return certs.mapTo(mutableSetOf()) { signature ->
            MessageDigest.getInstance("SHA-256")
                .digest(signature.toByteArray())
                .joinToString("") { "%02x".format(it) }
        }
    }
}
